package com.unofficial.unlimcloud

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** ইনডেক্সে থাকা একটি ফোন-ফাইল */
data class AFile(val id: Long, val name: String, val size: Long, val mtype: Int, val rel: String, val added: Long)

/**
 * অটো-আপলোড + "Non Uploaded Files" ব্যানার।
 *
 * ভারী স্ক্যান এড়াতে: (১) নতুন ফাইল এলে Android নিজেই JobScheduler-এর Content-URI ট্রিগারে জানায় (ব্যাকগ্রাউন্ডে কিছু চলে না),
 * (২) শুধু `_id > শেষ চেকপয়েন্ট` কোয়েরি (MediaStore-এর ইনডেক্সড কলাম), (৩) ফাইলের অবস্থা একটি ছোট SQLite টেবিলে,
 * (৪) একসাথে অল্প কিছু ফাইল ফিড (ব্যাকপ্রেশার), (৫) মোছা ফাইলের রো আলসেভাবে/ব্যাচে পরিষ্কার।
 */
object AutoUpload {
    const val TARGET_VAULT = "vault"
    const val TARGET_DRIVE = "drive"
    const val DRIVE_FOLDER = "Auto Upload"

    // অবস্থা: 0 = আপলোড হয়নি, 1 = আপলোড হয়েছে, 2 = কিউতে/চলছে
    private const val S_NEW = 0
    private const val S_DONE = 1
    private const val S_QUEUED = 2
    private const val MAX_TRIES = 3
    private const val IN_FLIGHT_LIMIT = 25
    private const val SETTLE_SEC = 20L          // এত সেকেন্ডের মধ্যে বদলানো ফাইল (ডাউনলোড চলছে হতে পারে) পরে নেওয়া হবে
    const val JOB_A = 4801
    const val JOB_B = 4802

    // ---------------------------------------------------------------- সেটিংস
    val autoOn = MutableStateFlow(false)
    val bannerOn = MutableStateFlow(true)
    val target = MutableStateFlow(TARGET_VAULT)
    val unmeteredOnly = MutableStateFlow(false)
    /** দেখানো/আপলোডের ফাইল-ধরন (Cat.ordinal)। ডিফল্ট: শুধু ছবি ও ভিডিও */
    val cats = MutableStateFlow(setOf(Cat.PHOTOS.ordinal, Cat.VIDEOS.ordinal))
    private val includeOther: Boolean get() = cats.value.any { it != Cat.PHOTOS.ordinal && it != Cat.VIDEOS.ordinal }
    val bannerAll = MutableStateFlow(false)
    val folders = MutableStateFlow(listOf("DCIM/Camera/", "Download/"))

    val pendingCount = MutableStateFlow(0)
    val uploadedCount = MutableStateFlow(0)
    val busy = MutableStateFlow(false)

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var db: SQLiteDatabase
    private var inited = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dbExec = Executors.newSingleThreadExecutor()
    private val feedExec = Executors.newSingleThreadExecutor()
    private val feeding = AtomicBoolean(false)
    private val feedQueue = ConcurrentLinkedQueue<Pair<Long, String>>()
    private val running = AtomicBoolean(false)
    @Volatile private var rerun = false
    @Volatile private var lastReconcile = 0L
    @Volatile private var lastPrune = 0L
    @Volatile private var cloudCache: Set<String>? = null
    @Volatile private var cloudCacheAt = 0L

    private val filesUri: Uri get() = MediaStore.Files.getContentUri("external")

    @Synchronized
    fun init(ctx: Context) {
        if (inited) return
        inited = true
        app = ctx.applicationContext
        prefs = app.getSharedPreferences("auto_upload", Context.MODE_PRIVATE)
        db = Helper(app).writableDatabase
        autoOn.value = prefs.getBoolean("auto", false)
        bannerOn.value = prefs.getBoolean("banner", true)
        target.value = prefs.getString("target", TARGET_VAULT) ?: TARGET_VAULT
        unmeteredOnly.value = prefs.getBoolean("unmetered", false)
        cats.value = prefs.getString("cats", null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.toSet()
            ?: (if (prefs.getBoolean("other", false)) Cat.entries.map { it.ordinal }.toSet() - Cat.OTHER.ordinal else setOf(Cat.PHOTOS.ordinal, Cat.VIDEOS.ordinal))
        bannerAll.value = prefs.getBoolean("all", false)
        folders.value = prefs.getString("folders", null)?.split("\n")?.filter { it.isNotBlank() }
            ?: listOf("DCIM/Camera/", "Download/")
        pendingCount.value = prefs.getInt("c_pending", 0)
        uploadedCount.value = prefs.getInt("c_done", 0)
        // TDLib তৈরি হলে / ভল্ট আনলক হলে একবার মিলিয়ে নেওয়া
        scope.launch {
            TdManager.auth.collect { if (it == Auth.Ready) refresh(force = false) }
        }
        scope.launch {
            EncVault.state.collect {
                if (it == VState.Unlocked) {
                    lastReconcile = 0L
                    refresh(force = true)
                    if (autoOn.value && target.value == TARGET_VAULT) Thread { runBackground(app) { false } }.start()
                }
            }
        }
        if (autoOn.value) ensureScheduled(app)
    }

    // ---------------------------------------------------------------- অনুমতি
    fun hasAccess(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    // ---------------------------------------------------------------- সেটিংস বদল
    private fun resetScan() {
        prefs.edit().putLong("scan_ckpt", 0L).apply()
    }

    fun setAuto(ctx: Context, v: Boolean) {
        init(ctx)
        autoOn.value = v
        prefs.edit().putBoolean("auto", v).apply()
        if (v) {
            // "এখন থেকে" নতুন ফাইল অটো-আপলোড হবে: পুরনোগুলো শুধু ব্যানারে আসবে
            dbExec.execute {
                prefs.edit().putLong("auto_start", maxStoreId()).apply()
                ensureScheduled(app)
                scanIncremental()
                refreshCounts()
            }
        } else cancelJobs(app)
    }

    fun setBanner(v: Boolean) { bannerOn.value = v; prefs.edit().putBoolean("banner", v).apply() }
    fun setTarget(v: String) { target.value = v; prefs.edit().putString("target", v).apply() }
    fun setUnmetered(v: Boolean) {
        unmeteredOnly.value = v
        prefs.edit().putBoolean("unmetered", v).apply()
        if (autoOn.value) { cancelJobs(app); ensureScheduled(app) }
    }
    fun setCat(c: Cat, on: Boolean) {
        val before = includeOther
        cats.value = if (on) cats.value + c.ordinal else cats.value - c.ordinal
        prefs.edit().putString("cats", cats.value.joinToString(",")).apply()
        if (includeOther && !before || (on && c != Cat.PHOTOS && c != Cat.VIDEOS)) resetScan()   // নতুন ধরনের ফাইল ইনডেক্সে আনতে
        refresh(force = false)
        if (autoOn.value) { cancelJobs(app); ensureScheduled(app) }
    }

    fun setBannerAll(v: Boolean) {
        bannerAll.value = v
        prefs.edit().putBoolean("all", v).apply()
        refresh(force = false)
    }

    private fun saveFolders(l: List<String>) {
        folders.value = l
        prefs.edit().putString("folders", l.joinToString("\n")).apply()
        resetScan()
        refresh(force = false)
    }

    fun addFolder(rel: String) {
        var r = rel.trim().trimStart('/')
        if (r.isEmpty()) {
            TdManager.message.value = tr("Choose a specific folder, not the whole storage", "পুরো স্টোরেজ নয়, নির্দিষ্ট ফোল্ডার বাছুন")
            return
        }
        if (!r.endsWith("/")) r += "/"
        if (folders.value.any { it.equals(r, true) }) return
        saveFolders(folders.value + r)
    }

    fun removeFolder(rel: String) = saveFolders(folders.value - rel)

    /** SAF ফোল্ডার-ইউআরআই থেকে "DCIM/Camera/" ধরনের আপেক্ষিক পথ */
    fun relFromTree(tree: Uri): String? = try {
        val id = android.provider.DocumentsContract.getTreeDocumentId(tree)
        id.substringAfter(':', "")
    } catch (_: Exception) { null }

    // ---------------------------------------------------------------- JobScheduler (Content-URI ট্রিগার)
    private fun jobInfo(ctx: Context, id: Int): JobInfo {
        val b = JobInfo.Builder(id, ComponentName(ctx, AutoUploadJob::class.java))
            .setRequiredNetworkType(if (unmeteredOnly.value) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
            .setTriggerContentUpdateDelay(3_000)
            .setTriggerContentMaxDelay(15_000)
        val flag = JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
        b.addTriggerContentUri(JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, flag))
        b.addTriggerContentUri(JobInfo.TriggerContentUri(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, flag))
        b.addTriggerContentUri(JobInfo.TriggerContentUri(filesUri, flag))
        return b.build()
    }

    fun ensureScheduled(ctx: Context) {
        try {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val pending = js.allPendingJobs.map { it.id }
            if (JOB_A !in pending && JOB_B !in pending) js.schedule(jobInfo(ctx, JOB_A))
        } catch (_: Exception) {
        }
    }

    /** চলার সময় অন্য আইডিতে নতুন ট্রিগার বসায়, যাতে চলমান কাজ থামে না আবার নতুন ফাইলও মিস হয় না */
    internal fun rearm(ctx: Context, runningId: Int) {
        try {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            val other = if (runningId == JOB_A) JOB_B else JOB_A
            js.schedule(jobInfo(ctx, other))
        } catch (_: Exception) {
        }
    }

    private fun cancelJobs(ctx: Context) {
        try {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            js.cancel(JOB_A); js.cancel(JOB_B)
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- ডাটাবেস
    private class Helper(c: Context) : SQLiteOpenHelper(c, "auto_upload.db", null, 2) {
        override fun onCreate(d: SQLiteDatabase) {
            d.execSQL(
                "CREATE TABLE f(id INTEGER PRIMARY KEY, name TEXT NOT NULL, sname TEXT NOT NULL, size INTEGER NOT NULL, " +
                    "rel TEXT NOT NULL, mtype INTEGER NOT NULL, added INTEGER NOT NULL, st INTEGER NOT NULL DEFAULT 0, tries INTEGER NOT NULL DEFAULT 0, cat INTEGER NOT NULL DEFAULT 6)"
            )
            d.execSQL("CREATE INDEX f_st ON f(st, id)")
            d.execSQL("CREATE INDEX f_ns ON f(sname, size)")
        }
        override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) {
            if (o < 2) {
                d.execSQL("ALTER TABLE f ADD COLUMN cat INTEGER NOT NULL DEFAULT 6")
                d.beginTransaction()
                try {
                    val rows = ArrayList<Pair<Long, String>>()
                    d.rawQuery("SELECT id,name FROM f", null).use { while (it.moveToNext()) rows.add(it.getLong(0) to it.getString(1)) }
                    rows.forEach { (id, nm) -> d.execSQL("UPDATE f SET cat=? WHERE id=?", arrayOf(catOf(nm, 0).toLong(), id)) }
                    d.setTransactionSuccessful()
                } finally { d.endTransaction() }
            }
        }
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /** ওয়াচ-করা ফোল্ডারে পড়ে কিনা (SQL অংশ + আর্গুমেন্ট) */
    private fun watchedSql(): Pair<String, List<String>> {
        val fs = folders.value
        if (fs.isEmpty()) return "0" to emptyList()
        return fs.joinToString(" OR ", "(", ")") { "rel LIKE ? ESCAPE '\\'" } to fs.map { esc(it) + "%" }
    }

    private fun typeSql(): String = "cat IN (${cats.value.joinToString(",").ifEmpty { "-1" }})"

    /** ছবি/ভিডিও মিডিয়া-টাইপ হলে সেটাই, নইলে এক্সটেনশন দেখে */
    private fun catOf(name: String, mtype: Int): Int = when (mtype) {
        1 -> Cat.PHOTOS.ordinal
        3 -> Cat.VIDEOS.ordinal
        else -> Cat.of(name).ordinal
    }

    /** ক্লাউডে ফোনের ফোল্ডারের হুবহু নামে ফোল্ডার হবে (সর্বশেষ অংশ) */
    fun cloudFolder(rel: String): String =
        rel.trim('/').substringAfterLast('/').trim().take(60).ifEmpty { tr("Phone", "ফোন") }

    /** অটো-আপলোডের পরিসর: ওয়াচ-করা ফোল্ডার ∩ (ছবি/ভিডিও অথবা সব ধরনের) */
    private fun autoScope(): Pair<String, List<String>> {
        val (w, a) = watchedSql()
        return "($w AND ${typeSql()})" to a
    }

    /** ব্যানারের পরিসর: ওয়াচ-করা ফোল্ডার, অথবা "সব ফোল্ডার" চালু থাকলে সব ছবি/ভিডিও */
    private fun bannerScope(): Pair<String, List<String>> {
        val (w, a) = watchedSql()
        return if (bannerAll.value) "(${typeSql()} AND ($w OR mtype IN (1,3)))" to a
        else "($w AND ${typeSql()})" to a
    }

    private fun count(st: Int, scope: Pair<String, List<String>>): Int {
        val c = db.rawQuery("SELECT COUNT(*) FROM f WHERE st=? AND ${scope.first}", (listOf(st.toString()) + scope.second).toTypedArray())
        return c.use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    fun refreshCounts() {
        try {
            val sc = bannerScope()
            val p = count(S_NEW, sc)
            val d = count(S_DONE, sc)
            pendingCount.value = p
            uploadedCount.value = d
            prefs.edit().putInt("c_pending", p).putInt("c_done", d).apply()
        } catch (_: Exception) {
        }
    }

    private fun rowOf(c: android.database.Cursor) =
        AFile(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3), c.getString(4), c.getLong(5))

    /** তালিকার পাতা (নতুন থেকে পুরনো)। state 0 = আপলোড হয়নি, 1 = আপলোড হয়েছে */
    fun page(state: Int, beforeId: Long, limit: Int, rel: String? = null): List<AFile> {
        val sc = bannerScope()
        val out = ArrayList<AFile>(limit)
        db.rawQuery(
            "SELECT id,name,size,mtype,rel,added FROM f WHERE st=? AND id<? AND ${sc.first}${if (rel != null) " AND rel=?" else ""} ORDER BY id DESC LIMIT ?",
            (listOf(state.toString(), beforeId.toString()) + sc.second + (if (rel != null) listOf(rel) else emptyList()) + limit.toString()).toTypedArray()
        ).use { while (it.moveToNext()) out.add(rowOf(it)) }
        return out
    }

    fun total(state: Int): Int = count(state, bannerScope())

    class FolderStat(val rel: String, val count: Int, val bytes: Long)

    /** ফোল্ডার অনুযায়ী ফাইল-সংখ্যা ও সাইজ */
    fun folderStats(state: Int): List<FolderStat> {
        val sc = bannerScope()
        val out = ArrayList<FolderStat>()
        db.rawQuery(
            "SELECT rel, COUNT(*), SUM(size) FROM f WHERE st=? AND ${sc.first} GROUP BY rel ORDER BY rel COLLATE NOCASE",
            (listOf(state.toString()) + sc.second).toTypedArray()
        ).use { while (it.moveToNext()) out.add(FolderStat(it.getString(0), it.getInt(1), it.getLong(2))) }
        return out
    }

    /** সব আইডি (নতুন থেকে পুরনো) — "সব সিলেক্ট"-এর জন্য */
    fun allIds(state: Int, rel: String? = null): LongArray {
        val sc = bannerScope()
        db.rawQuery(
            "SELECT id FROM f WHERE st=? AND ${sc.first}${if (rel != null) " AND rel=?" else ""} ORDER BY id DESC",
            (listOf(state.toString()) + sc.second + (if (rel != null) listOf(rel) else emptyList())).toTypedArray()
        ).use {
            val a = LongArray(it.count)
            var i = 0
            while (it.moveToNext()) a[i++] = it.getLong(0)
            return a
        }
    }

    fun uriOf(id: Long): Uri = ContentUris.withAppendedId(filesUri, id)

    // ---------------------------------------------------------------- MediaStore স্ক্যান (ইনক্রিমেন্টাল)
    /** Android 11+ এ sortOrder-এ LIMIT চলে না, তাই Bundle ব্যবহার */
    private fun limitedQuery(proj: Array<String>, sel: String?, args: Array<String>?, order: String, limit: Int): android.database.Cursor? =
        if (Build.VERSION.SDK_INT >= 26) {
            val b = android.os.Bundle()
            if (sel != null) b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
            if (args != null) b.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, order)
            b.putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
            app.contentResolver.query(filesUri, proj, b, null)
        } else app.contentResolver.query(filesUri, proj, sel, args, "$order LIMIT $limit")

    private fun maxStoreId(): Long = try {
        limitedQuery(arrayOf("_id"), null, null, "_id DESC", 1)?.use { if (it.moveToFirst()) it.getLong(0) else 0L } ?: 0L
    } catch (_: Exception) { 0L }

    private fun relOf(path: String?, rel: String?): String {
        if (!rel.isNullOrEmpty()) return rel
        if (path == null) return ""
        val p = path.replace(Regex("^/storage/(emulated/\\d+|[^/]+)/"), "")
        return if (p.contains('/')) p.substringBeforeLast('/') + "/" else ""
    }

    private fun matchesWatched(rel: String): Boolean = folders.value.any { rel.startsWith(it, ignoreCase = true) }

    /** `_id > চেকপয়েন্ট` — নতুন ফাইল ইনডেক্সে ঢোকায়। প্রথমবার/সেটিং বদলের পর পূর্ণ ইনডেক্স (ব্যাচে, ব্যাকগ্রাউন্ড থ্রেডে)। */
    @Synchronized
    private fun scanIncremental(): Int {
        if (!hasAccess(app)) return 0
        var ckpt = prefs.getLong("scan_ckpt", 0L)
        var added = 0
        val nowSec = System.currentTimeMillis() / 1000
        val relCol = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "_data"
        val proj = arrayOf("_id", "_display_name", "_size", "media_type", "date_added", "date_modified", relCol)
        val sel = if (includeOther) "_id > ?" else "_id > ? AND media_type IN (1,3)"
        try {
            while (true) {
                var n = 0
                var stop = false
                db.beginTransaction()
                try {
                    val c = limitedQuery(proj, sel, arrayOf(ckpt.toString()), "_id ASC", 500)
                    if (c != null) {
                        try {
                            while (c.moveToNext()) {
                                n++
                                val id = c.getLong(0)
                                val size = if (c.isNull(2)) 0L else c.getLong(2)
                                val mod = if (c.isNull(5)) 0L else c.getLong(5)
                                if (mod > 0 && nowSec - mod < SETTLE_SEC) { stop = true; break }   // এখনো লেখা চলতে পারে
                                ckpt = id
                                val name = c.getString(1)
                                if (name == null || size <= 0 || name.startsWith(".")) continue   // লুকানো/ট্র্যাশ ফাইল বাদ
                                val mtype = c.getInt(3)
                                val rel = if (Build.VERSION.SDK_INT >= 29) relOf(null, c.getString(6)) else relOf(c.getString(6), null)
                                if (mtype != 1 && mtype != 3 && !matchesWatched(rel)) continue
                                val cv = android.content.ContentValues()
                                cv.put("id", id); cv.put("name", name); cv.put("sname", TdManager.sanitize(name)); cv.put("size", size)
                                cv.put("rel", rel); cv.put("mtype", mtype); cv.put("added", c.getLong(4)); cv.put("cat", catOf(name, mtype))
                                if (db.insertWithOnConflict("f", null, cv, SQLiteDatabase.CONFLICT_IGNORE) != -1L) added++
                            }
                        } finally {
                            c.close()
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                prefs.edit().putLong("scan_ckpt", ckpt).apply()
                if (stop) { scheduleLater(); break }
                if (n < 500) break
            }
        } catch (_: Exception) {
        }
        return added
    }

    /** সদ্য বদলানো ফাইলের জন্য কিছুক্ষণ পরে আবার দেখা */
    private fun scheduleLater() {
        scope.launch {
            kotlinx.coroutines.delay((SETTLE_SEC + 5) * 1000)
            if (hasAccess(app)) { dbExec.execute { scanIncremental(); refreshCounts() } }
        }
    }

    /** মুছে ফেলা ফাইলের রো পরিষ্কার: ৫০০টি করে MediaStore-এ আছে কিনা দেখে */
    private fun prune() {
        if (!hasAccess(app)) return
        val ids = ArrayList<Long>()
        db.rawQuery("SELECT id FROM f", null).use { while (it.moveToNext()) ids.add(it.getLong(0)) }
        var i = 0
        db.beginTransaction()
        try {
            while (i < ids.size) {
                val chunk = ids.subList(i, minOf(i + 500, ids.size))
                i += 500
                val present = HashSet<Long>()
                app.contentResolver.query(filesUri, arrayOf("_id"), "_id IN (${chunk.joinToString(",")})", null, null)?.use {
                    while (it.moveToNext()) present.add(it.getLong(0))
                } ?: continue
                chunk.filter { it !in present }.forEach { db.delete("f", "id=?", arrayOf(it.toString())) }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------------------------------------------------------------- ক্লাউডের সাথে মেলানো (আপলোড হয়েছে কিনা)
    private fun cloudKeys(maxAgeMs: Long = 5 * 60_000L): Set<String>? {
        val c = cloudCache
        if (c != null && System.currentTimeMillis() - cloudCacheAt < maxAgeMs) return c
        val all = TdManager.fetchAllFiles() ?: return c
        val s = HashSet<String>(all.size * 2)
        all.forEach { s.add(it.name + "\u0000" + it.size) }
        EncVault.items.value.forEach { s.add(it.name + "\u0000" + it.size) }
        cloudCache = s
        cloudCacheAt = System.currentTimeMillis()
        return s
    }

    private fun reconcile(maxAgeMs: Long = 5 * 60_000L) {
        val keys = cloudKeys(maxAgeMs) ?: return
        db.beginTransaction()
        try {
            val st = db.compileStatement("UPDATE f SET st=1 WHERE st IN (0,2) AND sname=? AND size=?")
            for (k in keys) {
                val i = k.indexOf('\u0000')
                st.bindString(1, TdManager.sanitize(k.substring(0, i)))
                st.bindLong(2, k.substring(i + 1).toLong())
                st.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        lastReconcile = System.currentTimeMillis()
    }

    /** কিউতে-থাকা কিন্তু আসলে কিছু চলছে না এমন রো আবার "আপলোড হয়নি" করা */
    private fun resetStale() {
        if (feedQueue.isEmpty() && !feeding.get() && TdManager.transfers.value.isEmpty() && UploadJournal.all().isEmpty()) {
            db.execSQL("UPDATE f SET st=0 WHERE st=2")
        }
    }

    // ---------------------------------------------------------------- অ্যাপ খোলা/রিফ্রেশ
    /** অ্যাপ সামনে এলে: ইনক্রিমেন্টাল স্ক্যান + গণনা + (সীমিত হারে) ক্লাউডের সাথে মিল */
    fun refresh(force: Boolean) {
        if (!inited) return
        dbExec.execute {
            busy.value = true
            try {
                scanIncremental()
                resetStale()
                refreshCounts()
                val ready = TdManager.auth.value == Auth.Ready
                if (ready && (force || System.currentTimeMillis() - lastReconcile > 20 * 60_000L)) {
                    reconcile(if (force) 0L else 5 * 60_000L)
                    refreshCounts()
                }
                if (System.currentTimeMillis() - lastPrune > 6 * 3600_000L) {
                    prune(); lastPrune = System.currentTimeMillis(); refreshCounts()
                }
            } catch (_: Exception) {
            } finally {
                busy.value = false
            }
        }
    }

    // ---------------------------------------------------------------- আপলোড সফল হলে TdManager/EncVault ডাকে
    fun onUploaded(sanitizedName: String) {
        if (!inited) return
        dbExec.execute {
            try {
                db.execSQL("UPDATE f SET st=1 WHERE st=2 AND sname=?", arrayOf(sanitizedName))
                refreshCounts()
            } catch (_: Exception) {
            }
        }
    }

    // ---------------------------------------------------------------- ফিডার (একসাথে অল্প ফাইল ঢোকানো)
    private fun vaultKeysReady(ctx: Context): Boolean {
        if (EncVault.keys != null) return true
        if (Security.paused) VaultSkip.load(ctx)?.let { EncVault.unlockWithKeys(it) }
        return EncVault.keys != null
    }

    private fun startFeeder() {
        if (!feeding.compareAndSet(false, true)) return
        feedExec.execute {
            try {
                while (true) {
                    val (id, tgt) = feedQueue.poll() ?: break
                    while (TdManager.transfers.value.size >= IN_FLIGHT_LIMIT) Thread.sleep(1000)
                    if (tgt == TARGET_VAULT && EncVault.keys == null) {
                        // ভল্ট লক হয়ে গেছে: বাকিগুলো আবার "আপলোড হয়নি"
                        db.execSQL("UPDATE f SET st=0 WHERE id=?", arrayOf(id))
                        while (true) { val r = feedQueue.poll() ?: break; db.execSQL("UPDATE f SET st=0 WHERE id=?", arrayOf(r.first)) }
                        TdManager.message.value = tr("Vault locked — remaining files wait for unlock", "ভল্ট লক — বাকি ফাইল আনলকের অপেক্ষায়")
                        break
                    }
                    db.execSQL("UPDATE f SET tries=tries+1 WHERE id=?", arrayOf(id))
                    val folder = cloudFolder(db.rawQuery("SELECT rel FROM f WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getString(0) else "" })
                    try {
                        if (tgt == TARGET_VAULT) {
                            val prev = EncVault.uploadFolder
                            EncVault.uploadFolder = folder
                            try { EncVault.upload(app.contentResolver, uriOf(id)) } finally { EncVault.uploadFolder = prev }
                        } else TdManager.upload(app.contentResolver, uriOf(id), folder)
                    } catch (_: Exception) {
                    }
                    Thread.sleep(120)
                }
            } finally {
                feeding.set(false)
                if (feedQueue.isNotEmpty()) startFeeder()
            }
        }
    }

    /** ম্যানুয়াল আপলোড (রিভিউ স্ক্রিন থেকে)। ভল্ট লক থাকলে শুরু হয় না। */
    fun uploadIds(ctx: Context, ids: List<Long>, tgt: String): Boolean {
        init(ctx)
        if (ids.isEmpty()) return false
        if (TdManager.auth.value != Auth.Ready) {
            TdManager.message.value = tr("Not ready yet, try again shortly", "এখনো প্রস্তুত নয়, একটু পরে চেষ্টা করুন")
            return false
        }
        if (tgt == TARGET_VAULT && !vaultKeysReady(app)) {
            TdManager.message.value = tr("Unlock the encrypted vault first", "আগে এনক্রিপ্টেড ভল্ট আনলক করুন")
            return false
        }
        dbExec.execute {
            db.beginTransaction()
            try {
                val st = db.compileStatement("UPDATE f SET st=2, tries=0 WHERE id=? AND st=0")
                ids.forEach { st.bindLong(1, it); st.executeUpdateDelete() }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            ids.forEach { feedQueue.add(it to tgt) }
            refreshCounts()
            startFeeder()
        }
        TdManager.message.value = tr("${ids.size} file(s) queued for upload", "${ids.size} টি ফাইল আপলোডের কিউতে")
        return true
    }

    // ---------------------------------------------------------------- ব্যাকগ্রাউন্ড কাজ (Job থেকে)
    fun runBackground(ctx: Context, shouldStop: () -> Boolean) {
        init(ctx)
        if (!running.compareAndSet(false, true)) { rerun = true; return }
        try {
            do {
                rerun = false
                if (!autoOn.value || !hasAccess(app)) return
                synchronized(this) { scanIncremental() }
                dbExec.submit(Runnable { resetStale() }).get()
                val cands = autoCandidates()
                if (cands.isEmpty()) { refreshCounts(); continue }

                TdManager.init(app)
                val t0 = System.currentTimeMillis()
                while (TdManager.auth.value != Auth.Ready && System.currentTimeMillis() - t0 < 90_000 && !shouldStop()) Thread.sleep(500)
                if (TdManager.auth.value != Auth.Ready) return
                val tgt = target.value
                if (tgt == TARGET_VAULT) {
                    while (EncVault.state.value == VState.Checking && System.currentTimeMillis() - t0 < 120_000 && !shouldStop()) Thread.sleep(500)
                    if (!vaultKeysReady(app)) { refreshCounts(); return }   // ভল্ট লক: আনলকের পর (অ্যাপ খুললে) আপলোড হবে
                }
                dbExec.submit(Runnable { reconcile(); refreshCounts() }).get()

                val ids = autoCandidates().map { it.id }
                if (ids.isNotEmpty()) {
                    dbExec.submit(Runnable {
                        db.beginTransaction()
                        try {
                            val st = db.compileStatement("UPDATE f SET st=2 WHERE id=? AND st=0")
                            ids.forEach { st.bindLong(1, it); st.executeUpdateDelete() }
                            db.setTransactionSuccessful()
                        } finally { db.endTransaction() }
                    }).get()
                    ids.forEach { feedQueue.add(it to tgt) }
                    startFeeder()
                }
                // আপলোড শেষ হওয়া পর্যন্ত (সর্বোচ্চ ~৯ মিনিট) কাজ জীবিত রাখা, যাতে প্রসেস মরে না যায়
                val w0 = System.currentTimeMillis()
                while (!shouldStop() && System.currentTimeMillis() - w0 < 9 * 60_000L) {
                    if (feedQueue.isEmpty() && !feeding.get() && TdManager.transfers.value.isEmpty() && UploadJournal.all().isEmpty()) break
                    Thread.sleep(1500)
                }
                dbExec.submit(Runnable { refreshCounts() }).get()
            } while (rerun && !shouldStop())
        } catch (_: Exception) {
        } finally {
            running.set(false)
        }
    }

    private fun autoCandidates(): List<AFile> {
        val sc = autoScope()
        val start = prefs.getLong("auto_start", 0L)
        val out = ArrayList<AFile>()
        db.rawQuery(
            "SELECT id,name,size,mtype,rel,added FROM f WHERE st=0 AND tries<$MAX_TRIES AND id>? AND ${sc.first} ORDER BY id LIMIT 300",
            (listOf(start.toString()) + sc.second).toTypedArray()
        ).use { while (it.moveToNext()) out.add(rowOf(it)) }
        return out
    }

    // ---------------------------------------------------------------- আপলোড-হওয়া ফাইল ফোন থেকে মোছা
    /** মোছার আগে সাইজ আবার মেলানো (ফাইল বদলে গেলে মোছা হয় না)। মোছা ফাইলের সংখ্যা ফেরত দেয়। */
    fun deleteFromPhone(ctx: Context, ids: List<Long>, onProgress: (Int) -> Unit = {}): Int {
        init(ctx)
        var deleted = 0
        val paths = ArrayList<String>()
        for ((i, id) in ids.withIndex()) {
            try {
                var path: String? = null
                var size = -1L
                app.contentResolver.query(uriOf(id), arrayOf("_data", "_size"), null, null, null)?.use {
                    if (it.moveToFirst()) { path = it.getString(0); size = it.getLong(1) }
                }
                val rowSize = db.rawQuery("SELECT size FROM f WHERE id=? AND st=1", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getLong(0) else -1L }
                if (rowSize < 0) continue
                if (path == null && size < 0) {            // ফাইল আগেই নেই
                    db.delete("f", "id=?", arrayOf(id.toString())); continue
                }
                if (size != rowSize) continue                // বদলে গেছে: মুছবো না
                var ok = false
                val p = path
                if (p != null) {
                    val f = File(p)
                    ok = !f.exists() || f.delete()
                    if (ok) paths.add(p)
                }
                if (!ok) ok = try { app.contentResolver.delete(uriOf(id), null, null) > 0 } catch (_: Exception) { false }
                if (ok) { db.delete("f", "id=?", arrayOf(id.toString())); deleted++ }
            } catch (_: Exception) {
            }
            if (i % 20 == 0) onProgress(i)
        }
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(app, paths.toTypedArray(), null, null)
        refreshCounts()
        return deleted
    }
}

/** মিডিয়া বদলালে সিস্টেম এই সার্ভিস জাগায় (অ্যাপ বন্ধ থাকলেও) */
class AutoUploadJob : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(p: JobParameters): Boolean {
        AutoUpload.init(applicationContext)
        if (!AutoUpload.autoOn.value) return false
        stopped = false
        AutoUpload.rearm(applicationContext, p.jobId)
        Thread {
            try {
                AutoUpload.runBackground(applicationContext) { stopped }
            } finally {
                jobFinished(p, false)
            }
        }.start()
        return true
    }

    override fun onStopJob(p: JobParameters): Boolean {
        stopped = true
        return false
    }
}

/** রিবুটের পর ট্রিগার আবার বসানো */
class AutoUploadBoot : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        AutoUpload.init(ctx.applicationContext)
        if (AutoUpload.autoOn.value) AutoUpload.ensureScheduled(ctx.applicationContext)
    }
}
