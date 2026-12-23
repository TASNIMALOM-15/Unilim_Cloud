package com.unofficial.unlimcloud

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private class DownloadJob(val file: CloudFile, val name: String, val action: DownloadAction, val seq: Long, val mirrorKey: String? = null) {
    @Volatile var state: TState = TState.QUEUED
    @Volatile var retries: Int = 0
}

private class PendingSend(
    val dir: File, val dst: File, val name: String, val prepId: Int?, val folder: String,
    val prep: PrepInfo? = null
)

/** সাইডকার (প্রিভিউ-তথ্যের ফাইল) কোন মূল ফাইলের, এবং কোথায় আছে */
data class SidecarRef(val messageId: Long, val fileId: Int, val size: Long)

private class SidecarPending(val mainId: Long, val dir: File, val slotKey: Long = 0L)

/**
 * TDLib (Telegram-এর অফিসিয়াল লাইব্রেরি) এর মাধ্যমে "Saved Messages"-কে ক্লাউড স্টোরেজ হিসেবে ব্যবহার করে।
 */
object TdManager {

    val auth = MutableStateFlow(Auth.Starting)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val message = MutableStateFlow<String?>(null)

    val files = MutableStateFlow<List<CloudFile>>(emptyList())
    val loading = MutableStateFlow(false)
    val hasMore = MutableStateFlow(false)
    val currentFilter = MutableStateFlow(Filter.ALL)
    val transfers = MutableStateFlow<Map<Int, Transfer>>(emptyMap())
    val failedUploads = MutableStateFlow<List<FailedUpload>>(emptyList())

    /** থাম্বনেইল: fileId -> লোকাল পাথ (নামানো শেষ হলে) */
    val thumbs = MutableStateFlow<Map<Int, String>>(emptyMap())

    /** ইমেজ ভিউয়ারের জন্য নামানো ছবির পাথ (মেসেজ আইডি -> পাথ; "" = ব্যর্থ) */
    val viewPaths = MutableStateFlow<Map<Long, String>>(emptyMap())

    /** ভিউ: 0 = তালিকা, ২–৫ = প্রতি লাইনে কতটি গ্রিড কলাম */
    val viewColumns = MutableStateFlow(0)

    val sortMode = MutableStateFlow(SortMode.DATE_DESC)
    val query = MutableStateFlow("")
    val pendingAction = MutableStateFlow<FileAction?>(null)

    val failedDownloads = MutableStateFlow<List<FailedDownload>>(emptyList())
    val recentDone = MutableStateFlow<List<DoneItem>>(emptyList())
    val completedCount = MutableStateFlow(0)       // বর্তমান ব্যাচে কয়টি কাজ শেষ হয়েছে
    val accountName = MutableStateFlow("")
    val customFolders = MutableStateFlow<Set<String>>(emptySet())  // খালি ফোল্ডারও রাখার জন্য

    private var initialized = false
    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences

    private var client: Client? = null
    private var chatId = 0L
    fun driveChatId(): Long = chatId
    private var savedApiId = 0
    private var savedApiHash = ""
    private var pendingReset = false

    private var generation = 0
    private var oldestMessageId = 0L

    private val downloads = ConcurrentHashMap<Int, DownloadJob>()  // fileId -> কাজ
    private var loadAll = false   // সাজানো/খোঁজার সময় সব পেজ লোড করা হয়
    private var needAll = false   // ফোল্ডার দেখার সময় সব ফাইল দরকার
    private val uploadFolders = ConcurrentHashMap<Long, String>()  // temp messageId -> ফোল্ডার
    private val uploadFileIds = ConcurrentHashMap<Long, Int>()    // temp messageId -> fileId
    private val uploadTempDirs = ConcurrentHashMap<Long, File>()  // temp messageId -> temp dir

    private const val PAGE_SIZE = 50

    // ফাইল-তালিকা তৈরির কাজ মেইন থ্রেডের বাইরে (অনেক ফাইল একসাথে দিলে UI আটকায় না)
    private val intakeExecutor = Executors.newSingleThreadExecutor()
    private val autoRetries = ConcurrentHashMap<String, Int>()
    private val retryTimer = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var uploadsRestored = false

    // ডুপ্লিকেট এড়ানো: ক্লাউডে থাকা ফাইলের (ফোল্ডার+নাম+সাইজ) তালিকা; মিললে কপি/থাম্বনেইল/প্রিভিউ কিছুই হয় না
    private val knownKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    internal val inflightKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var knownReady = false
    internal val dupCount = AtomicInteger(0)
    private val batchUp = AtomicInteger(0)
    private val dupVid = AtomicInteger(0)
    private val dupImg = AtomicInteger(0)
    @Volatile private var lastDupAt = 0L

    /** ডুপ্লিকেট বাদ পড়লে একটাই সারসংক্ষেপ ব্যানার: "Detected 12 videos, already uploaded" (শুধু নাম+সাইজ মিলিয়ে, ভারী কাজ নেই) */
    internal fun noteDup(name: String) {
        val now = System.currentTimeMillis()
        if (now - lastDupAt > 8000L && transfers.value.isEmpty()) { dupCount.set(0); dupVid.set(0); dupImg.set(0) }
        lastDupAt = now
        val n = dupCount.incrementAndGet()
        when (name.substringAfterLast('.', "").lowercase()) {
            "mp4", "mkv", "mov", "m4v", "3gp", "webm", "avi" -> dupVid.incrementAndGet()
            "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp" -> dupImg.incrementAndGet()
        }
        val v = dupVid.get(); val i = dupImg.get(); val o = n - v - i
        val parts = ArrayList<String>()
        if (v > 0) parts.add(tr("$v video(s)", "$v টি ভিডিও"))
        if (i > 0) parts.add(tr("$i photo(s)", "$i টি ছবি"))
        if (o > 0) parts.add(tr("$o file(s)", "$o টি ফাইল"))
        message.value = tr("Detected ${parts.joinToString(", ")}, already uploaded — skipped", "${parts.joinToString(", ")} আগেই আপলোড করা আছে — বাদ দেওয়া হয়েছে")
    }
    private val dupNumSuffix = Regex("\\s?\\(\\d+\\)(?=\\.[^.]*$|$)")
    /** নাম ছোট হাতের + "(1)" সংখ্যা-প্রত্যয় বাদ: "video(1).mp4" আর "video.mp4" একই ধরা হয় */
    internal fun dupKey(folder: String, name: String, size: Long) = "$folder\u0000${name.lowercase().replace(dupNumSuffix, "")}\u0000$size"

    // মূল (ফোন-সাইডের) সাইজ: ফাস্ট-স্টার্ট রূপান্তরে ক্লাউডের সাইজ বদলে গেলেও যেন ডুপ্লিকেট ধরা পড়ে
    private val origByName = ConcurrentHashMap<String, String>()   // folder\u0000name -> মূল key
    private val origOf = ConcurrentHashMap<String, String>()       // ক্লাউড key -> মূল key
    private val origLock = Any()
    private fun origFile() = File(appContext.filesDir, "orig_keys.txt")

    private fun loadOrig() {
        try {
            val f = origFile()
            if (!f.isFile) return
            f.forEachLine { line ->
                val p = line.split('\t')
                if (p.size == 2 && knownKeys.contains(p[0])) { origOf[p[0]] = p[1]; knownKeys.add(p[1]) }
            }
        } catch (_: Throwable) {}
    }

    private fun recordOrig(cloudKey: String, folder: String, name: String) {
        val orig = origByName.remove("$folder\u0000$name") ?: return
        if (orig == cloudKey) return
        knownKeys.add(orig); origOf[cloudKey] = orig
        try { synchronized(origLock) { origFile().appendText("$cloudKey\t$orig\n") } } catch (_: Throwable) {}
    }

    /** শুধু intake থ্রেড থেকে: প্রথমবার ক্লাউডের পুরো তালিকা এনে সূচি বানায় */
    private fun ensureKnown() {
        if (knownReady) return
        val l = fetchAllFiles() ?: return
        l.forEach { knownKeys.add(dupKey(it.folder, it.name, it.size)) }
        loadOrig()
        knownReady = true
    }
    private val reloadPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val progTs = ConcurrentHashMap<Int, Long>()

    /** একসাথে অনেক ইভেন্ট এলে (বহু ফাইল শেষ হওয়া) বারবার না লোড করে ০.৮ সেকেন্ডে একবার লোড */
    private fun reloadSoon() {
        if (reloadPending.compareAndSet(false, true)) {
            retryTimer.schedule(Runnable { reloadPending.set(false); reload() }, 800, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    // মূল ফাইলের মেসেজ আইডি -> তার প্রিভিউ-তথ্যের (সাইডকার) মেসেজ
    private val sidecars = ConcurrentHashMap<Long, SidecarRef>()
    private val sidecarTemp = ConcurrentHashMap<Long, SidecarPending>()   // পাঠানো চলছে এমন সাইডকার
    private const val SIDECAR_MARK = "🧩UC1"

    fun sidecarRef(mainMessageId: Long): SidecarRef? = sidecars[mainMessageId]

    // ফাইল কপি একটার পর একটা চলে, যাতে ফোনের স্টোরেজে চাপ না পড়ে
    private val copyExecutor = Executors.newFixedThreadPool(2)

    // ট্রান্সফার কিউ: একসাথে কয়টি ডাউনলোড/আপলোড চলবে তা সেটিংসে ঠিক করা যায়
    val maxDownloads = MutableStateFlow(3)
    val maxUploads = MutableStateFlow(3)
    private val dlSeq = java.util.concurrent.atomic.AtomicLong(0)
    private val pendingSends = java.util.concurrent.ConcurrentLinkedQueue<PendingSend>()
    private val activeSends = AtomicInteger(0)
    private val speedTrack = ConcurrentHashMap<Int, LongArray>()   // fileId -> [সময়, বাইট, গতি]
    private val prepCounter = AtomicInteger(0)
    private val cancelledPreps: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private val thumbRequested: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    // ------------------------------------------------------------------ init

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences("unlim_cloud", Context.MODE_PRIVATE)
        UploadJournal.init(appContext)
        MediaPrep.init(appContext)
        MediaPrepSettings.init(appContext)
        FolderMirror.init(appContext)
        try {
            System.loadLibrary("tdjni")
        } catch (e: Throwable) {
            error.value = tr("Could not load TDLib: ${e.message}", "TDLib লোড করা যায়নি: ${e.message}")
        }
        cleanOldUploadCache()
        viewColumns.value = prefs.getInt("view_columns", 3)
        sortMode.value = try {
            SortMode.valueOf(prefs.getString("sort_mode", SortMode.DATE_DESC.name) ?: SortMode.DATE_DESC.name)
        } catch (e: Exception) {
            SortMode.DATE_DESC
        }
        loadAll = sortMode.value != SortMode.DATE_DESC
        maxDownloads.value = prefs.getInt("max_downloads", 3).coerceIn(1, 8)
        maxUploads.value = prefs.getInt("max_uploads", 3).coerceIn(1, 6)
        wifiOnly.value = prefs.getBoolean("wifi_only", false)
        retryTimer.scheduleWithFixedDelay({ try { uploadWatchdog() } catch (_: Throwable) {} }, 5, 5, java.util.concurrent.TimeUnit.SECONDS)
        if (wifiOnly.value) try { registerNetCb() } catch (_: Throwable) {}
        customFolders.value = prefs.getStringSet("folders", emptySet())?.toSet() ?: emptySet()
        if (hasEmbeddedCredentials) {
            savedApiId = BuildConfig.TG_API_ID
            savedApiHash = BuildConfig.TG_API_HASH
        } else {
            // বিল্ডে credentials না থাকলে আগের মতো ইউজারের দেওয়া মান (ফলব্যাক)
            savedApiId = prefs.getInt("api_id", 0)
            savedApiHash = prefs.getString("api_hash", "") ?: ""
        }
        if (savedApiId == 0 || savedApiHash.isBlank()) {
            auth.value = Auth.NeedCredentials
        } else {
            startClient()
        }
    }

    /** বিল্ডের সময় api_id/api_hash ঢুকে থাকলে true: তখন ইউজারকে কিছু দিতে হয় না */
    val hasEmbeddedCredentials: Boolean
        get() = BuildConfig.TG_API_ID > 0 && BuildConfig.TG_API_HASH.length >= 8

    fun saveCredentials(apiId: Int, apiHash: String) {
        savedApiId = apiId
        savedApiHash = apiHash.trim()
        prefs.edit().putInt("api_id", apiId).putString("api_hash", savedApiHash).apply()
        error.value = null
        startClient()
    }

    fun resetCredentials() {
        if (hasEmbeddedCredentials) return
        prefs.edit().remove("api_id").remove("api_hash").apply()
        savedApiId = 0
        savedApiHash = ""
        error.value = null
        val c = client
        if (c == null) {
            auth.value = Auth.NeedCredentials
        } else {
            pendingReset = true
            send(TdApi.Close())
        }
    }

    @Synchronized
    private fun startClient() {
        if (client != null) return
        auth.value = Auth.Starting
        try {
            Client.execute(TdApi.SetLogVerbosityLevel().apply { newVerbosityLevel = 1 })
        } catch (e: Throwable) {
            // গুরুত্বপূর্ণ নয়
        }
        client = Client.create(Client.ResultHandler { obj -> onUpdate(obj) }, null, null)
    }

    // ---------------------------------------------------------------- TDLib I/O

    internal fun send(
        function: TdApi.Function<*>,
        onError: (() -> Unit)? = null,
        callback: ((TdApi.Object) -> Unit)? = null
    ) {
        client?.send(function, Client.ResultHandler { obj ->
            if (obj is TdApi.Error) {
                reportError(obj)
                onError?.invoke()
            } else {
                callback?.invoke(obj)
            }
        })
    }

    private fun reportError(e: TdApi.Error) {
        error.value = "${e.message} (${e.code})"
        busy.value = false
        loading.value = false
    }

    private fun onUpdate(obj: TdApi.Object) {
        EncVault.onUpdate(obj)
        ChannelsRepo.onUpdate(obj)
        FolderMirror.onUpdate(obj, chatId)
        when (obj) {
            is TdApi.UpdateAuthorizationState -> handleAuth(obj.authorizationState)
            is TdApi.UpdateFile -> handleFile(obj.file)
            is TdApi.UpdateConnectionState -> if (obj.state is TdApi.ConnectionStateReady && failedUploads.value.isNotEmpty()) {
                failedUploads.value.forEach { autoRetries.remove(it.dirPath); retryUpload(it) }
            }
            is TdApi.UpdateMessageSendSucceeded -> {
                if (EncVault.onSendSucceeded(obj.oldMessageId, obj.message.id)) return
                val sp = sidecarTemp.remove(obj.oldMessageId)
                if (sp != null) {
                    // প্রিভিউ-তথ্যের ফাইল পাঠানো শেষ
                    val c = obj.message.content
                    if (c is TdApi.MessageDocument) {
                        sidecars[sp.mainId] = SidecarRef(obj.message.id, c.document.document.id, sizeOf(c.document.document))
                    }
                    sp.dir.deleteRecursively()
                    releaseMetaSlot(sp.slotKey)
                    MetaPipeline.finished()
                    return
                }
                val doneName = uploadFileIds[obj.oldMessageId]?.let { transfers.value[it]?.name }
                if (doneName != null) { markDone(doneName, true); AutoUpload.onUploaded(doneName) }
                toCloudFile(obj.message)?.let { val k = dupKey(it.folder, it.name, it.size); knownKeys.add(k); recordOrig(k, it.folder, it.name) }
                finishUpload(obj.oldMessageId, success = true)
                MetaPipeline.onMainSent(obj.oldMessageId, obj.message.id)
                reloadSoon()
            }
            is TdApi.UpdateMessageSendFailed -> {
                val tempId = obj.oldMessageId
                if (EncVault.onSendFailed(tempId, obj.message.id, obj.error.message)) return
                val failedSidecar = sidecarTemp.remove(tempId)
                if (failedSidecar != null) {
                    // প্রিভিউ-তথ্য ব্যর্থ হলে চুপচাপ বাদ; মূল ফাইলে কোনো সমস্যা নেই
                    failedSidecar.dir.deleteRecursively()
                    releaseMetaSlot(failedSidecar.slotKey)
                    MetaPipeline.finished()
                    send(TdApi.DeleteMessages().apply {
                        chatId = this@TdManager.chatId
                        messageIds = longArrayOf(obj.message.id)
                        revoke = true
                    })
                    return
                }
                val fid = uploadFileIds[tempId]
                val name = fid?.let { transfers.value[it]?.name } ?: "file"
                val dir = uploadTempDirs[tempId]
                finishUpload(tempId, deleteFiles = false)   // আবার চেষ্টার জন্য ফাইল রেখে দেওয়া
                val folderOfFailed = uploadFolders.remove(tempId) ?: ""
                var willRetry = false
                if (dir != null) {
                    val fu = FailedUpload(tempId, name, dir.absolutePath, folderOfFailed)
                    failedUploads.update { it + fu }
                    // নেটওয়ার্ক/সার্ভারের সাময়িক সমস্যায় নিজে থেকেই ৪ বার পর্যন্ত আবার চেষ্টা (৫,১০,২০,৪০ সেকেন্ড পরে)
                    val n = (autoRetries[fu.dirPath] ?: 0) + 1
                    if (n <= 40 && obj.error.code !in intArrayOf(400, 401, 403, 413)) {
                        autoRetries[fu.dirPath] = n
                        willRetry = true
                        retryTimer.schedule(Runnable {
                            if (failedUploads.value.any { it.id == fu.id }) retryUpload(fu)
                        }, minOf(5L shl minOf(n - 1, 6), 300L), java.util.concurrent.TimeUnit.SECONDS)
                    }
                }
                // ব্যর্থ মেসেজটি চ্যাট থেকে সরিয়ে ফেলা (চেষ্টা করা হয়, না পারলেও ক্ষতি নেই)
                send(TdApi.DeleteMessages().apply {
                    chatId = this@TdManager.chatId
                    messageIds = longArrayOf(obj.message.id)
                    revoke = true
                })
                if (!willRetry) message.value = tr("Upload failed: ${obj.error.message}", "আপলোড ব্যর্থ: ${obj.error.message}")
            }
            is TdApi.UpdateNewMessage -> {
                // অন্য ডিভাইস/ওয়েবসাইট থেকে আসা ফাইল
                if (obj.message.chatId == chatId && obj.message.sendingState == null) reloadSoon()
            }
            is TdApi.UpdateDeleteMessages -> {
                if (obj.chatId == chatId && obj.isPermanent) reloadSoon()
            }
            else -> {}
        }
    }

    // ------------------------------------------------------------------- auth

    private fun handleAuth(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> setParameters()
            is TdApi.AuthorizationStateWaitPhoneNumber -> setAuth(Auth.WaitPhone)
            is TdApi.AuthorizationStateWaitCode -> setAuth(Auth.WaitCode)
            is TdApi.AuthorizationStateWaitPassword -> setAuth(Auth.WaitPassword)
            is TdApi.AuthorizationStateReady -> {
                setAuth(Auth.Ready)
                onReady()
                EncVault.onReady(appContext)
                try { CacheManager.enforce(appContext) } catch (_: Throwable) {}
                FolderMirror.requestSync(4_000L)
            }
            is TdApi.AuthorizationStateLoggingOut -> {}
            is TdApi.AuthorizationStateClosing -> {}
            is TdApi.AuthorizationStateClosed -> {
                EncVault.lock()
                client = null
                chatId = 0L
                files.value = emptyList()
                sidecars.clear()
                transfers.value = emptyMap()
                failedUploads.value = emptyList()
                UploadJournal.clear()
                knownKeys.clear(); inflightKeys.clear(); knownReady = false
                uploadsRestored = false
                if (pendingReset) {
                    pendingReset = false
                    auth.value = Auth.NeedCredentials
                } else {
                    Thread { startClient() }.start()
                }
            }
            else -> setAuth(Auth.Unsupported)
        }
    }

    private fun setAuth(a: Auth) {
        busy.value = false
        error.value = null
        auth.value = a
    }

    private fun setParameters() {
        val p = TdApi.SetTdlibParameters().apply {
            databaseDirectory = File(appContext.filesDir, "tdlib").absolutePath
            filesDirectory = File(appContext.filesDir, "tdfiles").absolutePath
            databaseEncryptionKey = ByteArray(0)
            useFileDatabase = true
            useChatInfoDatabase = true
            useMessageDatabase = true
            useSecretChats = false
            apiId = savedApiId
            apiHash = savedApiHash
            systemLanguageCode = "en"
            deviceModel = Build.MODEL
            systemVersion = Build.VERSION.RELEASE
            applicationVersion = "1.0.0"
        }
        send(p)
    }

    fun submitPhone(phone: String) {
        error.value = null
        busy.value = true
        send(TdApi.SetAuthenticationPhoneNumber().apply { phoneNumber = phone.trim() }, onError = { Security.log(tr("Telegram login failed: phone number", "Telegram লগইন ব্যর্থ: ফোন নম্বর")) }) {
            busy.value = false
        }
    }

    fun submitCode(code: String) {
        error.value = null
        busy.value = true
        send(TdApi.CheckAuthenticationCode().apply { this.code = code.trim() }, onError = { Security.log(tr("Telegram login failed: wrong code", "Telegram লগইন ব্যর্থ: ভুল কোড")) }) {
            busy.value = false
        }
    }

    fun submitPassword(password: String) {
        error.value = null
        busy.value = true
        send(TdApi.CheckAuthenticationPassword().apply { this.password = password }, onError = { Security.log(tr("Telegram login failed: wrong password", "Telegram লগইন ব্যর্থ: ভুল পাসওয়ার্ড")) }) {
            busy.value = false
        }
    }

    fun logout() {
        send(TdApi.LogOut())
    }

    // ------------------------------------------------------------- file list

    private const val DRIVE_TITLE = "☁️ Unlim Drive"
    private const val DRIVE_DESC = "UCDRIVE1"

    private fun onReady() {
        send(TdApi.GetMe()) { me ->
            if (me is TdApi.User) {
                accountName.value = listOf(me.firstName, me.lastName).filter { !it.isNullOrBlank() }.joinToString(" ")
                Thread { openDriveChannel() }.start()
            }
        }
    }

    /** সাধারণ (নন-এনক্রিপ্টেড) ড্রাইভ: নিজস্ব প্রাইভেট চ্যানেল। টেলিগ্রাম থেকে এখানে ফরোয়ার্ড করা ফাইলও দেখা যায়। */
    private fun openDriveChannel() {
        var id = prefs.getLong("drive_chan", 0L)
        if (id != 0L && callBlocking(TdApi.GetChat().apply { chatId = id }) !is TdApi.Chat) id = 0L
        if (id == 0L) id = findDriveChannel()
        if (id == 0L) {
            val r = callBlocking(TdApi.CreateNewSupergroupChat().apply {
                title = DRIVE_TITLE
                isChannel = true
                description = DRIVE_DESC
            }, 30_000L)
            id = (r as? TdApi.Chat)?.id ?: 0L
            if (id == 0L) message.value = tr("Could not create the drive channel", "ড্রাইভ চ্যানেল তৈরি করা যায়নি") +
                ((r as? TdApi.Error)?.let { ": ${it.message}" } ?: "")
        }
        if (id != 0L) {
            prefs.edit().putLong("drive_chan", id).apply()
            chatId = id
            reload()
            restoreUploads()
        }
    }

    private fun findDriveChannel(): Long {
        callBlocking(TdApi.LoadChats().apply { chatList = TdApi.ChatListMain(); limit = 200 })
        val chats = callBlocking(TdApi.GetChats().apply { chatList = TdApi.ChatListMain(); limit = 200 }) as? TdApi.Chats ?: return 0L
        for (cid in chats.chatIds) {
            val chat = callBlocking(TdApi.GetChat().apply { chatId = cid }) as? TdApi.Chat ?: continue
            if (chat.title != DRIVE_TITLE) continue
            val t = chat.type as? TdApi.ChatTypeSupergroup ?: continue
            if (!t.isChannel) continue
            val info = callBlocking(TdApi.GetSupergroupFullInfo().apply { supergroupId = t.supergroupId }) as? TdApi.SupergroupFullInfo
            if (info?.description?.startsWith(DRIVE_DESC) == true) return chat.id
        }
        return 0L
    }

    fun setFilter(f: Filter) {
        currentFilter.value = f
    }

    fun reload() {
        if (chatId == 0L) return
        if (!prefs.getBoolean("folder_tag_migrated", false)) { migrateLegacyFolders(); return }
        generation++
        oldestMessageId = 0L
        loadPage(0L, generation, reset = true)
    }

    fun loadMore() {
        if (chatId == 0L || loading.value || !hasMore.value) return
        loadPage(oldestMessageId, generation, reset = false)
    }

    private var migrating = false

    /**
     * একবারই চলে: পুরনো "📁 নাম" ক্যাপশনগুলো নতুন চিহ্নে এডিট করে, তারপর আর "📁" চেনা হয় না।
     * শেষ হলে ফ্ল্যাগ বসিয়ে তালিকা আবার লোড করে।
     */
    private fun migrateLegacyFolders() {
        if (migrating) return
        migrating = true
        loading.value = true
        var pending = 0
        var failed = false
        var scanDone = false
        fun finish() {
            if (!scanDone || pending > 0) return
            migrating = false
            // যেগুলো এডিট করা যায়নি (যেমন অন্যের ফরওয়ার্ড করা মেসেজ) সেগুলো আর ফোল্ডার হিসেবে গণ্য হবে না
            prefs.edit().putBoolean("folder_tag_migrated", true).apply()
            if (failed) message.value = tr("Some old captions could not be updated (not folders now)", "কিছু পুরনো ক্যাপশন আপডেট হয়নি (এগুলো এখন ফোল্ডারে নেই)")
            generation++
            oldestMessageId = 0L
            loadPage(0L, generation, reset = true)
        }
        fun page(from: Long) {
            val req = TdApi.SearchChatMessages().apply {
                chatId = this@TdManager.chatId
                query = ""
                fromMessageId = from
                offset = 0
                limit = 100
                filter = TdApi.SearchMessagesFilterEmpty()
            }
            send(req, onError = { failed = true; scanDone = true; finish() }) { obj ->
                val msgs: Array<TdApi.Message> = when (obj) {
                    is TdApi.FoundChatMessages -> obj.messages
                    is TdApi.Messages -> obj.messages
                    else -> emptyArray()
                }
                msgs.forEach { m ->
                    val cap = when (val c = m.content) {
                        is TdApi.MessageDocument -> c.caption
                        is TdApi.MessageVideo -> c.caption
                        is TdApi.MessagePhoto -> c.caption
                        is TdApi.MessageAudio -> c.caption
                        is TdApi.MessageAnimation -> c.caption
                        is TdApi.MessageVoiceNote -> c.caption
                        else -> null
                    } ?: return@forEach
                    val newCap = migrateLegacyCaption(cap.text) ?: return@forEach
                    pending++
                    val edit = TdApi.EditMessageCaption().apply {
                        chatId = this@TdManager.chatId
                        messageId = m.id
                        caption = TdApi.FormattedText().apply { text = newCap; entities = emptyArray<TdApi.TextEntity>() }
                    }
                    send(edit, onError = { failed = true; pending--; finish() }) { pending--; finish() }
                }
                if (msgs.isEmpty()) { scanDone = true; finish() } else page(msgs.last().id)
            }
        }
        page(0L)
    }

    private fun loadPage(from: Long, gen: Int, reset: Boolean) {
        loading.value = true
        val req = TdApi.SearchChatMessages().apply {
            chatId = this@TdManager.chatId
            query = ""
            fromMessageId = from
            offset = 0
            limit = if (loadAll) 100 else PAGE_SIZE
            filter = TdApi.SearchMessagesFilterEmpty()   // ধরনের ফিল্টার UI-তে (kind দিয়ে) হয়
        }
        send(req) { obj ->
            if (gen != generation) return@send
            val msgs: Array<TdApi.Message> = when (obj) {
                is TdApi.FoundChatMessages -> obj.messages
                is TdApi.Messages -> obj.messages
                else -> emptyArray()
            }
            if (msgs.isNotEmpty()) oldestMessageId = msgs.last().id
            hasMore.value = msgs.isNotEmpty()
            val parsed = msgs.mapNotNull { toCloudFile(it) }
            val ready = parsed.filter { it.thumbFileId != 0 && it.thumbPath.isNotEmpty() }
            if (ready.isNotEmpty()) {
                thumbs.update { m -> m + ready.associate { it.thumbFileId to it.thumbPath } }
            }
            files.update { old -> if (reset) parsed else old + parsed }
            loading.value = false
            // সাজানো/খোঁজার জন্য সব ফাইল দরকার, তাই বাকি পেজ নিজে থেকেই লোড হয়
            if (loadAll && hasMore.value) loadPage(oldestMessageId, gen, false)
        }
    }

    /**
     * Saved Messages-এর সব ফাইল (সব পেজ) ব্যাকগ্রাউন্ড থ্রেডে এনে দেয়; ফোল্ডার-মিররের জন্য।
     * কোনো পেজে ব্যর্থ হলে null (আংশিক তালিকা কখনো দেয় না, নইলে ভুল করে ফাইল মোছা হতো)।
     */
    internal fun fetchAllFiles(): List<CloudFile>? {
        val ch = chatId
        if (ch == 0L) return null
        val out = ArrayList<CloudFile>()
        var from = 0L
        while (true) {
            val r = callBlocking(TdApi.SearchChatMessages().apply {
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
                else -> return null
            }
            if (msgs.isEmpty()) break
            msgs.forEach { m -> toCloudFile(m)?.let { out.add(it) } }
            from = msgs.last().id
        }
        return out
    }

    // ------------------------------------------------------ search & sort

    fun setSort(mode: SortMode) {
        sortMode.value = mode
        prefs.edit().putString("sort_mode", mode.name).apply()
        refreshLoadAll()
    }

    /** খোঁজার শব্দ (ফিল্টার UI-তেই হয়; এখানে শুধু সব ফাইল লোড করার সিদ্ধান্ত) */
    fun setQuery(q: String) {
        if (query.value == q) return
        query.value = q
        refreshLoadAll()
    }

    private fun refreshLoadAll() {
        loadAll = sortMode.value != SortMode.DATE_DESC || query.value.isNotEmpty() || needAll
        if (loadAll) loadMore()
    }

    fun applySort(list: List<CloudFile>, mode: SortMode): List<CloudFile> = when (mode) {
        SortMode.DATE_DESC -> list.sortedWith(compareByDescending<CloudFile> { it.date }.thenByDescending { it.messageId })
        SortMode.DATE_ASC -> list.sortedWith(compareBy<CloudFile> { it.date }.thenBy { it.messageId })
        SortMode.NAME_ASC -> list.sortedBy { it.name.lowercase() }
        SortMode.NAME_DESC -> list.sortedByDescending { it.name.lowercase() }
        SortMode.SIZE_DESC -> list.sortedByDescending { it.size }
        SortMode.SIZE_ASC -> list.sortedBy { it.size }
    }

    private fun sizeOf(f: TdApi.File): Long = if (f.size > 0) f.size else f.expectedSize

    private fun build(
        m: TdApi.Message,
        file: TdApi.File,
        name: String,
        kind: Kind,
        mini: TdApi.Minithumbnail?,
        thumb: TdApi.File?,
        caption: TdApi.FormattedText?
    ): CloudFile {
        val ready = thumb != null && thumb.local.isDownloadingCompleted && thumb.local.path.isNotEmpty()
        val cap = caption?.text ?: ""
        return CloudFile(
            messageId = m.id,
            fileId = file.id,
            name = name,
            size = sizeOf(file),
            date = m.date,
            kind = kind,
            mini = mini?.data,
            thumbFileId = thumb?.id ?: 0,
            thumbPath = if (ready) thumb!!.local.path else "",
            caption = cap,
            folder = parseFolder(cap)
        )
    }

    /** "UC-<মূল মেসেজ আইডি>.ucm" নামের ফাইল হলে সাইডকার হিসেবে নথিভুক্ত করে true দেয়। */
    private fun registerSidecar(fileName: String, m: TdApi.Message, d: TdApi.Document): Boolean {
        if (!fileName.startsWith("UC-") || !fileName.endsWith(".ucm")) return false
        val mainId = fileName.removePrefix("UC-").removeSuffix(".ucm").toLongOrNull() ?: return true
        sidecars[mainId] = SidecarRef(m.id, d.document.id, sizeOf(d.document))
        return true
    }

    private fun toCloudFile(m: TdApi.Message): CloudFile? {
        return when (val c = m.content) {
            is TdApi.MessageDocument -> {
                val d = c.document
                if (registerSidecar(d.fileName, m, d)) return null   // প্রিভিউ-তথ্যের ফাইল তালিকায় দেখানো হয় না
                build(m, d.document, d.fileName.ifBlank { "file_${m.id}" }, Kind.DOC, d.minithumbnail, d.thumbnail?.file, c.caption)
            }
            is TdApi.MessagePhoto -> {
                val sizes = c.photo.sizes
                val best = sizes.maxByOrNull { it.width } ?: return null
                val small = sizes.filter { it.width >= 300 }.minByOrNull { it.width } ?: best
                build(m, best.photo, "photo_${m.date}_${m.id % 100000}.jpg", Kind.MEDIA, c.photo.minithumbnail, small.photo, c.caption)
            }
            is TdApi.MessageVideo -> {
                val v = c.video
                build(m, v.video, v.fileName.ifBlank { "video_${m.date}_${m.id % 100000}.mp4" }, Kind.MEDIA, v.minithumbnail, v.thumbnail?.file, c.caption)
            }
            is TdApi.MessageAnimation -> {
                val a = c.animation
                build(m, a.animation, a.fileName.ifBlank { "animation_${m.id % 100000}.mp4" }, Kind.MEDIA, a.minithumbnail, a.thumbnail?.file, c.caption)
            }
            is TdApi.MessageAudio -> {
                val a = c.audio
                build(m, a.audio, a.fileName.ifBlank { "audio_${m.id % 100000}.mp3" }, Kind.AUDIO, a.albumCoverMinithumbnail, a.albumCoverThumbnail?.file, c.caption)
            }
            is TdApi.MessageVoiceNote -> {
                build(m, c.voiceNote.voice, "voice_${m.date}_${m.id % 100000}.ogg", Kind.AUDIO, null, null, c.caption)
            }
            else -> null
        }
    }

    // -------------------------------------------------------------- thumbnails

    /** পর্দায় দেখা যাওয়া আইটেমের থাম্বনেইল নামায়। বারবার ডাকলেও একবারই নামে। */
    fun requestThumb(fileId: Int) {
        if (fileId == 0 || thumbs.value.containsKey(fileId)) return
        if (!thumbRequested.add(fileId)) return
        val req = TdApi.DownloadFile().apply {
            this.fileId = fileId
            priority = 24          // সম্পূর্ণ ফাইল ডাউনলোড (১৬)-এর আগে
            offset = 0
            limit = 0
            synchronous = false
        }
        send(req, onError = { thumbRequested.remove(fileId) }) { obj ->
            if (obj is TdApi.File) onThumbFile(obj)
        }
    }

    private fun onThumbFile(f: TdApi.File) {
        if (f.local.isDownloadingCompleted && f.local.path.isNotEmpty()) {
            thumbs.update { it + (f.id to f.local.path) }
        }
    }

    fun setMaxDownloads(n: Int) {
        maxDownloads.value = n.coerceIn(1, 8)
        prefs.edit().putInt("max_downloads", maxDownloads.value).apply()
        pumpDownloads()
    }

    /** আপলোড বিরতি: নতুন আপলোড শুরু হয় না (চলমানগুলো শেষ হয়), চালু করলে সারি আবার চলে */
    val uploadsPaused = MutableStateFlow(false)
    val wifiOnly = MutableStateFlow(false)
    private var netCb: android.net.ConnectivityManager.NetworkCallback? = null

    private var stallSince = 0L

    /** সারিতে ফাইল আছে অথচ ১০ সেকেন্ড কিছুই নড়ছে না: হারানো স্লট মিলিয়ে সারি জোর করে চালু (আপলোড যেন কখনো বিরতিতে না থাকে) */
    private fun uploadWatchdog() {
        if (pendingSends.isEmpty() || uploadsPaused.value || !networkAllowed()) { stallSince = 0L; return }
        val moving = transfers.value.values.any { it.upload && !it.preparing && it.speed > 0L && it.state == TState.ACTIVE }
        if (moving) { stallSince = 0L; return }
        val now = android.os.SystemClock.elapsedRealtime()
        if (stallSince == 0L) { stallSince = now; return }
        if (now - stallSince < 10_000L) return
        stallSince = 0L
        val real = uploadTempDirs.size + metaSlotHeld.size
        if (activeSends.get() > real) activeSends.set(real)
        pumpUploads()
    }

    fun setUploadsPaused(p: Boolean) {
        uploadsPaused.value = p
        if (!p) pumpUploads()
    }

    fun setWifiOnly(on: Boolean) {
        wifiOnly.value = on
        prefs.edit().putBoolean("wifi_only", on).apply()
        if (on) try { registerNetCb() } catch (_: Throwable) {}
        pumpUploads(); pumpDownloads()
    }

    private fun registerNetCb() {
        if (netCb != null) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) { pumpUploads(); pumpDownloads() }
            override fun onAvailable(network: android.net.Network) { pumpUploads(); pumpDownloads() }
        }
        cm.registerDefaultNetworkCallback(cb)
        netCb = cb
    }

    /** "শুধু Wi-Fi" চালু থাকলে মোবাইল ডেটায় নতুন ট্রান্সফার শুরু হয় না */
    private fun networkAllowed(): Boolean {
        if (!wifiOnly.value) return true
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        } catch (_: Throwable) { true }
    }

    fun setMaxUploads(n: Int) {
        maxUploads.value = n.coerceIn(1, 6)
        prefs.edit().putInt("max_uploads", maxUploads.value).apply()
        pumpUploads()   // বাড়ালে সাথে সাথে সারির বাড়তি ফাইল শুরু হয়
        trimActiveUploads()
    }

    fun setViewColumns(n: Int) {
        viewColumns.value = n
        prefs.edit().putInt("view_columns", n).apply()
    }

    // ----------------------------------------------------------------- upload

    fun upload(resolver: ContentResolver, uri: Uri, folder: String = "") {
        if (folder == EncVault.TARGET) {
            EncVault.upload(resolver, uri)   // এনক্রিপ্টেড ভল্ট: আলাদা পথ
            return
        }
        if (chatId == 0L) {
            message.value = tr("Not ready yet, try again shortly", "এখনো প্রস্তুত নয়, একটু পরে চেষ্টা করুন")
            return
        }
        intakeExecutor.execute {
        try { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val (rawName, size0) = queryNameAndSize(resolver, uri)
        val size = if (size0 > 0) size0 else try { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L } catch (_: Exception) { -1L }
        val name = sanitize(rawName)
        if (size > 0) {
            try { ensureKnown() } catch (_: Exception) {}
            val key = dupKey(folder, name, size)
            origByName["$folder\u0000$name"] = key
            if (knownKeys.contains(key) || !inflightKeys.add(key)) {
                noteDup(name)
                return@execute
            }
        }
        val prepId = -prepCounter.incrementAndGet()
        // কপি শুরুর আগেই তালিকায় দেখানো হয় (অপেক্ষায় থাকলেও), আর সার্ভিস চালু হয়
        addTransfer(Transfer(prepId, name, 0f, true, 0L, preparing = true, total = size.coerceAtLeast(0L)))
        // সারিতে ঢোকার মুহূর্তেই ডিস্কে লিখে রাখা: অ্যাপ কিল হলেও অপেক্ষায় থাকা ফাইল হারাবে না
        val pendKey = "pend:${System.nanoTime()}"
        UploadJournal.put(UploadJournal.Entry(pendKey, name, folder, uri.toString(), UploadJournal.COPY, 0L))

        copyExecutor.execute {
            var dirRef: File? = null
            try {

                if (size > 0) {
                    // জায়গা কম হলে চলমান আপলোড শেষ হয়ে ক্যাশ খালি হওয়া পর্যন্ত অপেক্ষা; কিছুই চলছে না অথচ জায়গা নেই হলেই ব্যর্থ
                    while (!cancelledPreps.contains(prepId) &&
                        StatFs(appContext.filesDir.absolutePath).availableBytes < size + 1024L * 1024 * 1024 &&
                        (pendingSends.size + activeSends.get() > 0)) {
                        Thread.sleep(1000)
                    }
                    if (cancelledPreps.remove(prepId)) return@execute
                    val free = StatFs(appContext.filesDir.absolutePath).availableBytes
                    if (free < size + 50L * 1024 * 1024) {
                        removeTransfer(prepId)
                        message.value = tr("Not enough free space on the phone: $name", "ফোনে পর্যাপ্ত খালি জায়গা নেই: $name")
                        return@execute
                    }
                }

                val dir = File(appContext.filesDir, "uploads/${System.nanoTime()}").apply { mkdirs() }
                dirRef = dir
                UploadJournal.put(UploadJournal.Entry(dir.absolutePath, name, folder, uri.toString(), UploadJournal.COPY, 0L))
                UploadJournal.remove(pendKey)
                val dst = File(dir, name)

                val digest = try { MessageDigest.getInstance("SHA-256") } catch (e: Exception) { null }
                var lastPct = -1
                val report: (Long) -> Unit = { copied ->
                    if (size > 0) {
                        val pct = (copied * 100 / size).toInt()
                        if (pct != lastPct) {
                            lastPct = pct
                            setPrepProgress(prepId, copied.toFloat() / size)
                        }
                    }
                }
                val prepOn = MediaPrepSettings.enabled.value

                // MP4/MOV হলে কপির সময়ই সূচি (moov) শুরুতে এনে "faststart" বানানো হয়
                var fast = false
                if (prepOn && MediaPrep.isMp4Family(name)) {
                    val r = Mp4FastStart.tryCopy(resolver, uri, dst, digest, { cancelledPreps.contains(prepId) }, report)
                    if (r == Mp4FastStart.Result.DONE) fast = true
                }
                if (!fast && !cancelledPreps.contains(prepId)) {
                    digest?.reset()
                    var copied = 0L
                    resolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(dst).use { out ->
                            val buf = ByteArray(1 shl 20)
                            while (true) {
                                if (cancelledPreps.contains(prepId)) break
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                digest?.update(buf, 0, n)
                                copied += n
                                report(copied)
                            }
                        }
                    } ?: throw IllegalStateException(tr("Could not open file", "ফাইল খোলা যায়নি"))
                }

                if (cancelledPreps.remove(prepId)) {
                    dir.deleteRecursively()
                    UploadJournal.remove(dir.absolutePath)
                    return@execute
                }

                val hash = digest?.digest()?.joinToString("") { "%02x".format(it) }
                var thumb: File? = null
                var tw = 0
                var th = 0
                if (prepOn) {
                    // শুধু দ্রুত থাম্বনেইল (১ সেকেন্ডের কম); ভারী কাজ আপলোডের সাথে ব্যাকগ্রাউন্ডে চলে
                    val q = MediaPrep.quick(dst, name, File(dir, "meta"))
                    if (q != null) {
                        thumb = q.thumb
                        tw = q.w
                        th = q.h
                    }
                }
                enqueueSend(PendingSend(dir, dst, name, prepId, folder, PrepInfo(thumb, tw, th, hash, fast)))
            } catch (e: Exception) {
                removeTransfer(prepId)
                dirRef?.let { UploadJournal.remove(it.absolutePath) }
                dirRef?.deleteRecursively()
                message.value = tr("Could not start upload: ${e.message}", "আপলোড শুরু করা যায়নি: ${e.message}")
            } finally {
                UploadJournal.remove(pendKey)
            }
        }
        }
    }

    /** সীমা কমালে বাড়তি চলমান আপলোড (সবচেয়ে নতুনগুলো) থামিয়ে সারির সামনে ফেরত পাঠায়; ফাইল কপি করা থাকে, শেষ হওয়া ফাইলে হাত পড়ে না */
    private fun trimActiveUploads() {
        val limit = maxUploads.value
        val excess = activeSends.get() - limit
        if (excess <= 0) return
        val victims = transfers.value.values
            .filter { it.upload && !it.preparing && it.messageId != 0L && uploadTempDirs.containsKey(it.messageId) }
            .toList().takeLast(excess)
        for (t in victims) {
            val dir = uploadTempDirs[t.messageId] ?: continue
            val folder = uploadFolders[t.messageId] ?: ""
            MetaPipeline.cancel(t.messageId)
            send(TdApi.DeleteMessages().apply {
                chatId = this@TdManager.chatId
                messageIds = longArrayOf(t.messageId)
                revoke = true
            })
            finishUpload(t.messageId, deleteFiles = false)
            retryUpload(FailedUpload(0L, t.name, dir.absolutePath, folder))
        }
    }

    /** অ্যাপ বন্ধ/ক্র্যাশের পর আগের আপলোডগুলো যেখানে থেমেছিল সেখান থেকে চালু করে */
    private fun restoreUploads() {
        if (uploadsRestored) return
        uploadsRestored = true
        val list = UploadJournal.all()
        if (list.isEmpty()) return
        Thread {
            var lost = 0
            for (e in list) {
                try {
                    val dir = File(e.dir)
                    when (e.state) {
                        UploadJournal.COPY -> {
                            // কপি অর্ধেক থেমেছিল: আংশিক ফাইল মুছে উৎস থেকে আবার কপি
                            dir.deleteRecursively()
                            UploadJournal.remove(e.dir)
                            val uri = if (e.uri.isNotEmpty()) Uri.parse(e.uri) else null
                            val ok = uri != null && try {
                                appContext.contentResolver.openInputStream(uri)?.use { true } ?: false
                            } catch (_: Exception) { false }
                            if (ok) upload(appContext.contentResolver, uri!!, e.folder) else lost++
                        }
                        UploadJournal.SENT -> if (!adoptSent(e)) lost++
                        UploadJournal.META -> {
                            val built = dir.walkTopDown().firstOrNull { it.isFile && it.name.endsWith(".ucm") }
                            val main = File(dir, e.name)
                            when {
                                built != null -> UploadJournal.remove(e.dir)   // আগেই TDLib-এ গেছে
                                e.msgId != 0L && main.isFile -> MetaPipeline.resume(e.msgId, MetaJob(dir, main, e.name, null))
                                else -> { UploadJournal.remove(e.dir); dir.deleteRecursively() }
                            }
                        }
                        else -> {   // QUEUED / FAILED
                            if (dir.exists()) retryUpload(FailedUpload(0L, e.name, e.dir, e.folder))
                            else { UploadJournal.remove(e.dir); lost++ }
                        }
                    }
                } catch (_: Exception) {
                    lost++
                }
            }
            if (lost > 0) message.value = tr("$lost interrupted upload(s) could not be resumed, select again",
                "$lost টি থেমে থাকা আপলোড চালু করা যায়নি, আবার নির্বাচন করুন")
        }.start()
    }

    /** TDLib-এ পাঠানো শুরু হয়েছিল এমন আপলোড: TDLib নিজেই বাকি অংশ পাঠায়, আমরা শুধু ট্র্যাকিং ফিরিয়ে আনি */
    private fun adoptSent(e: UploadJournal.Entry): Boolean {
        val m = callBlocking(TdApi.GetMessage().apply { chatId = this@TdManager.chatId; messageId = e.msgId }) as? TdApi.Message
        val c = m?.content
        val st = m?.sendingState
        val fid = when (c) {
            is TdApi.MessageDocument -> c.document.document.id
            is TdApi.MessageVideo -> c.video.video.id
            is TdApi.MessagePhoto -> c.photo.sizes.lastOrNull()?.photo?.id
            else -> null
        }
        if (m == null || fid == null || st == null) {
            // মেসেজ আর অপেক্ষায় নেই (সম্ভবত পাঠানো হয়ে গেছে): পরিষ্কার করে দেওয়া
            UploadJournal.remove(e.dir)
            File(e.dir).deleteRecursively()
            return true
        }
        if (st is TdApi.MessageSendingStateFailed) {
            send(TdApi.DeleteMessages().apply { chatId = this@TdManager.chatId; messageIds = longArrayOf(m.id); revoke = true })
            retryUpload(FailedUpload(0L, e.name, e.dir, e.folder))
            return true
        }
        uploadFileIds[m.id] = fid
        uploadTempDirs[m.id] = File(e.dir)
        uploadFolders[m.id] = e.folder
        activeSends.incrementAndGet()
        addTransfer(Transfer(fid, e.name, 0f, true, m.id))
        return true
    }

    internal fun setPrepProgress(id: Int, p: Float) {
        transfers.update { m ->
            val t = m[id]
            if (t != null) m + (id to t.copy(progress = p)) else m
        }
    }

    private fun enqueueSend(p: PendingSend) {
        p.prepId?.let { id ->
            transfers.update { m ->
                val t = m[id]
                if (t != null) m + (id to t.copy(state = TState.QUEUED, progress = 1f)) else m
            }
        }
        UploadJournal.setState(p.dir.absolutePath, UploadJournal.QUEUED)
        pendingSends.add(p)
        pumpUploads()
    }

    /** সীমার মধ্যে থেকে সারির আপলোডগুলো শুরু করে */
    @Synchronized
    private fun pumpUploads() {
        if (uploadsPaused.value || !networkAllowed()) return
        val limit = maxUploads.value.coerceAtLeast(1)
        while (activeSends.get() < limit) {
            val p = pendingSends.poll() ?: break
            val pid = p.prepId
            if (pid != null && cancelledPreps.remove(pid)) {
                p.dir.deleteRecursively()
                UploadJournal.remove(p.dir.absolutePath)
                continue
            }
            if (pid != null) setTransferState(pid, TState.ACTIVE)
            activeSends.incrementAndGet()
            sendFile(p.dir, p.dst, p.name, pid, p.folder, p.prep)
        }
    }

    private fun releaseSendSlot() {
        activeSends.updateAndGet { if (it > 0) it - 1 else 0 }
        pumpUploads()
    }

    private fun sendFile(dir: File, dst: File, name: String, prepId: Int? = null, folder: String = "", prep: PrepInfo? = null) {
        // নতুন TDLib-এ: InputMessageDocument -> InputDocument -> InputFile
        val inner = TdApi.InputDocument().apply {
            document = TdApi.InputFileLocal().apply { path = dst.absolutePath }
            disableContentTypeDetection = true
        }
        val cap = if (folder.isNotEmpty()) TdApi.FormattedText().apply {
            text = "$FOLDER_TAG $folder"
            entities = emptyArray<TdApi.TextEntity>()
        } else null
        val ext = name.substringAfterLast('.', "").lowercase()
        var content: TdApi.InputMessageContent? = null
        var mediaInner: Any? = null
        try {
            if (MediaPrepSettings.videoAsMedia.value && ext in setOf("mp4", "mov", "m4v", "3gp")) {
                // মূল ফাইল অপরিবর্তিত থাকে (কোনো কম্প্রেশন নেই); শুধু টেলিগ্রামে ভিডিও হিসেবে দেখায় ও স্ট্রিম হয়
                var dur = 0; var vw = 0; var vh = 0
                try {
                    val r = android.media.MediaMetadataRetriever()
                    try {
                        r.setDataSource(dst.absolutePath)
                        dur = ((r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000).toInt()
                        vw = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        vh = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        val rot = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                        if (rot == 90 || rot == 270) { val t = vw; vw = vh; vh = t }
                    } finally { r.release() }
                } catch (_: Throwable) {}
                val iv = TdApi.InputVideo()
                iv.video = TdApi.InputFileLocal().apply { path = dst.absolutePath }
                val vc = TdApi.InputMessageVideo()
                vc.caption = cap
                vc.video = iv
                // TDLib সংস্করণ ভেদে ফিল্ড কোথায় আছে তা আলাদা, তাই রিফ্লেকশন
                TdCompat.setAny(arrayOf(iv, vc), "supportsStreaming", true)
                TdCompat.setAny(arrayOf(iv, vc), "duration", dur)
                TdCompat.setAny(arrayOf(iv, vc), "width", vw)
                TdCompat.setAny(arrayOf(iv, vc), "height", vh)
                content = vc
                mediaInner = iv
            }
        } catch (_: Throwable) { content = null }
        val isMedia = content != null
        if (content == null) {
            content = TdApi.InputMessageDocument().apply {
                document = inner
                if (cap != null) caption = cap
            }
        }
        // নেটিভ থাম্বনেইল: তালিকা/গ্রিডে সাথে সাথে ছবি দেখায়
        if (prep != null) {
            val th = prep.thumb
            if (th != null && th.exists()) {
                TdCompat.setThumbnail(content, mediaInner ?: inner, th.absolutePath, prep.thumbW, prep.thumbH)
            }
        }
        val req = TdApi.SendMessage().apply {
            chatId = this@TdManager.chatId
            inputMessageContent = content
        }
        send(req, onError = {
            prepId?.let { id -> removeTransfer(id) }
            dir.deleteRecursively()
            UploadJournal.remove(dir.absolutePath)
            releaseSendSlot()
        }) { obj ->
            var registered = false
            if (obj is TdApi.Message) {
                val c = obj.content
                val fid0 = when (c) {
                    is TdApi.MessageDocument -> c.document.document.id
                    is TdApi.MessageVideo -> c.video.video.id
                    is TdApi.MessagePhoto -> c.photo.sizes.lastOrNull()?.photo?.id
                    else -> null
                }
                if (fid0 != null) {
                    registered = true
                    val fid = fid0
                    uploadFileIds[obj.id] = fid
                    uploadTempDirs[obj.id] = dir
                    uploadFolders[obj.id] = folder
                    UploadJournal.setState(dir.absolutePath, UploadJournal.SENT, obj.id)
                    addTransfer(Transfer(fid, name, 0f, true, obj.id))
                    // আপলোডের সাথে সাথেই প্রিভিউ/মেটাডাটার ভারী কাজ ব্যাকগ্রাউন্ডে শুরু
                    if (MediaPrepSettings.enabled.value && MediaPrep.kindOf(name) != PrepKind.OTHER) {
                        MetaPipeline.start(obj.id, MetaJob(dir, dst, name, prep))
                    }
                }
            }
            // প্রকৃত আপলোড নিবন্ধনের পরই "প্রস্তুত হচ্ছে" সারিটি সরানো হয়
            prepId?.let { id -> removeTransfer(id) }
            if (!registered) releaseSendSlot()
        }
    }

    private fun cleanOldUploadCache() {
        Thread {
            try {
                val limit = System.currentTimeMillis() - 3L * 24 * 3600 * 1000
                val keep = UploadJournal.all().map { it.dir }.toSet()
                File(appContext.cacheDir, "uploads").listFiles()?.forEach {
                    if (it.absolutePath !in keep && it.lastModified() < limit) it.deleteRecursively()
                }
                File(appContext.filesDir, "uploads").listFiles()?.forEach {
                    if (it.absolutePath !in keep && it.lastModified() < limit) it.deleteRecursively()
                }
            } catch (e: Exception) {
                // গুরুত্বপূর্ণ নয়
            }
        }.start()
    }

    private fun finishUpload(tempMessageId: Long, deleteFiles: Boolean = true, success: Boolean = false) {
        val fid = uploadFileIds.remove(tempMessageId)
        if (fid != null) {
            removeTransfer(fid)
            speedTrack.remove(fid)
        }
        uploadFolders.remove(tempMessageId)
        val dir = uploadTempDirs.remove(tempMessageId)
        if (dir != null) {
            if (success || deleteFiles) {
                if (!(success && MetaPipeline.has(tempMessageId) && MetaPipeline.holdsSlot(tempMessageId))) UploadJournal.remove(dir.absolutePath)
                autoRetries.remove(dir.absolutePath)
            } else {
                UploadJournal.setState(dir.absolutePath, UploadJournal.FAILED)   // পরের বার অ্যাপ খুললে নিজে থেকে আবার চেষ্টা
            }
        }
        // সফল হলে প্রিভিউ-কাজ শেষ না হওয়া পর্যন্ত ফোল্ডার রাখা হয় (কাজই পরে মুছবে)
        val keepForMeta = success && MetaPipeline.has(tempMessageId)
        if (!success) MetaPipeline.cancel(tempMessageId)
        if (deleteFiles && !keepForMeta) dir?.deleteRecursively()
        // স্লট সাথে সাথেই ছাড়া হয়: প্রিভিউ-সাইডকার টেলিগ্রামের চ্যাট-ক্রম মেনে আগের বড় ফাইলগুলোর পেছনে অপেক্ষা করে,
        // সেই অপেক্ষায় স্লট ধরে রাখলে নতুন আপলোড থেমে যেত (সাইডকার mainId দিয়ে মেলে, পাশাপাশি থাকা জরুরি নয়)
        if (fid != null) releaseSendSlot()
    }

    private val metaSlotHeld: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    internal fun releaseMetaSlot(key: Long) {
        if (key != 0L && metaSlotHeld.remove(key)) releaseSendSlot()
    }

    /** ব্যর্থ আপলোড আবার পাঠানো */
    fun retryUpload(f: FailedUpload) {
        failedUploads.update { list -> list.filterNot { it.id == f.id } }
        Thread {
            val dir = File(f.dirPath)
            val file = File(dir, f.name).takeIf { it.isFile }
                ?: dir.listFiles()?.firstOrNull { it.isFile && !it.name.endsWith(".ucm") }
            if (file == null || !file.exists()) {
                // কপি হারিয়ে গেছে: মূল উৎস থেকে আবার কপি করে আপলোড (নিজে থেকেই)
                val e = UploadJournal.all().firstOrNull { it.dir == f.dirPath }
                UploadJournal.remove(f.dirPath)
                dir.deleteRecursively()
                val uri = e?.uri?.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }
                val ok = uri != null && try {
                    appContext.contentResolver.openInputStream(uri)?.use { true } ?: false
                } catch (_: Exception) { false }
                if (ok) upload(appContext.contentResolver, uri!!, f.folder)
                else message.value = tr("The file is no longer available, select it again", "ফাইলটি আর পাওয়া যাচ্ছে না, আবার নির্বাচন করুন")
            } else {
                var info: PrepInfo? = null
                if (MediaPrepSettings.enabled.value) {
                    val q = MediaPrep.quick(file, f.name, File(dir, "meta"))
                    info = PrepInfo(q?.thumb, q?.w ?: 0, q?.h ?: 0, null, false)
                }
                UploadJournal.setState(f.dirPath, UploadJournal.QUEUED)
                enqueueSend(PendingSend(dir, file, f.name, null, f.folder, info))
            }
        }.start()
    }

    fun discardFailed(f: FailedUpload) {
        failedUploads.update { list -> list.filterNot { it.id == f.id } }
        UploadJournal.remove(f.dirPath)
        autoRetries.remove(f.dirPath)
        File(f.dirPath).deleteRecursively()
    }

    // ---------------------------------------------------------- transfers

    internal fun addTransfer(t: Transfer) {
        val wasEmpty = transfers.value.isEmpty()
        transfers.update { it + (t.fileId to t) }
        if (wasEmpty) startTransferService()
    }

    internal fun removeTransfer(id: Int) {
        transfers.update { it - id }
        if (transfers.value.isEmpty()) {
            completedCount.value = 0
            inflightKeys.clear()
            val up = batchUp.getAndSet(0)
            val dup = dupCount.getAndSet(0)
            dupVid.set(0); dupImg.set(0)
            val failed = failedUploads.value.size
            if (up > 0 && (up + dup + failed) > 1) {
                val bn = StringBuilder(tr("Upload finished: $up done", "আপলোড শেষ: $up সফল"))
                if (dup > 0) bn.append(tr(", $dup duplicate skipped", ", $dup ডুপ্লিকেট বাদ"))
                if (failed > 0) bn.append(tr(", $failed failed", ", $failed ব্যর্থ"))
                message.value = bn.toString()
            }
        }
    }

    /** ব্যর্থ সব আপলোড ও ডাউনলোড একসাথে আবার চালু */
    fun retryAllFailed() {
        failedUploads.value.forEach { autoRetries.remove(it.dirPath); retryUpload(it) }
        failedDownloads.value.forEach { retryDownload(it) }
    }

    /** ব্যর্থ সব একসাথে বাদ */
    fun discardAllFailed() {
        failedUploads.value.forEach { discardFailed(it) }
        failedDownloads.value.forEach { discardDownload(it) }
    }

    internal fun markDone(name: String, upload: Boolean) {
        completedCount.update { it + 1 }
        if (upload) batchUp.incrementAndGet()
        recentDone.update { (listOf(DoneItem(name, upload, System.currentTimeMillis())) + it).take(30) }
    }

    /** কপি (২০%) + আপলোড (৮০%) মিলিয়ে একটি আপলোডের অগ্রগতি; ডাউনলোডের জন্য সরাসরি। */
    fun effectiveProgress(t: Transfer): Float = when {
        t.preparing -> t.progress * 0.2f
        t.upload -> 0.2f + t.progress * 0.8f
        else -> t.progress
    }

    fun clearDone() {
        recentDone.value = emptyList()
    }

    private fun startTransferService() {
        try {
            ContextCompat.startForegroundService(appContext, Intent(appContext, TransferService::class.java))
        } catch (e: Exception) {
            // ব্যাকগ্রাউন্ড থেকে শুরু করতে না দিলে অ্যাপ খোলা থাকা অবস্থায় আপলোড চলবে
        }
    }

    fun cancelTransfer(t: Transfer) {
        if (t.upload && !t.preparing && EncVault.cancelUpload(t)) return
        if (t.preparing) {
            // কপি শেষ হয়ে সারিতে থাকলে সরাসরি সরানো হয়; কপি চললে কপি থ্রেড নিজেই থামে
            val queued = pendingSends.filter { it.prepId == t.fileId }
            if (queued.isEmpty()) {
                cancelledPreps.add(t.fileId)
            } else {
                queued.forEach {
                    pendingSends.remove(it)
                    UploadJournal.remove(it.dir.absolutePath)
                    it.dir.deleteRecursively()
                }
            }
            removeTransfer(t.fileId)
            return
        }
        if (t.upload) {
            send(TdApi.DeleteMessages().apply {
                chatId = this@TdManager.chatId
                messageIds = longArrayOf(t.messageId)
                revoke = true
            })
            finishUpload(t.messageId)
        } else {
            val job = downloads.remove(t.fileId)
            speedTrack.remove(t.fileId)
            removeTransfer(t.fileId)
            if (job != null && job.state == TState.ACTIVE) {
                send(TdApi.CancelDownloadFile().apply {
                    fileId = t.fileId
                    onlyIfPending = false
                })
            }
            pumpDownloads()
        }
    }

    fun cancelAll() {
        transfers.value.values.toList().forEach { cancelTransfer(it) }
    }

    /** ফাইলের আসল সময় (তোলা/বদলানো) — পাওয়া না গেলে 0 */
    internal fun sourceTimeMs(resolver: ContentResolver, uri: Uri): Long {
        try {
            resolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    for (col in arrayOf("datetaken", "last_modified")) {
                        val i = c.getColumnIndex(col)
                        if (i >= 0 && !c.isNull(i)) {
                            val v = c.getLong(i)
                            if (v > 0) return v
                        }
                    }
                    val i = c.getColumnIndex("date_modified")
                    if (i >= 0 && !c.isNull(i)) {
                        val v = c.getLong(i)
                        if (v > 0) return v * 1000L
                    }
                }
            }
        } catch (_: Exception) {
        }
        return 0L
    }

    internal fun queryNameAndSize(resolver: ContentResolver, uri: Uri): Pair<String, Long> {
        var name: String? = null
        var size = -1L
        resolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null
        )?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        return (name ?: "file_${System.currentTimeMillis()}") to size
    }

    // --------------------------------------------------------------- download

    /** [mirrorFolder] দিলে এটি ফোল্ডার-মিররের নামানো (ফোনের মিরর-ফোল্ডারে যায়, Downloads-এ নয়)। কিউতে ঢুকলে true। */
    fun download(f: CloudFile, action: DownloadAction = DownloadAction.SAVE, mirrorFolder: String? = null): Boolean {
        if (downloads.containsKey(f.fileId)) return false
        downloads[f.fileId] = DownloadJob(f, f.name, action, dlSeq.incrementAndGet(), mirrorFolder)
        if (action != DownloadAction.VIEW) addTransfer(Transfer(f.fileId, f.name, 0f, false, state = TState.QUEUED, total = f.size))
        pumpDownloads()
        return true
    }

    /** সীমার মধ্যে থেকে সারির ডাউনলোডগুলো পুরনো-আগে ক্রমে শুরু করে */
    @Synchronized
    private fun pumpDownloads() {
        if (!networkAllowed()) return
        val limit = maxDownloads.value.coerceAtLeast(1)
        var active = downloads.values.count { it.state == TState.ACTIVE }
        val queued = downloads.values.filter { it.state == TState.QUEUED }.sortedBy { it.seq }
        for (job in queued) {
            if (active >= limit) break
            startDownloadNow(job)
            active++
        }
    }

    private fun startDownloadNow(job: DownloadJob) {
        job.state = TState.ACTIVE
        setTransferState(job.file.fileId, TState.ACTIVE)
        val req = TdApi.DownloadFile().apply {
            fileId = job.file.fileId
            priority = 16
            offset = 0
            limit = 0
            synchronous = false
        }
        send(req, onError = { onDownloadError(job) }) { obj ->
            if (obj is TdApi.File) handleFile(obj)
        }
    }

    private fun onDownloadError(job: DownloadJob) {
        if (job.state != TState.ACTIVE) return   // এর মধ্যে বিরতি/বাতিল হয়ে থাকলে কিছু করার নেই
        val f = job.file
        if (job.retries < 2) {
            // নেটওয়ার্কের ক্ষণিক সমস্যায় নিজে থেকেই আবার চেষ্টা (৩ সেকেন্ড, তারপর ৬ সেকেন্ড পরে)
            job.retries++
            job.state = TState.QUEUED
            setTransferState(f.fileId, TState.QUEUED)
            Thread {
                try {
                    Thread.sleep(3000L * job.retries)
                } catch (e: InterruptedException) {
                    // গুরুত্বপূর্ণ নয়
                }
                pumpDownloads()
            }.start()
            return
        }
        if (downloads.remove(f.fileId) != null) {
            speedTrack.remove(f.fileId)
            removeTransfer(f.fileId)
            if (job.action == DownloadAction.VIEW) {
                viewPaths.update { it + (f.messageId to "") }
                pumpDownloads()
                return
            }
            val mk = job.mirrorKey
            if (mk != null) FolderMirror.onFailed(mk, f)   // মিরর নিজেই পরের সিঙ্কে আবার চেষ্টা করে
            else failedDownloads.update { it + FailedDownload(f, job.action) }
        }
        pumpDownloads()
    }

    /** ডাউনলোডে বিরতি: এ পর্যন্ত নামা অংশ থেকে যায়, চালু করলে সেখান থেকেই আবার শুরু */
    fun pauseDownload(fileId: Int) {
        val job = downloads[fileId] ?: return
        if (job.state == TState.PAUSED) return
        val wasActive = job.state == TState.ACTIVE
        job.state = TState.PAUSED
        setTransferState(fileId, TState.PAUSED)
        speedTrack.remove(fileId)
        if (wasActive) {
            send(TdApi.CancelDownloadFile().apply {
                this.fileId = fileId
                onlyIfPending = false
            })
        }
        pumpDownloads()
    }

    fun resumeDownload(fileId: Int) {
        val job = downloads[fileId] ?: return
        if (job.state != TState.PAUSED) return
        job.retries = 0
        job.state = TState.QUEUED
        setTransferState(fileId, TState.QUEUED)
        pumpDownloads()
    }

    fun pauseAllDownloads() {
        downloads.keys.toList().forEach { pauseDownload(it) }
    }

    fun resumeAllDownloads() {
        downloads.keys.toList().forEach { resumeDownload(it) }
    }

    internal fun prepCancelled(id: Int) = cancelledPreps.contains(id)
    internal fun clearPrepCancelled(id: Int) { cancelledPreps.remove(id) }

    private fun setTransferState(id: Int, s: TState) {
        transfers.update { m ->
            val t = m[id]
            if (t != null) m + (id to t.copy(state = s, speed = if (s == TState.ACTIVE) t.speed else 0L)) else m
        }
    }

    /** গড়-করা গতি (বাইট/সেকেন্ড); প্রায় প্রতি ০.৮ সেকেন্ডে নতুন করে হিসাব হয় */
    private fun trackSpeed(id: Int, bytes: Long): Long {
        val now = System.currentTimeMillis()
        val s = speedTrack.getOrPut(id) { longArrayOf(now, bytes, 0L) }
        val dt = now - s[0]
        if (dt >= 800L) {
            val inst = ((bytes - s[1]) * 1000L / dt).coerceAtLeast(0L)
            s[2] = if (s[2] == 0L) inst else (s[2] * 6 + inst * 4) / 10
            s[0] = now
            s[1] = bytes
        }
        return s[2]
    }

    // ------------------------------------------------ স্ট্রিমিং (ভিডিও ইনস্ট্যান্ট প্লে)

    /** TDLib-এর উত্তর না আসা পর্যন্ত অপেক্ষা করে (শুধু ব্যাকগ্রাউন্ড থ্রেড থেকে ডাকুন) */
    internal fun callBlocking(function: TdApi.Function<*>, timeoutMs: Long = 20_000L): TdApi.Object? {
        val c = client ?: return null
        val latch = java.util.concurrent.CountDownLatch(1)
        val ref = java.util.concurrent.atomic.AtomicReference<TdApi.Object?>(null)
        c.send(function, Client.ResultHandler { obj ->
            ref.set(obj)
            latch.countDown()
        })
        return if (latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) ref.get() else null
    }

    fun fileInfo(fileId: Int): TdApi.File? =
        callBlocking(TdApi.GetFile().apply { this.fileId = fileId }) as? TdApi.File

    /** ফাইলটি [offset] থেকে সর্বোচ্চ অগ্রাধিকারে নামানো শুরু করে */
    fun streamFrom(fileId: Int, offset: Long, limit: Long = 0L) {
        send(TdApi.DownloadFile().apply {
            this.fileId = fileId
            priority = 32
            this.offset = offset
            this.limit = limit
            synchronous = false
        })
    }

    /** [offset] থেকে টানা কতটুকু অংশ ডাউনলোড হয়ে গেছে */
    fun prefixSize(fileId: Int, offset: Long): Long {
        val r = callBlocking(TdApi.GetFileDownloadedPrefixSize().apply {
            this.fileId = fileId
            this.offset = offset
        }) as? TdApi.FileDownloadedPrefixSize
        return r?.size ?: 0L
    }

    /** প্লেয়ার বন্ধ হলে স্ট্রিমের ডাউনলোড থামায় (সাধারণ ডাউনলোড চললে ছোঁয় না) */
    fun stopStreaming(fileId: Int) {
        if (downloads.containsKey(fileId)) return
        send(TdApi.CancelDownloadFile().apply {
            this.fileId = fileId
            onlyIfPending = false
        })
    }

    fun retryDownload(fd: FailedDownload) {
        failedDownloads.update { l -> l.filterNot { it.file.messageId == fd.file.messageId } }
        download(fd.file, fd.action)
    }

    fun discardDownload(fd: FailedDownload) {
        failedDownloads.update { l -> l.filterNot { it.file.messageId == fd.file.messageId } }
    }

    private fun handleFile(f: TdApi.File) {
        if (thumbRequested.contains(f.id)) onThumbFile(f)
        val total = sizeOf(f)

        // আপলোড অগ্রগতি
        val t = transfers.value[f.id]
        if (t != null && t.upload) {
            val now = android.os.SystemClock.elapsedRealtime()
            val done = total > 0 && f.remote.uploadedSize.toLong() >= total
            if (!done && now - (progTs[f.id] ?: 0L) < 500L) return   // UI/নোটিফিকেশন ওভারলোড এড়াতে সর্বোচ্চ ২ বার/সেকেন্ড
            progTs[f.id] = now
            val p = if (total > 0) (f.remote.uploadedSize.toFloat() / total).coerceIn(0f, 1f) else 0f
            val sp = trackSpeed(f.id, f.remote.uploadedSize.toLong())
            transfers.update { m ->
                val cur = m[f.id]
                if (cur != null) m + (f.id to cur.copy(progress = p, speed = sp, total = total)) else m
            }
            return
        }

        // ডাউনলোড অগ্রগতি
        val job = downloads[f.id] ?: return
        val name = job.name
        if (f.local.isDownloadingCompleted) {
            if (downloads.remove(f.id) != null) {
                speedTrack.remove(f.id)
                if (job.action != DownloadAction.VIEW) markDone(name, false)
                removeTransfer(f.id)
                val mk = job.mirrorKey
                if (mk != null) {
                    FolderMirror.onDownloaded(mk, job.file, f.local.path, f.id)
                } else if (job.file.enc) {
                    finishEncryptedDownload(f.local.path, name, f.id, job.action, job.file.messageId)
                } else when (job.action) {
                    DownloadAction.SAVE -> saveToDownloads(f.local.path, name, f.id)
                    DownloadAction.OPEN -> pendingAction.value = FileAction(f.local.path, name, false)
                    DownloadAction.SHARE -> pendingAction.value = FileAction(f.local.path, name, true)
                    DownloadAction.VIEW -> viewPaths.update { it + (job.file.messageId to f.local.path) }
                }
                pumpDownloads()
            }
        } else {
            if (job.state != TState.ACTIVE) return   // বিরতি/সারিতে থাকলে অগ্রগতি বদলাবে না
            val p = if (total > 0) (f.local.downloadedSize.toFloat() / total).coerceIn(0f, 1f) else 0f
            val sp = trackSpeed(f.id, f.local.downloadedSize.toLong())
            transfers.update { m ->
                val cur = m[f.id]
                if (cur != null) m + (f.id to cur.copy(progress = p, speed = sp, total = total)) else m
            }
        }
    }

    /** এনক্রিপ্টেড ভল্টের ফাইল: নামা শেষে ফোনেই ডিক্রিপ্ট করে তারপর সংরক্ষণ/খোলা/শেয়ার */
    private fun finishEncryptedDownload(cipherPath: String, name: String, fileId: Int, action: DownloadAction, messageId: Long = 0L) {
        Thread {
            val plain = EncVault.decryptToCache(cipherPath, name)
            if (plain == null) {
                if (action == DownloadAction.VIEW) viewPaths.update { it + (messageId to "") }
                send(TdApi.DeleteFile().apply { this.fileId = fileId })
                return@Thread
            }
            when (action) {
                DownloadAction.SAVE -> saveToDownloads(plain.absolutePath, name, fileId, deleteSrc = true)
                DownloadAction.OPEN -> {
                    pendingAction.value = FileAction(plain.absolutePath, name, false)
                    send(TdApi.DeleteFile().apply { this.fileId = fileId })   // এনক্রিপ্টেড ক্যাশ কপি সরানো
                }
                DownloadAction.SHARE -> {
                    pendingAction.value = FileAction(plain.absolutePath, name, true)
                    send(TdApi.DeleteFile().apply { this.fileId = fileId })
                }
                DownloadAction.VIEW -> {
                    viewPaths.update { it + (messageId to plain.absolutePath) }
                    send(TdApi.DeleteFile().apply { this.fileId = fileId })
                }
            }
        }.start()
    }

    private fun saveToDownloads(path: String, name: String, fileId: Int, deleteSrc: Boolean = false) {
        Thread {
            try {
                val safe = sanitize(name)
                val ext = safe.substringAfterLast('.', "").lowercase()
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
                val src = File(path)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safe)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val resolver = appContext.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException(tr("Could not create the file in Downloads", "Downloads-এ ফাইল তৈরি করা যায়নি"))
                    resolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { it.copyTo(out) }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    dir.mkdirs()
                    var dst = File(dir, safe)
                    var n = 1
                    while (dst.exists()) {
                        dst = File(dir, "${safe.substringBeforeLast('.', safe)} ($n)" +
                            (if (safe.contains('.')) "." + safe.substringAfterLast('.') else ""))
                        n++
                    }
                    src.inputStream().use { input -> FileOutputStream(dst).use { input.copyTo(it) } }
                }
                message.value = tr("\"$safe\" saved to Downloads", "\"$safe\" Downloads ফোল্ডারে সেভ হয়েছে")
                Notifications.done(appContext, tr("Download complete", "ডাউনলোড সম্পূর্ণ"), safe)
                // TDLib-এর ক্যাশ কপি মুছে জায়গা বাঁচানো (মেসেজ মোছে না)
                send(TdApi.DeleteFile().apply { this.fileId = fileId })
            } catch (e: Exception) {
                message.value = tr("Could not save: ${e.message}", "সেভ করা যায়নি: ${e.message}")
            } finally {
                if (deleteSrc) File(path).parentFile?.deleteRecursively()
            }
        }.start()
    }

    // ----------------------------------------------------------------- delete

    // ---------------------------------------------------------------- folders

    private var needAllCount = 0

    /** একাধিক স্ক্রিন একসাথে চাইতে পারে, তাই গণনা করে রাখা হয়। */
    @Synchronized
    fun setNeedAll(v: Boolean) {
        needAllCount = (needAllCount + if (v) 1 else -1).coerceAtLeast(0)
        needAll = needAllCount > 0
        refreshLoadAll()
    }

    fun folderNames(list: List<CloudFile>, custom: Set<String>): List<String> =
        (list.map { it.folder }.filter { it.isNotEmpty() }.toSet() + custom - VAULT_FOLDER).sortedBy { it.lowercase() }

    private fun cleanFolderName(raw: String): String? {
        val n = raw.replace('\n', ' ').trim().take(40)
        return if (n.isEmpty() || n == VAULT_FOLDER) null else n
    }

    private fun persistFolders() {
        prefs.edit().putStringSet("folders", HashSet(customFolders.value)).apply()
    }

    /** ফোল্ডার তৈরি (খালি অবস্থাতেও থাকে)। সঠিক নাম ফেরত দেয়, অবৈধ হলে null। */
    fun createFolder(raw: String): String? {
        val name = cleanFolderName(raw) ?: return null
        customFolders.update { it + name }
        persistFolders()
        return name
    }

    /** ফাইলগুলোর ক্যাপশন বদলে ফোল্ডারে সরায় ("" = ফোল্ডারহীন)। */
    fun moveToFolder(list: List<CloudFile>, folder: String) {
        knownKeys.clear(); knownReady = false   // ফোল্ডার বদলালে ডুপ্লিকেট-সূচি নতুন করে তৈরি হবে
        val target = folder.trim()
        list.forEach { f ->
            val newCaption = withFolder(f.caption, target)
            if (newCaption == f.caption) return@forEach
            val req = TdApi.EditMessageCaption().apply {
                chatId = this@TdManager.chatId
                messageId = f.messageId
                caption = TdApi.FormattedText().apply {
                    text = newCaption
                    entities = emptyArray<TdApi.TextEntity>()
                }
            }
            send(req, onError = { message.value = tr("Could not move \"${f.name}\"", "\"${f.name}\" সরানো যায়নি") }) {
                files.update { l ->
                    l.map { if (it.messageId == f.messageId) it.copy(caption = newCaption, folder = target) else it }
                }
            }
        }
    }

    fun renameFolder(old: String, raw: String) {
        knownKeys.clear(); knownReady = false   // ফোল্ডার বদলালে ডুপ্লিকেট-সূচি নতুন করে তৈরি হবে
        val name = cleanFolderName(raw) ?: return
        if (name == old) return
        if (hasMore.value) {
            message.value = tr("Please wait until all files have loaded", "সব ফাইল লোড হওয়া পর্যন্ত অপেক্ষা করুন")
            return
        }
        val targets = files.value.filter { it.folder == old }
        customFolders.update { (it - old) + name }
        persistFolders()
        FolderMirror.onFolderRenamed(old, name)   // ক্যাপশন বদলানোর আগেই, নইলে মিরর ভুল বুঝবে
        moveToFolder(targets, name)
    }

    /** ফোল্ডার মোছে; ভেতরের ফাইল মোছে না, ফোল্ডারহীন হয়ে যায়। */
    fun deleteFolder(name: String) {
        knownKeys.clear(); knownReady = false   // ফোল্ডার বদলালে ডুপ্লিকেট-সূচি নতুন করে তৈরি হবে
        if (hasMore.value) {
            message.value = tr("Please wait until all files have loaded", "সব ফাইল লোড হওয়া পর্যন্ত অপেক্ষা করুন")
            return
        }
        val targets = files.value.filter { it.folder == name }
        customFolders.update { it - name }
        persistFolders()
        FolderMirror.onFolderDeleted(name)
        moveToFolder(targets, "")
    }

    fun delete(f: CloudFile) = deleteMany(listOf(f))

    fun deleteMany(list: List<CloudFile>) {
        if (list.isEmpty()) return
        val ids = list.map { it.messageId }
        // সাথের প্রিভিউ-তথ্যের ফাইলও মুছে ফেলা হয়
        val withSidecars = ids + ids.mapNotNull { sidecars.remove(it)?.messageId }
        withSidecars.chunked(100).forEach { chunk ->
            send(TdApi.DeleteMessages().apply {
                chatId = this@TdManager.chatId
                messageIds = chunk.toLongArray()
                revoke = true
            })
        }
        list.forEach { val k = dupKey(it.folder, it.name, it.size); knownKeys.remove(k); origOf.remove(k)?.let { o -> knownKeys.remove(o) } }
        val gone = ids.toSet()
        files.update { l -> l.filterNot { it.messageId in gone } }
    }

    /** প্রিভিউ/মেটাডাটার ছোট ফাইলটি (UC-<মূল আইডি>.ucm) Saved Messages-এ পাঠায়। */
    internal fun sendSidecar(mainId: Long, built: File, dir: File, slotKey: Long = 0L) {
        if (chatId == 0L) {
            UploadJournal.remove(dir.absolutePath)
            dir.deleteRecursively()
            releaseMetaSlot(slotKey)
            MetaPipeline.finished()
            return
        }
        val named = File(built.parentFile, "UC-$mainId.ucm")
        val target = if (built.renameTo(named)) named else built
        val inner = TdApi.InputDocument().apply {
            document = TdApi.InputFileLocal().apply { path = target.absolutePath }
            disableContentTypeDetection = true
        }
        val content = TdApi.InputMessageDocument().apply {
            document = inner
            caption = TdApi.FormattedText().apply {
                text = "$SIDECAR_MARK $mainId"
                entities = emptyArray<TdApi.TextEntity>()
            }
        }
        val req = TdApi.SendMessage().apply {
            chatId = this@TdManager.chatId
            inputMessageContent = content
        }
        send(req, onError = { UploadJournal.remove(dir.absolutePath); dir.deleteRecursively(); releaseMetaSlot(slotKey); MetaPipeline.finished() }) { obj ->
            if (obj is TdApi.Message) {
                UploadJournal.remove(dir.absolutePath)   // TDLib-এর হাতে গেছে; কিল হলেও সে-ই পাঠাবে
                sidecarTemp[obj.id] = SidecarPending(mainId, dir, slotKey)
            } else {
                UploadJournal.remove(dir.absolutePath)
                dir.deleteRecursively()
                releaseMetaSlot(slotKey)
                MetaPipeline.finished()
            }
        }
    }

    internal fun sanitize(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }
}
