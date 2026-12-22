package com.unofficial.unlimcloud

import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import kotlinx.coroutines.flow.MutableStateFlow
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

enum class VState { Checking, NeedSetup, Locked, Unlocked }

private class VaultUpload(val fileId: Int, val name: String, val dir: File, val metaDir: File?)

/** ভল্ট-চ্যানেলের একটি সাইডকার মেসেজ (থাম্বনেইল বা পূর্ণ মেটাডাটা) */
private class VRef(val messageId: Long, val fileId: Int, val size: Long)

/** একটি মূল ফাইলের সাথের এনক্রিপ্টেড সাইডকার: ছোট থাম্বনেইল + পূর্ণ মেটাডাটা (seek-sheet, অ্যালবাম আর্ট ইত্যাদি) */
private class VSide(val thumb: VRef?, val full: VRef?)

/**
 * এনক্রিপ্টেড ভল্ট: আলাদা একটি প্রাইভেট Telegram চ্যানেল। এখানকার প্রতিটি ফাইল (এবং তার নাম, সাইজ)
 * ফোনেই AES-256-GCM দিয়ে এনক্রিপ্ট হয়ে যায়; Telegram শুধু এলোমেলো বাইট দেখে।
 * সাধারণ Saved Messages ও ফোল্ডারের আচরণ অপরিবর্তিত।
 */
object EncVault {
    /** আপলোডের "ফোল্ডার" হিসেবে এই মান এলে ফাইল ভল্টে এনক্রিপ্ট হয়ে যায় */
    const val TARGET = "\u0001enc-vault"
    /** ফোল্ডার-তালিকা থেকে খোলার রুট */
    const val ROUTE = "\u0001enc-vault-screen"

    private const val CAP_MARK = "🔐UCV1 "
    private const val CHANNEL_TITLE = "🔐 Unlim Vault"
    private const val SIDE_MARK = "🔐UCS1 "
    private const val SEG_MARK = "🔐UCG1 "
    private const val DESC_MARK = "UCVAULT1:"

    val state = MutableStateFlow(VState.Checking)
    val items = MutableStateFlow<List<CloudFile>>(emptyList())
    val loading = MutableStateFlow(false)
    val working = MutableStateFlow(false)       // পাসফ্রেজ থেকে কী বানানো চলছে
    val error = MutableStateFlow<String?>(null)

    /** সাইডকারের তালিকা বদলালে বাড়ে — থাম্বনেইল আবার চেষ্টা করার সংকেত */
    val sideTick = MutableStateFlow(0)
    /** নতুন আপলোড যে ফোল্ডারে যাবে ("" = রুট)। ফোল্ডারের নাম এনক্রিপ্টেড মেটার ভেতরে থাকে */
    @Volatile var uploadFolder: String = ""

    @Volatile var keys: VaultCrypto.Keys? = null
        private set
    @Volatile private var channelId = 0L
    @Volatile private var salt: ByteArray? = null
    @Volatile private var verifier: ByteArray? = null

    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences
    private val exec = Executors.newFixedThreadPool(2)
    private val sideExec = Executors.newSingleThreadExecutor()
    private val sidePending = ConcurrentHashMap<Long, File>()      // পাঠানো চলছে এমন সাইডকারের অস্থায়ী ফোল্ডার
    @Volatile private var sideMap: Map<Long, VSide> = emptyMap()
    private val main = Handler(Looper.getMainLooper())
    private val prepCounter = AtomicInteger(0)
    private val pending = ConcurrentHashMap<Long, VaultUpload>()
    private var gen = 0

    private fun call(f: TdApi.Function<*>, timeout: Long = 30_000L) = TdManager.callBlocking(f, timeout)

    // ------------------------------------------------------------ চালু

    /** TDLib লগইন সম্পন্ন হলে TdManager ডাকে */
    fun onReady(context: Context) {
        appContext = context.applicationContext
        PhotoStore.init(appContext)
        prefs = appContext.getSharedPreferences("unlim_vault", Context.MODE_PRIVATE)
        wipeTemp(all = true)
        Thread {
            channelId = prefs.getLong("chan", 0L)
            if (channelId != 0L) {
                val s = prefs.getString("salt", null)
                val v = prefs.getString("ver", null)
                if (s != null && v != null) {
                    salt = VaultCrypto.unb64(s)
                    verifier = VaultCrypto.unb64(v)
                } else if (!loadDescriptor(channelId)) channelId = 0L
            }
            if (channelId == 0L) discover()
            state.value = if (channelId != 0L && salt != null) {
                if (keys != null) VState.Unlocked else VState.Locked
            } else VState.NeedSetup
        }.start()
    }

    /** চ্যানেলের বর্ণনা থেকে salt ও ভেরিফায়ার পড়ে */
    private fun loadDescriptor(chatId: Long): Boolean {
        val chat = call(TdApi.GetChat().apply { this.chatId = chatId }) as? TdApi.Chat ?: return false
        val t = chat.type as? TdApi.ChatTypeSupergroup ?: return false
        val info = call(TdApi.GetSupergroupFullInfo().apply { supergroupId = t.supergroupId }) as? TdApi.SupergroupFullInfo ?: return false
        val d = info.description
        if (!d.startsWith(DESC_MARK)) return false
        val parts = d.removePrefix(DESC_MARK).split(":")
        if (parts.size < 2) return false
        return try {
            salt = VaultCrypto.unb64(parts[0])
            verifier = VaultCrypto.unb64(parts[1])
            prefs.edit().putLong("chan", chatId).putString("salt", parts[0]).putString("ver", parts[1]).apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    /** অ্যাপ নতুন করে ইনস্টল করলে আগের ভল্ট-চ্যানেল চ্যাট-তালিকা থেকে খুঁজে নেয় */
    private fun discover() {
        call(TdApi.LoadChats().apply { chatList = TdApi.ChatListMain(); limit = 200 })
        val chats = call(TdApi.GetChats().apply { chatList = TdApi.ChatListMain(); limit = 200 }) as? TdApi.Chats ?: return
        for (id in chats.chatIds) {
            val chat = call(TdApi.GetChat().apply { chatId = id }) as? TdApi.Chat ?: continue
            if (chat.title != CHANNEL_TITLE) continue
            val t = chat.type as? TdApi.ChatTypeSupergroup ?: continue
            if (!t.isChannel) continue
            if (loadDescriptor(chat.id)) {
                channelId = chat.id
                return
            }
        }
    }

    // ---------------------------------------------------- তৈরি / আনলক / লক

    /** প্রথমবার: পাসফ্রেজ দিয়ে কী বানিয়ে প্রাইভেট চ্যানেল তৈরি */
    fun setup(passphrase: String) {
        if (working.value) return
        error.value = null
        working.value = true
        Thread {
            try {
                val s = VaultCrypto.randomBytes(16)
                val k = VaultCrypto.deriveKeys(passphrase, s)
                val desc = DESC_MARK + VaultCrypto.b64(s) + ":" + VaultCrypto.b64(k.verifier)
                val r = call(TdApi.CreateNewSupergroupChat().apply {
                    title = CHANNEL_TITLE
                    isChannel = true
                    description = desc
                })
                val chat = r as? TdApi.Chat
                if (chat == null) {
                    error.value = tr("Could not create the vault channel", "ভল্ট চ্যানেল তৈরি করা যায়নি") +
                        ((r as? TdApi.Error)?.let { ": ${it.message}" } ?: "")
                } else {
                    channelId = chat.id
                    salt = s
                    verifier = k.verifier
                    prefs.edit().putLong("chan", chat.id).putString("salt", VaultCrypto.b64(s))
                        .putString("ver", VaultCrypto.b64(k.verifier)).apply()
                    keys = k
                    state.value = VState.Unlocked; flushQueued()
                    reloadNow()
                }
            } catch (e: Exception) {
                error.value = e.message
            } finally {
                working.value = false
            }
        }.start()
    }

    /** ফিঙ্গারপ্রিন্ট থেকে পাওয়া কী দিয়ে আনলক (ভেরিফায়ার মিলিয়ে) */
    fun unlockWithKeys(k: VaultCrypto.Keys) {
        val v = verifier ?: return
        if (VaultCrypto.verify(k, v)) {
            keys = k
            state.value = VState.Unlocked; flushQueued()
            reload()   // ব্যাকগ্রাউন্ড থ্রেডে: মেইন থ্রেডে TDLib ব্লকিং কল করলে ANR হতো
        } else error.value = tr("Fingerprint unlock failed, use passphrase", "ফিঙ্গারপ্রিন্ট আনলক ব্যর্থ, পাসফ্রেজ দিন")
    }

    fun unlock(passphrase: String) {
        if (working.value) return
        val s = salt ?: return
        val v = verifier ?: return
        error.value = null
        working.value = true
        Thread {
            try {
                val k = VaultCrypto.deriveKeys(passphrase, s)
                if (VaultCrypto.verify(k, v)) {
                    keys = k
                    state.value = VState.Unlocked; flushQueued()
                    reloadNow()
                } else {
                    error.value = tr("Wrong passphrase", "পাসফ্রেজ ভুল")
                }
            } catch (e: Exception) {
                error.value = e.message
            } finally {
                working.value = false
            }
        }.start()
    }

    /** কী মুছে ফেলে, তালিকা খালি করে, অস্থায়ী ডিক্রিপ্ট-করা ফাইল মোছে */
    fun lock() {
        keys = null
        items.value = emptyList()
        sideMap = emptyMap()
        VaultThumbCache.clear()
        SidecarStore.clearEnc()
        PhotoStore.onLock()
        if (state.value == VState.Unlocked) state.value = VState.Locked
        if (::appContext.isInitialized) wipeTemp(all = false)
    }

    /**
     * all = false (লক): শুধু ডিক্রিপ্ট-করা ফাইল মোছে। চলমান আপলোড ও তার থাম্বনেইল/মেটাডাটা তৈরির ফোল্ডার ছোঁয়া হয় না,
     * নইলে লক চাপলে আপলোড/সাইডকার নষ্ট হতো (ওগুলো কাজ শেষে নিজেই মুছে যায়)।
     * all = true (অ্যাপ চালুর সময়): আগের বাকি সব অস্থায়ী ফাইল মোছে।
     */
    private fun wipeTemp(all: Boolean) {
        Thread {
            try {
                File(appContext.cacheDir, "vault_plain").deleteRecursively()
                if (all) {
                    File(appContext.cacheDir, "vault_up").deleteRecursively()
                    File(appContext.cacheDir, "vault_meta").deleteRecursively()
                }
            } catch (_: Exception) {
            }
        }.start()
    }

    // ------------------------------------------------------------ তালিকা

    private fun scheduleReload() {
        main.removeCallbacks(reloadRunnable)
        main.postDelayed(reloadRunnable, 600)
    }

    private val reloadRunnable = Runnable { Thread { reloadNow() }.start() }

    fun reload() { Thread { reloadNow() }.start() }

    private fun reloadNow() {
        val k = keys ?: return
        val ch = channelId
        if (ch == 0L) return
        val my = ++gen
        loading.value = true
        PhotoStore.ensureLoaded(k)
        val segI = ArrayList<SegRef>()
        val segP = ArrayList<SegRef>()
        val out = ArrayList<CloudFile>()
        val thumbRefs = HashMap<Long, VRef>()
        val fullRefs = HashMap<Long, VRef>()
        var from = 0L
        try {
            while (true) {
                val r = call(TdApi.SearchChatMessages().apply {
                    chatId = ch
                    query = ""
                    fromMessageId = from
                    offset = 0
                    limit = 100
                    filter = TdApi.SearchMessagesFilterEmpty()
                }, 60_000L)
                val msgs: Array<TdApi.Message> = when (r) {
                    is TdApi.FoundChatMessages -> r.messages
                    is TdApi.Messages -> r.messages
                    else -> emptyArray()
                }
                if (msgs.isEmpty()) break
                msgs.forEach { m -> parse(m, k, thumbRefs, fullRefs, segI, segP)?.let { out.add(it) } }
                from = msgs.last().id
            }
            if (my == gen && keys != null) {
                sideMap = (thumbRefs.keys + fullRefs.keys).associateWith { VSide(thumbRefs[it], fullRefs[it]) }
                LocalIndex.prune(out.map { it.messageId }.toSet())
                items.value = out
                sideTick.value = sideTick.value + 1
                PhotoStore.sync(segI, segP)
            }
        } finally {
            if (my == gen) loading.value = false
        }
    }

    private fun parse(
        m: TdApi.Message,
        k: VaultCrypto.Keys,
        thumbRefs: MutableMap<Long, VRef>,
        fullRefs: MutableMap<Long, VRef>,
        segI: MutableList<SegRef>,
        segP: MutableList<SegRef>
    ): CloudFile? {
        if (m.forwardInfo != null) return null   // টেলিগ্রাম থেকে ফরোয়ার্ড করা কিছু ভল্টে নেওয়া হয় না
        val c = m.content as? TdApi.MessageDocument ?: return null
        val cap = c.caption.text
        if (cap.startsWith(SEG_MARK)) {
            // ছবির সেগমেন্ট (idx = তথ্য/blur, img = low-res): তালিকায় দেখানো হয় না, PhotoStore নিজে নামায়
            val so = VaultCrypto.openMeta(k, cap.removePrefix(SEG_MARK).trim())
                ?.let { try { JSONObject(it) } catch (e: Exception) { null } } ?: return null
            val doc = c.document.document
            val size = if (doc.size.toLong() > 0L) doc.size.toLong() else doc.expectedSize.toLong()
            when (so.optString("g")) {
                "i" -> segI.add(SegRef(m.id, doc.id, size))
                "p" -> segP.add(SegRef(m.id, doc.id, size))
            }
            return null
        }
        if (cap.startsWith(SIDE_MARK)) {
            // এনক্রিপ্টেড সাইডকার: তালিকায় দেখানো হয় না, শুধু মূল ফাইলের সাথে জোড়া লাগানো হয়
            val so = VaultCrypto.openMeta(k, cap.removePrefix(SIDE_MARK).trim())
                ?.let { try { JSONObject(it) } catch (e: Exception) { null } } ?: return null
            val mainId = so.optLong("m", 0L)
            if (mainId == 0L) return null
            val doc = c.document.document
            val size = if (doc.size.toLong() > 0L) doc.size.toLong() else doc.expectedSize.toLong()
            val ref = VRef(m.id, doc.id, size)
            when (so.optString("t")) {
                "t" -> if (!thumbRefs.containsKey(mainId)) thumbRefs[mainId] = ref
                "m" -> if (!fullRefs.containsKey(mainId)) fullRefs[mainId] = ref
            }
            return null
        }
        if (!cap.startsWith(CAP_MARK)) return null
        val json = VaultCrypto.openMeta(k, cap.removePrefix(CAP_MARK).trim()) ?: return null
        val o = try { JSONObject(json) } catch (e: Exception) { return null }
        val f = c.document.document
        val cipherSize = if (f.size.toLong() > 0L) f.size.toLong() else f.expectedSize.toLong()
        val kind = when (o.optString("k")) {
            "media" -> Kind.MEDIA
            "audio" -> Kind.AUDIO
            else -> Kind.DOC
        }
        return CloudFile(
            messageId = m.id,
            fileId = f.id,
            name = o.optString("n", "file_${m.id}"),
            size = o.optLong("s", VaultCrypto.plainSize(cipherSize)),
            date = m.date,
            kind = kind,
            folder = o.optString("f", ""),
            enc = true
        )
    }

    // ভল্ট লক থাকা অবস্থায় শেয়ার করা ফাইল: আনলকের পর আপলোড হয়
    private val queued = ArrayList<Uri>()
    val queuedCount = MutableStateFlow(0)
    fun enqueueShared(uris: List<Uri>) {
        synchronized(queued) { queued.addAll(uris); queuedCount.value = queued.size }
        if (keys != null) flushQueued()
    }
    private fun flushQueued() {
        if (!::appContext.isInitialized) return
        val l = synchronized(queued) { val c = queued.toList(); queued.clear(); queuedCount.value = 0; c }
        l.forEach { upload(appContext.contentResolver, it) }
    }

    /** TdManager.onUpdate থেকে ডাকা হয় (কিছু খায় না) */
    fun onUpdate(obj: TdApi.Object) {
        val ch = channelId
        if (ch == 0L || keys == null) return
        when (obj) {
            is TdApi.UpdateNewMessage -> if (obj.message.chatId == ch && obj.message.sendingState == null) scheduleReload()
            is TdApi.UpdateDeleteMessages -> if (obj.chatId == ch && obj.isPermanent) scheduleReload()
            else -> {}
        }
    }

    // ------------------------------------------------------------ আপলোড

    private fun kindOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg", "png", "gif", "webp", "heic", "mp4", "mkv", "mov", "webm", "3gp", "avi" -> "media"
            "mp3", "m4a", "ogg", "opus", "wav", "flac", "aac" -> "audio"
            else -> "doc"
        }
    }

    /** ক্যাপশনের দৈর্ঘ্যসীমার জন্য খুব লম্বা নাম ছাঁটে (এক্সটেনশন রেখে) */
    private fun fitName(n: String): String {
        if (n.length <= 200) return n
        val ext = n.substringAfterLast('.', "")
        val keep = 200 - (if (ext.isNotEmpty() && ext.length < 12) ext.length + 1 else 0)
        return n.take(keep) + (if (ext.isNotEmpty() && ext.length < 12) ".$ext" else "")
    }

    /**
     * ফাইল content:// থেকে পড়ে এনক্রিপ্ট করে শুধু এনক্রিপ্টেড বাইট চ্যানেলে পাঠায়।
     *
     * স্বাভাবিক আপলোডের মতোই (মিডিয়া-প্রস্তুতি চালু থাকলে): ফাইলের একটি সাময়িক প্লেইন কপি অ্যাপের প্রাইভেট ক্যাশে
     * রেখে থাম্বনেইল / seek-sheet / অ্যালবাম আর্ট / মেটাডাটা বানানো হয়। এগুলো ফোনেই এনক্রিপ্ট হয়ে আলাদা
     * "সাইডকার" মেসেজ হিসেবে ভল্টে যায়। কাজ শেষ হলেই প্লেইন কপি মুছে যায়। Telegram-এ কোনো প্লেইন থাম্বনেইল যায় না।
     */
    fun upload(resolver: ContentResolver, uri: Uri) {
        val k = keys
        val ch = channelId
        val folder = uploadFolder
        if (k == null || ch == 0L) {
            TdManager.message.value = tr("Unlock the encrypted vault first", "আগে এনক্রিপ্টেড ভল্ট আনলক করুন")
            return
        }
        val (rawName, size) = TdManager.queryNameAndSize(resolver, uri)
        val name = TdManager.sanitize(rawName)
        if (size > 0) {
            // ডুপ্লিকেট (ফোল্ডার + নাম + সাইজ মিললে) পুরোপুরি বাদ: কপি, থাম্বনেইল, এনক্রিপশন কিছুই হয় না
            val key = "V" + TdManager.dupKey(folder, name, size)
            if (items.value.any { it.folder == folder && it.name == name && it.size == size } || !TdManager.inflightKeys.add(key)) {
                val n = TdManager.dupCount.incrementAndGet()
                TdManager.message.value = tr("$n duplicate file(s) skipped", "$n টি ডুপ্লিকেট ফাইল বাদ দেওয়া হয়েছে")
                return
            }
        }
        val prepId = -(1_000_000 + prepCounter.incrementAndGet())
        TdManager.addTransfer(Transfer(prepId, name, 0f, true, 0L, preparing = true, total = size.coerceAtLeast(0L)))
        val prepOn = MediaPrepSettings.enabled.value && MediaPrep.kindOf(name) != PrepKind.OTHER

        exec.execute {
            var dir: File? = null
            var metaDir: File? = null
            try {
                if (TdManager.prepCancelled(prepId)) return@execute
                if (size > 0) {
                    val need = if (prepOn) size * 2 else size   // প্লেইন কপি + এনক্রিপ্টেড কপি
                    val free = StatFs(appContext.cacheDir.absolutePath).availableBytes
                    if (free < need + need / 50 + 50L * 1024 * 1024) {
                        TdManager.removeTransfer(prepId)
                        TdManager.message.value = tr("Not enough free space on the phone: $name", "ফোনে পর্যাপ্ত খালি জায়গা নেই: $name")
                        return@execute
                    }
                }
                val stamp = System.nanoTime()
                val d = File(appContext.cacheDir, "vault_up/$stamp").apply { mkdirs() }
                dir = d

                // ---- ধাপ ১ (শুধু প্রস্তুতি চালু থাকলে): সাময়িক প্লেইন কপি + দ্রুত থাম্বনেইল
                var plain: File? = null
                var prep: PrepInfo? = null
                if (prepOn) {
                    val md = File(appContext.cacheDir, "vault_meta/$stamp").apply { mkdirs() }
                    metaDir = md
                    val pf = File(md, name)
                    val digest = try { MessageDigest.getInstance("SHA-256") } catch (e: Exception) { null }
                    var lastCopyPct = -1
                    val report: (Long) -> Unit = { copied ->
                        if (size > 0) {
                            val pct = (copied * 100 / size).toInt()
                            if (pct != lastCopyPct) {
                                lastCopyPct = pct
                                TdManager.setPrepProgress(prepId, copied.toFloat() / size * 0.5f)
                            }
                        }
                    }
                    var fast = false
                    if (MediaPrep.isMp4Family(name)) {
                        val r = Mp4FastStart.tryCopy(resolver, uri, pf, digest, { TdManager.prepCancelled(prepId) }, report)
                        if (r == Mp4FastStart.Result.DONE) fast = true
                    }
                    if (!fast && !TdManager.prepCancelled(prepId)) {
                        digest?.reset()
                        var copied = 0L
                        (resolver.openInputStream(uri) ?: throw IllegalStateException(tr("Could not open file", "ফাইল খোলা যায়নি"))).use { input ->
                            FileOutputStream(pf).use { out ->
                                val buf = ByteArray(1 shl 20)
                                while (true) {
                                    if (TdManager.prepCancelled(prepId)) break
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    digest?.update(buf, 0, n)
                                    copied += n
                                    report(copied)
                                }
                            }
                        }
                    }
                    if (TdManager.prepCancelled(prepId)) {
                        d.deleteRecursively()
                        md.deleteRecursively()
                        return@execute
                    }
                    val hash = digest?.digest()?.joinToString("") { "%02x".format(it) }
                    TdManager.sourceTimeMs(resolver, uri).takeIf { it > 0 }?.let { pf.setLastModified(it) }
                    val q = MediaPrep.quick(pf, name, File(md, "meta"))
                    prep = PrepInfo(q?.thumb, q?.w ?: 0, q?.h ?: 0, hash, fast)
                    plain = pf
                }

                // ---- ধাপ ২: এনক্রিপ্ট (প্লেইন কপি থাকলে সেখান থেকে, নইলে সরাসরি content:// থেকে)
                val outFile = File(d, VaultCrypto.randomBytes(8).joinToString("") { "%02x".format(it) } + ".ucv")
                val total = plain?.length() ?: size
                val base = if (plain != null) 0.5f else 0f
                var lastPct = -1
                val source = if (plain != null) FileInputStream(plain)
                    else (resolver.openInputStream(uri) ?: throw IllegalStateException(tr("Could not open file", "ফাইল খোলা যায়নি")))
                val plainLen = source.use { input ->
                    BufferedOutputStream(FileOutputStream(outFile), 1 shl 16).use { os ->
                        VaultCrypto.encrypt(k, input, os, { done ->
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    TdManager.setPrepProgress(prepId, base + (1f - base) * done.toFloat() / total)
                                }
                            }
                        }, { TdManager.prepCancelled(prepId) })
                    }
                }
                if (TdManager.prepCancelled(prepId)) {
                    d.deleteRecursively()
                    metaDir?.deleteRecursively()
                    return@execute
                }
                val meta = JSONObject()
                    .put("n", fitName(name))
                    .put("s", plainLen)
                    .put("k", kindOf(name))
                    .apply { if (folder.isNotEmpty()) put("f", folder) }
                    .toString()
                sendEncrypted(ch, d, outFile, CAP_MARK + VaultCrypto.sealMeta(k, meta), name, prepId, metaDir, plain, prep, k)
            } catch (e: Exception) {
                TdManager.removeTransfer(prepId)
                dir?.deleteRecursively()
                metaDir?.deleteRecursively()
                if (!TdManager.prepCancelled(prepId)) {
                    TdManager.message.value = tr("Could not start upload: ${e.message}", "আপলোড শুরু করা যায়নি: ${e.message}")
                }
            } finally {
                TdManager.clearPrepCancelled(prepId)
            }
        }
    }

    private fun sendEncrypted(
        ch: Long, dir: File, file: File, caption: String, name: String, prepId: Int,
        metaDir: File?, plain: File?, prep: PrepInfo?, k: VaultCrypto.Keys
    ) {
        val inner = TdApi.InputDocument().apply {
            document = TdApi.InputFileLocal().apply { path = file.absolutePath }
            disableContentTypeDetection = true
        }
        // মূল মেসেজে কোনো প্লেইন থাম্বনেইল/মেটাডাটা যায় না (Telegram কিছুই বুঝবে না);
        // থাম্বনেইল ও মেটাডাটা আলাদা এনক্রিপ্টেড সাইডকার হয়ে যায় (sendSidecars দেখুন)
        val content = TdApi.InputMessageDocument().apply {
            document = inner
            this.caption = TdApi.FormattedText().apply {
                text = caption
                entities = emptyArray<TdApi.TextEntity>()
            }
        }
        val req = TdApi.SendMessage().apply {
            chatId = ch
            inputMessageContent = content
        }
        TdManager.send(req, onError = {
            TdManager.removeTransfer(prepId)
            dir.deleteRecursively()
            metaDir?.deleteRecursively()
        }) { obj ->
            val sent = obj as? TdApi.Message
            val c = sent?.content
            if (sent != null && c is TdApi.MessageDocument) {
                val fid = c.document.document.id
                pending[sent.id] = VaultUpload(fid, name, dir, metaDir)
                TdManager.addTransfer(Transfer(fid, name, 0f, true, sent.id))
                // মূল ফাইল পাঠানোর সাথে সাথেই ভারী কাজ (seek-sheet, অ্যালবাম আর্ট, তথ্য) ব্যাকগ্রাউন্ডে শুরু
                if (metaDir != null && plain != null) {
                    MetaPipeline.start(sent.id, MetaJob(metaDir, plain, name, prep, k))
                }
            } else {
                dir.deleteRecursively()
                metaDir?.deleteRecursively()
            }
            TdManager.removeTransfer(prepId)
        }
    }

    /**
     * MetaPipeline ডাকে (মূল ফাইল পাঠানো শেষ + তৈরি শেষ হলে)। থাম্বনেইল ও সাইডকার ফোনেই এনক্রিপ্ট করে
     * ভল্ট-চ্যানেলে পাঠায়; ক্যাপশনে (এনক্রিপ্টেড) মূল মেসেজ আইডি থাকে। ব্যর্থ হলে মূল ফাইলে কোনো প্রভাব নেই।
     */
    internal fun sendSidecars(mainId: Long, built: File?, job: MetaJob) {
        val k = job.keys
        if (k != null && built != null && MediaPrep.kindOf(job.name) == PrepKind.PHOTO) {
            // ছবি: আলাদা থাম্বনেইল/মেটাডাটা মেসেজ নয় — ব্যাচের সেগমেন্টে (PhotoStore) যায়
            sideExec.execute {
                try { PhotoStore.add(k, mainId, built) } catch (_: Throwable) {} finally { job.dir.deleteRecursively() }
            }
            return
        }
        val thumb = job.prep?.thumb?.takeIf { it.exists() }
        if (k == null || channelId == 0L || (built == null && thumb == null)) {
            job.dir.deleteRecursively()
            return
        }
        // TDLib-এর আপডেট থ্রেডে ভারী কাজ নয়: আলাদা থ্রেডে
        sideExec.execute {
            try {
                if (thumb != null) sendSide(k, thumb, mainId, "t")
                if (built != null) sendSide(k, built, mainId, "m")
            } catch (_: Throwable) {
            } finally {
                job.dir.deleteRecursively()    // প্লেইন থাম্বনেইল/মেটাডাটার সাময়িক ফাইল সরানো; যা গেছে সব এনক্রিপ্টেড কপি
            }
        }
    }

    private fun sendSide(k: VaultCrypto.Keys, src: File, mainId: Long, type: String) {
        val ch = channelId
        if (ch == 0L) return
        val dir = File(appContext.cacheDir, "vault_up/side_${System.nanoTime()}_$type").apply { mkdirs() }
        try {
            val out = File(dir, VaultCrypto.randomBytes(8).joinToString("") { "%02x".format(it) } + ".ucv")
            FileInputStream(src).use { input ->
                BufferedOutputStream(FileOutputStream(out), 1 shl 16).use { os ->
                    VaultCrypto.encrypt(k, input, os, {}, { false })
                }
            }
            val cap = SIDE_MARK + VaultCrypto.sealMeta(k, JSONObject().put("m", mainId).put("t", type).toString())
            val content = TdApi.InputMessageDocument().apply {
                document = TdApi.InputDocument().apply {
                    document = TdApi.InputFileLocal().apply { path = out.absolutePath }
                    disableContentTypeDetection = true
                }
                caption = TdApi.FormattedText().apply {
                    text = cap
                    entities = emptyArray<TdApi.TextEntity>()
                }
            }
            val req = TdApi.SendMessage().apply {
                chatId = ch
                inputMessageContent = content
            }
            TdManager.send(req, onError = { dir.deleteRecursively() }) { obj ->
                val sent = obj as? TdApi.Message
                if (sent != null) sidePending[sent.id] = dir else dir.deleteRecursively()
            }
        } catch (e: Throwable) {
            dir.deleteRecursively()
        }
    }

    /** UpdateMessageSendSucceeded: ভল্টের আপলোড (মূল ফাইল বা সাইডকার) হলে true */
    /** সেগমেন্ট-মেসেজ পাঠানো: সফল হলে cb(নতুন আইডি), ব্যর্থ হলে cb(null) */
    private val segPending = ConcurrentHashMap<Long, (Long?) -> Unit>()

    internal fun segCaption(k: VaultCrypto.Keys, kind: String, n: Int): String =
        SEG_MARK + VaultCrypto.sealMeta(k, JSONObject().put("g", kind).put("n", n).toString())

    internal fun sendSegment(file: File, cap: String, cb: (Long?) -> Unit) {
        val ch = channelId
        if (ch == 0L) {
            cb(null)
            return
        }
        val content = TdApi.InputMessageDocument().apply {
            document = TdApi.InputDocument().apply {
                document = TdApi.InputFileLocal().apply { path = file.absolutePath }
                disableContentTypeDetection = true
            }
            this.caption = TdApi.FormattedText().apply {
                text = cap
                entities = emptyArray<TdApi.TextEntity>()
            }
        }
        val req = TdApi.SendMessage().apply {
            chatId = ch
            inputMessageContent = content
        }
        TdManager.send(req, onError = { cb(null) }) { obj ->
            val sent = obj as? TdApi.Message
            if (sent != null) segPending[sent.id] = cb else cb(null)
        }
    }

    fun onSendSucceeded(oldId: Long, newId: Long): Boolean {
        segPending.remove(oldId)?.let {
            it(newId)
            return true
        }
        sidePending.remove(oldId)?.let {
            it.deleteRecursively()
            scheduleReload()
            return true
        }
        val p = pending.remove(oldId) ?: return false
        TdManager.removeTransfer(p.fileId)
        TdManager.markDone(p.name, true)
        AutoUpload.onUploaded(p.name)
        p.dir.deleteRecursively()
        if (p.metaDir != null) MetaPipeline.onMainSent(oldId, newId)   // এবার সাইডকার পাঠানোর পালা
        scheduleReload()
        return true
    }

    fun onSendFailed(oldId: Long, newMessageId: Long, err: String): Boolean {
        segPending.remove(oldId)?.let {
            TdManager.send(TdApi.DeleteMessages().apply {
                chatId = channelId
                messageIds = longArrayOf(newMessageId)
                revoke = true
            })
            it(null)
            return true
        }
        sidePending.remove(oldId)?.let {
            // সাইডকার ব্যর্থ হলে চুপচাপ বাদ; মূল ফাইলে কোনো সমস্যা নেই
            it.deleteRecursively()
            TdManager.send(TdApi.DeleteMessages().apply {
                chatId = channelId
                messageIds = longArrayOf(newMessageId)
                revoke = true
            })
            return true
        }
        val p = pending.remove(oldId) ?: return false
        TdManager.removeTransfer(p.fileId)
        p.dir.deleteRecursively()
        if (p.metaDir != null) {
            MetaPipeline.cancel(oldId)
            p.metaDir.deleteRecursively()
        }
        TdManager.send(TdApi.DeleteMessages().apply {
            chatId = channelId
            messageIds = longArrayOf(newMessageId)
            revoke = true
        })
        TdManager.message.value = tr("Upload failed: $err", "আপলোড ব্যর্থ: $err")
        return true
    }

    /** চলমান ভল্ট-আপলোড বাতিল করলে true */
    fun cancelUpload(t: Transfer): Boolean {
        val p = pending.remove(t.messageId) ?: return false
        TdManager.send(TdApi.DeleteMessages().apply {
            chatId = channelId
            messageIds = longArrayOf(t.messageId)
            revoke = true
        })
        TdManager.removeTransfer(p.fileId)
        p.dir.deleteRecursively()
        if (p.metaDir != null) {
            MetaPipeline.cancel(t.messageId)
            p.metaDir.deleteRecursively()
        }
        return true
    }

    // ------------------------------------------- থাম্বনেইল / মেটাডাটা পড়া

    /** এনক্রিপ্টেড সাইডকার-ফাইল নামায় (সম্পূর্ণ নামলে স্থানীয় পাথ)। ব্যাকগ্রাউন্ড থ্রেডে ডাকুন। */
    internal fun downloadCipher(fileId: Int, timeoutMs: Long): String? {
        val f = call(TdApi.DownloadFile().apply {
            this.fileId = fileId
            priority = 24
            offset = 0
            limit = 0
            synchronous = true
        }, timeoutMs) as? TdApi.File ?: return null
        return if (f.local.isDownloadingCompleted && f.local.path.isNotEmpty()) f.local.path else null
    }

    /** তালিকার থাম্বনেইল: নামিয়ে ডিক্রিপ্ট করে JPEG বাইট দেয় (শুধু মেমরিতে)। না থাকলে null। */
    fun thumbBytes(mainId: Long): ByteArray? {
        val k = keys ?: return null
        val ref = sideMap[mainId]?.thumb ?: return null
        if (ref.size > 4L * 1024 * 1024) return null
        val path = downloadCipher(ref.fileId, 60_000L) ?: return null
        return try {
            val bos = ByteArrayOutputStream()
            VaultCrypto.decrypt(k, path, bos)
            bos.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    /** পূর্ণ সাইডকার (seek-sheet, অ্যালবাম আর্ট, ফাইলের তথ্য): নামিয়ে ডিক্রিপ্ট করে শুধু মেমরিতে খোলে। */
    fun loadSidecar(mainId: Long): SidecarData? {
        val k = keys ?: return null
        val ref = sideMap[mainId]?.full ?: return null
        if (ref.size > 48L * 1024 * 1024) return null
        val path = downloadCipher(ref.fileId, 90_000L) ?: return null
        return try {
            val bos = ByteArrayOutputStream()
            VaultCrypto.decrypt(k, path, bos)
            val mem = HashMap<String, ByteArray>()
            ZipInputStream(bos.toByteArray().inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (!e.isDirectory) mem[e.name] = z.readBytes()
                    e = z.nextEntry
                }
            }
            val metaBytes = mem["meta.json"] ?: return null
            SidecarData("", JSONObject(String(metaBytes, Charsets.UTF_8)), mem)
        } catch (e: Exception) {
            null
        }
    }

    // --------------------------------------------------- ডাউনলোড/মোছা

    /**
     * নামানো এনক্রিপ্টেড ফাইল ডিক্রিপ্ট করে অস্থায়ী ফোল্ডারে রাখে। ব্যাকগ্রাউন্ড থ্রেডে ডাকুন।
     * ব্যর্থ হলে null (বার্তা সেট হয়)।
     */
    fun decryptToCache(cipherPath: String, name: String): File? {
        val k = keys
        if (k == null) {
            TdManager.message.value = tr("The vault is locked", "ভল্ট লক করা আছে")
            return null
        }
        return try {
            val dir = File(appContext.cacheDir, "vault_plain/${System.nanoTime()}").apply { mkdirs() }
            val out = File(dir, TdManager.sanitize(name))
            BufferedOutputStream(FileOutputStream(out), 1 shl 16).use { VaultCrypto.decrypt(k, cipherPath, it) }
            out
        } catch (e: Exception) {
            TdManager.message.value = tr("Could not decrypt: ${e.message}", "ডিক্রিপ্ট করা যায়নি: ${e.message}")
            null
        }
    }

    /** নাম ও/অথবা ফোল্ডার বদল: এনক্রিপ্টেড ক্যাপশন নতুন করে সিল করে এডিট করা হয় ("" = রুট) */
    fun editMeta(f: CloudFile, newName: String = f.name, newFolder: String = f.folder) {
        val k = keys
        val ch = channelId
        if (k == null || ch == 0L) return
        val name = fitName(TdManager.sanitize(newName.trim()).ifEmpty { f.name })
        val folder = newFolder.trim()
        if (name == f.name && folder == f.folder) return
        val meta = JSONObject().put("n", name).put("s", f.size).put("k", kindOf(name))
            .apply { if (folder.isNotEmpty()) put("f", folder) }.toString()
        val req = TdApi.EditMessageCaption().apply {
            chatId = ch
            messageId = f.messageId
            caption = TdApi.FormattedText().apply {
                text = CAP_MARK + VaultCrypto.sealMeta(k, meta)
                entities = emptyArray<TdApi.TextEntity>()
            }
        }
        TdManager.send(req, onError = {
            TdManager.message.value = tr("Could not update \"${f.name}\"", "\"${f.name}\" বদলানো যায়নি")
        }) {
            items.value = items.value.map { if (it.messageId == f.messageId) it.copy(name = name, folder = folder) else it }
        }
    }

    fun delete(list: List<CloudFile>) {
        val ch = channelId
        if (ch == 0L || list.isEmpty()) return
        // মূল ফাইলের সাথের থাম্বনেইল/মেটাডাটা সাইডকারও মুছে ফেলা হয়
        val sm = sideMap
        val allIds = list.flatMap { f ->
            listOfNotNull(f.messageId, sm[f.messageId]?.thumb?.messageId, sm[f.messageId]?.full?.messageId)
        }
        allIds.chunked(100).forEach { chunk ->
            TdManager.send(TdApi.DeleteMessages().apply {
                chatId = ch
                messageIds = chunk.toLongArray()
                revoke = true
            })
        }
        val gone = list.map { it.messageId }.toSet()
        LocalIndex.remove(gone)
        PhotoStore.remove(gone)
        items.value = items.value.filterNot { it.messageId in gone }
    }
}
