package com.unofficial.unlimcloud

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** একটি ক্লাউড-ফোল্ডার ↔ ফোনের একটি ফোল্ডার (SAF tree URI) */
data class MirrorRule(val folder: String, val uri: String, val deleteRemoved: Boolean = false)

private class MirrorProg(val total: Int) {
    val done = AtomicInteger(0)
    val failed = AtomicInteger(0)
}

private class LocalEntry(val docId: String, val size: Long)

/**
 * ক্লাউড → ফোন ফোল্ডার মিরর (একমুখী)।
 *
 * ক্লাউডের একটি ফোল্ডারের সব ফাইল ফোনের বেছে নেওয়া ফোল্ডারে নামিয়ে রাখে এবং নতুন ফাইল এলে নিজে থেকে নামায়।
 *  - ফোনের ফোল্ডারে আগে থেকে থাকা একই নাম+সাইজের ফাইল আবার নামানো হয় না।
 *  - মিরর যে ফাইল নামিয়েছে তা আপনি ফোন থেকে মুছলে আবার নামানো হয় না ("আবার পূরণ" চাপলে নামবে)।
 *  - "ক্লাউড থেকে সরলে ফোন থেকেও মুছুন" চালু থাকলে শুধু মিররের নিজের নামানো ফাইলই মোছা হয়, অন্য কিছু নয়।
 *  - ক্লাউডের কিছুই কখনো বদলায়/মোছে না।
 */
object FolderMirror {
    private val _rules = MutableStateFlow<List<MirrorRule>>(emptyList())
    val rules: StateFlow<List<MirrorRule>> = _rules

    private val _status = MutableStateFlow<Map<String, String>>(emptyMap())
    val status: StateFlow<Map<String, String>> = _status

    private lateinit var appContext: Context
    private lateinit var prefs: android.content.SharedPreferences
    private val handler = Handler(Looper.getMainLooper())
    private val syncExec = Executors.newSingleThreadExecutor()
    private val copyExec = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    @Volatile private var rerun = false
    @Volatile private var holdUntil = 0L

    private val inFlight = ConcurrentHashMap<Long, String>()      // messageId -> ফোল্ডার (নামানো চলছে)
    private val prog = ConcurrentHashMap<String, MirrorProg>()
    private val states = ConcurrentHashMap<String, MutableMap<Long, String>>()   // ফোল্ডার -> (messageId -> ফোনের ফাইলনাম)

    private val syncRunnable = Runnable { syncExec.execute { runSync() } }

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences("unlim_mirror", Context.MODE_PRIVATE)
        _rules.value = try {
            val a = JSONArray(prefs.getString("rules", "[]"))
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                MirrorRule(o.getString("f"), o.getString("u"), o.optBoolean("d", false))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun persistRules() {
        val a = JSONArray()
        _rules.value.forEach { a.put(JSONObject().put("f", it.folder).put("u", it.uri).put("d", it.deleteRemoved)) }
        prefs.edit().putString("rules", a.toString()).apply()
    }

    private fun setStatus(folder: String, text: String) {
        _status.update { it + (folder to text) }
    }

    // ------------------------------------------------------------ নিয়ম চালু/বন্ধ

    fun ruleFor(folder: String): MirrorRule? = _rules.value.firstOrNull { it.folder == folder }

    /** ফোল্ডারটি [uri]-তে মিরর করা শুরু (আগে থেকে থাকলে ফোনের ফোল্ডার বদলায়) */
    fun enable(folder: String, uri: Uri) {
        if (!::appContext.isInitialized || folder.isEmpty() || folder == VAULT_FOLDER) return
        try {
            appContext.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            TdManager.message.value = tr("Could not get access to that folder", "ফোল্ডারটির অনুমতি পাওয়া যায়নি")
            return
        }
        val old = ruleFor(folder)
        val u = uri.toString()
        if (old != null && old.uri != u) {
            clearState(folder)
            releaseIfUnused(old.uri, exceptFolder = folder)
        }
        _rules.update { l -> l.filterNot { it.folder == folder } + MirrorRule(folder, u, old?.deleteRemoved ?: false) }
        persistRules()
        setStatus(folder, tr("Starting…", "শুরু হচ্ছে…"))
        requestSync(0L)
    }

    fun disable(folder: String) {
        val old = ruleFor(folder) ?: return
        _rules.update { l -> l.filterNot { it.folder == folder } }
        persistRules()
        clearState(folder)
        prog.remove(folder)
        _status.update { it - folder }
        releaseIfUnused(old.uri, exceptFolder = folder)
    }

    fun setDeleteRemoved(folder: String, v: Boolean) {
        _rules.update { l -> l.map { if (it.folder == folder) it.copy(deleteRemoved = v) else it } }
        persistRules()
        if (v) requestSync(0L)
    }

    /** ফোনে থাকা ফাইলের তালিকা মিলিয়ে যা নেই তা আবার নামায় (নিজের মুছে ফেলা ফাইলও) */
    fun refill(folder: String) {
        clearState(folder)
        requestSync(0L)
    }

    fun syncNow() = requestSync(0L)

    private fun releaseIfUnused(uri: String, exceptFolder: String) {
        if (_rules.value.any { it.uri == uri && it.folder != exceptFolder }) return
        try {
            appContext.contentResolver.releasePersistableUriPermission(
                Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
    }

    /** অ্যাপে ফোল্ডারের নাম বদলালে: নিয়ম ও অবস্থা নতুন নামে সরানো (ক্যাপশন বদলের মাঝে সিঙ্ক থামিয়ে রাখা হয়) */
    fun onFolderRenamed(old: String, new: String) {
        val r = ruleFor(old) ?: return
        holdUntil = System.currentTimeMillis() + 45_000L
        val st = state(old)
        states.remove(old)
        stateFile(old).delete()
        _rules.update { l -> l.filterNot { it.folder == old || it.folder == new } + r.copy(folder = new) }
        persistRules()
        synchronized(st) { states[new] = st }
        saveState(new)
        _status.update { m -> (m - old) + (new to (m[old] ?: "")) }
        requestSync(46_000L)
    }

    /** অ্যাপে ফোল্ডার মুছলে মিরর বন্ধ হয় (ফোনের ফাইল থেকে যায়) */
    fun onFolderDeleted(name: String) {
        if (ruleFor(name) != null) {
            holdUntil = System.currentTimeMillis() + 45_000L
            disable(name)
        }
    }

    fun prettyPath(uri: String): String =
        Uri.decode(Uri.parse(uri).lastPathSegment ?: uri).replace("primary:", "/")

    // ------------------------------------------------------------ অবস্থা (কোন মেসেজ কোন ফাইল হয়ে নেমেছে)

    private fun stateFile(folder: String) = File(appContext.filesDir, "mirror_" + Integer.toHexString(folder.hashCode()) + ".json")

    private fun state(folder: String): MutableMap<Long, String> = states.getOrPut(folder) {
        val m = HashMap<Long, String>()
        try {
            val f = stateFile(folder)
            if (f.exists()) {
                val o = JSONObject(f.readText())
                o.keys().forEach { k -> k.toLongOrNull()?.let { id -> m[id] = o.getString(k) } }
            }
        } catch (_: Exception) {
        }
        m
    }

    private fun saveState(folder: String) {
        val st = states[folder] ?: return
        try {
            val o = JSONObject()
            synchronized(st) { st.forEach { (k, v) -> o.put(k.toString(), v) } }
            stateFile(folder).writeText(o.toString())
        } catch (_: Exception) {
        }
    }

    private fun clearState(folder: String) {
        states.remove(folder)
        try { stateFile(folder).delete() } catch (_: Exception) {}
    }

    // ------------------------------------------------------------ সিঙ্ক চালানো

    fun requestSync(delayMs: Long = 0L) {
        if (!::appContext.isInitialized || _rules.value.isEmpty()) return
        handler.removeCallbacks(syncRunnable)
        handler.postDelayed(syncRunnable, delayMs)
    }

    /** TdManager.onUpdate থেকে: সেভড মেসেজে নতুন/বদলানো/মোছা ফাইল এলে একটু পরে সিঙ্ক */
    fun onUpdate(obj: TdApi.Object, savedChatId: Long) {
        if (savedChatId == 0L || _rules.value.isEmpty()) return
        val c = when (obj) {
            is TdApi.UpdateNewMessage -> obj.message.chatId
            is TdApi.UpdateMessageSendSucceeded -> obj.message.chatId
            is TdApi.UpdateMessageContent -> obj.chatId
            is TdApi.UpdateDeleteMessages -> obj.chatId
            else -> return
        }
        if (c == savedChatId) requestSync(10_000L)
    }

    private fun runSync() {
        if (!running.compareAndSet(false, true)) {
            rerun = true
            return
        }
        try {
            do {
                rerun = false
                val wait = holdUntil - System.currentTimeMillis()
                if (wait > 0) {
                    requestSync(wait + 500L)
                    break
                }
                syncAll()
            } while (rerun)
        } catch (_: Throwable) {
        } finally {
            running.set(false)
        }
    }

    private fun syncAll() {
        val rs = _rules.value
        if (rs.isEmpty()) return
        val all = TdManager.fetchAllFiles()
        if (all == null) {
            rs.forEach { if (!prog.containsKey(it.folder)) setStatus(it.folder, tr("Waiting for connection…", "সংযোগের অপেক্ষায়…")) }
            return
        }
        rs.forEach { syncRule(it, all) }
    }

    private fun listChildren(tree: Uri): Map<String, LocalEntry>? {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(tree)
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val out = HashMap<String, LocalEntry>()
            val cursor = appContext.contentResolver.query(
                kids,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE
                ),
                null, null, null
            ) ?: return null
            cursor.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(1) ?: continue
                    out[n] = LocalEntry(c.getString(0), if (c.isNull(2)) -1L else c.getLong(2))
                }
            }
            out
        } catch (e: Exception) {
            null
        }
    }

    private fun syncRule(rule: MirrorRule, all: List<CloudFile>) {
        val folder = rule.folder
        val cloud = all.filter { it.folder == folder && !it.enc }
        val tree = Uri.parse(rule.uri)
        val listing = listChildren(tree)
        if (listing == null) {
            setStatus(folder, tr("Phone folder not accessible — choose it again", "ফোনের ফোল্ডারে ঢোকা যাচ্ছে না — আবার বেছে নিন"))
            return
        }
        val st = state(folder)
        val todo = ArrayList<CloudFile>()
        synchronized(st) {
            val claimed = HashSet(st.values)
            for (f in cloud) {
                if (st.containsKey(f.messageId)) continue            // আগেই নামানো (ফোন থেকে মুছে থাকলেও আবার নামে না)
                if (inFlight.containsKey(f.messageId)) continue
                val safe = TdManager.sanitize(f.name)
                val local = listing[safe]
                if (local != null && local.size == f.size && safe !in claimed) {
                    st[f.messageId] = safe                            // ফোনে আগে থেকেই আছে: নামানো লাগবে না
                    claimed.add(safe)
                    continue
                }
                todo.add(f)
            }
        }

        if (rule.deleteRemoved) {
            val alive = cloud.map { it.messageId }.toSet()
            val gone = synchronized(st) { st.entries.filter { it.key !in alive && !inFlight.containsKey(it.key) }.map { it.key to it.value } }
            for ((id, name) in gone) {
                listing[name]?.let {
                    try {
                        DocumentsContract.deleteDocument(appContext.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, it.docId))
                    } catch (_: Exception) {
                    }
                }
                synchronized(st) { st.remove(id) }
            }
        }
        saveState(folder)

        if (todo.isEmpty()) {
            if (inFlight.values.none { it == folder }) {
                prog.remove(folder)
                val t = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
                setStatus(folder, tr("Up to date • $t", "আপ-টু-ডেট • $t"))
            }
            return
        }
        val pending = inFlight.values.count { it == folder }
        val p = MirrorProg(todo.size + pending)
        prog[folder] = p
        setStatus(folder, tr("Downloading 0/${p.total}", "নামছে 0/${p.total}"))
        for (f in todo) {
            inFlight[f.messageId] = folder
            if (!TdManager.download(f, DownloadAction.SAVE, folder)) inFlight.remove(f.messageId)
        }
    }

    // ------------------------------------------------------------ নামানো শেষে ফোনের ফোল্ডারে কপি

    private fun bump(folder: String, ok: Boolean) {
        val p = prog[folder] ?: return
        if (ok) p.done.incrementAndGet() else p.failed.incrementAndGet()
        val d = p.done.get()
        val fl = p.failed.get()
        if (d + fl >= p.total) {
            prog.remove(folder)
            setStatus(
                folder,
                if (fl == 0) tr("Up to date", "আপ-টু-ডেট")
                else tr("$fl failed — will retry on next sync", "$fl টি ব্যর্থ — পরের সিঙ্কে আবার চেষ্টা হবে")
            )
        } else {
            setStatus(folder, tr("Downloading $d/${p.total}", "নামছে $d/${p.total}"))
        }
    }

    /** TdManager: নামানো ব্যর্থ হলে (মিররের জন্য আলাদা, "ব্যর্থ ডাউনলোড" তালিকায় যায় না) */
    internal fun onFailed(folder: String, f: CloudFile) {
        inFlight.remove(f.messageId)
        bump(folder, false)
    }

    /** TdManager: TDLib-এর নামানো শেষ। ফাইলটি ফোনের ফোল্ডারে কপি করে ক্যাশ কপি মোছে। */
    internal fun onDownloaded(folder: String, f: CloudFile, path: String, fileId: Int) {
        copyExec.execute {
            var ok = false
            try {
                val rule = ruleFor(folder)
                if (rule != null) {
                    copyToPhone(rule, f, path)
                    ok = true
                }
            } catch (e: Throwable) {
                TdManager.message.value = tr("Mirror: could not save \"${f.name}\": ${e.message}", "মিরর: \"${f.name}\" সেভ করা যায়নি: ${e.message}")
            } finally {
                inFlight.remove(f.messageId)
                // TDLib-এর ক্যাশ কপি মুছে জায়গা বাঁচানো (ক্লাউডের মেসেজ মোছে না)
                TdManager.send(TdApi.DeleteFile().apply { this.fileId = fileId })
                bump(folder, ok)
            }
        }
    }

    private fun uniqueName(safe: String, taken: Set<String>): String {
        if (safe !in taken) return safe
        val base = safe.substringBeforeLast('.', safe)
        val ext = if (safe.contains('.')) "." + safe.substringAfterLast('.') else ""
        var n = 1
        while ("$base ($n)$ext" in taken) n++
        return "$base ($n)$ext"
    }

    private fun copyToPhone(rule: MirrorRule, f: CloudFile, path: String) {
        val tree = Uri.parse(rule.uri)
        val resolver = appContext.contentResolver
        val listing = listChildren(tree)
            ?: throw IOException(tr("Phone folder not accessible", "ফোনের ফোল্ডারে ঢোকা যাচ্ছে না"))
        val safe = TdManager.sanitize(f.name)
        val name = uniqueName(safe, listing.keys)
        val ext = safe.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(resolver, parent, mime, name)
            ?: throw IOException(tr("Could not create the file", "ফাইল তৈরি করা যায়নি"))
        val src = File(path)
        try {
            val out = resolver.openOutputStream(doc) ?: throw IOException(tr("Could not write the file", "ফাইলে লেখা যায়নি"))
            out.use { o -> src.inputStream().use { it.copyTo(o, 1 shl 16) } }
            var actual = name
            resolver.query(
                doc,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { actual = it }
                    if (!c.isNull(1) && c.getLong(1) != src.length()) throw IOException(tr("Size mismatch after copy", "কপির পর সাইজ মেলেনি"))
                }
            }
            val st = state(rule.folder)
            synchronized(st) { st[f.messageId] = actual }
            saveState(rule.folder)
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, doc) } catch (_: Exception) {}
            throw e
        }
    }
}
