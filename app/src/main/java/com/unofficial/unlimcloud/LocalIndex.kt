package com.unofficial.unlimcloud

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

/** ফাইলের ক্যাটাগরি (এক্সটেনশন দেখে নির্ধারিত) */
enum class Cat(private val en: String, private val bn: String, val exts: Set<String>) {
    PHOTOS("Photos", "ছবি", setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")),
    VIDEOS("Videos", "ভিডিও", setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv")),
    MUSIC("Music", "গান", setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "amr")),
    DOCS("Documents", "ডকুমেন্ট", setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "csv", "epub", "md")),
    APPS("Apps", "অ্যাপ", setOf("apk", "xapk", "apks", "apkm")),
    ZIP("Zip", "জিপ", setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")),
    OTHER("Other", "অন্যান্য", emptySet());

    val label: String get() = tr(en, bn)

    companion object {
        fun of(name: String): Cat {
            val e = name.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { e in it.exts } ?: OTHER
        }
    }
}

/** একটি ফাইলের লোকাল রেকর্ড: টেলিগ্রাম থেকে পাওয়া তথ্য + ব্যবহারকারীর নিজস্ব চিহ্ন */
data class Meta(
    val id: Long,                    // টেলিগ্রাম মেসেজ আইডি
    val name: String,
    val size: Long,
    val date: Int,
    val cat: Cat,
    val reaction: Int = 0,           // 1 = Like, -1 = Dislike, 0 = কিছু না
    val viewed: Long = 0L,           // সর্বশেষ দেখার সময় (০ = কখনো না)
    val locked: Boolean = false,     // ছবির Lock সেকশন
    val album: String = "",
    val folder: String = "",         // ভল্টের ফোল্ডার ("" = রুট)
    val playlists: Set<String> = emptySet()
)

data class CatStat(val count: Int = 0, val bytes: Long = 0L)

/**
 * লোকাল ইনডেক্স: ভল্ট আনলক হলে ফাইলের তালিকা থেকে নিজে নিজে তৈরি/আপডেট হয়।
 * আনলকের আগেও Home/More-এর হিসাব দেখানো যায়। Room ছাড়া (বিল্ড দ্রুত রাখতে) JSON-এ সংরক্ষিত।
 */
object LocalIndex {
    private const val KEY = "idx"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefs: android.content.SharedPreferences? = null

    val map = MutableStateFlow<Map<Long, Meta>>(emptyMap())
    val stats = MutableStateFlow<Map<Cat, CatStat>>(emptyMap())

    /** খালি ফোল্ডারও যেন থাকে: ফোল্ডার আসলে ফাইলের মেটায় থাকে, তাই খালি নামগুলো এখানে */
    val extraFolders = MutableStateFlow<Set<String>>(emptySet())
    fun addFolder(n: String) {
        val v = n.trim(); if (v.isEmpty()) return
        extraFolders.value = extraFolders.value + v
        prefs?.edit()?.putStringSet("xf", extraFolders.value)?.apply()
    }
    fun removeFolder(n: String) {
        extraFolders.value = extraFolders.value - n
        prefs?.edit()?.putStringSet("xf", extraFolders.value)?.apply()
    }

    fun init(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.getSharedPreferences("local_index", Context.MODE_PRIVATE)
        db = Db(ctx)
        extraFolders.value = prefs!!.getStringSet("xf", emptySet())?.toSet() ?: emptySet()
        load()
        scope.launch { EncVault.items.collect { upsert(it) } }
    }

    // ---------- আপডেট
    private fun upsert(list: List<CloudFile>) {
        if (list.isEmpty()) return
        val cur = HashMap(map.value)
        for (f in list) {
            val old = cur[f.messageId]
            cur[f.messageId] = old?.copy(name = f.name, size = f.size, date = f.date, cat = Cat.of(f.name), folder = f.folder)
                ?: Meta(f.messageId, f.name, f.size, f.date, Cat.of(f.name), folder = f.folder)
        }
        commit(cur)
    }

    /** পূর্ণ রিলোড শেষে: তালিকায় নেই এমন রেকর্ড বাদ */
    fun prune(keep: Set<Long>) = commit(map.value.filterKeys { it in keep })

    fun remove(ids: Set<Long>) = commit(map.value.filterKeys { it !in ids })

    private fun edit(id: Long, f: (Meta) -> Meta) {
        val m = map.value[id] ?: return
        commit(map.value + (id to f(m)))
    }

    fun setReaction(id: Long, r: Int) = edit(id) { it.copy(reaction = r) }
    fun markViewed(id: Long) = edit(id) { it.copy(viewed = System.currentTimeMillis()) }
    fun setLocked(id: Long, v: Boolean) = edit(id) { it.copy(locked = v) }
    fun setAlbum(id: Long, a: String) = edit(id) { it.copy(album = a) }
    fun togglePlaylist(id: Long, name: String) =
        edit(id) { it.copy(playlists = if (name in it.playlists) it.playlists - name else it.playlists + name) }

    // ---------- প্রশ্ন (Home/ক্যাটাগরি স্ক্রিনের জন্য)
    fun inCat(cat: Cat): List<Meta> = map.value.values.filter { it.cat == cat }
    fun recent(n: Int = 20): List<Meta> = map.value.values.sortedByDescending { it.date }.take(n)
    fun recentlyViewed(n: Int = 20): List<Meta> =
        map.value.values.filter { it.viewed > 0 }.sortedByDescending { it.viewed }.take(n)
    fun liked(cat: Cat): List<Meta> = inCat(cat).filter { it.reaction == 1 }
    fun disliked(cat: Cat): List<Meta> = inCat(cat).filter { it.reaction == -1 }
    fun playlist(name: String): List<Meta> = map.value.values.filter { name in it.playlists }
    fun playlistNames(): List<String> = map.value.values.flatMap { it.playlists }.distinct().sorted()
    fun albums(): List<String> = map.value.values.map { it.album }.filter { it.isNotEmpty() }.distinct().sorted()
    fun inFolder(folder: String): List<Meta> = map.value.values.filter { it.folder == folder }
    fun folders(): List<String> = map.value.values.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted()
    fun totalBytes(): Long = stats.value.values.sumOf { it.bytes }

    // ---------- সংরক্ষণ (SQLite: বড় তালিকায়ও দ্রুত, শুধু বদলানো সারি লেখা হয়)
    @Synchronized
    private fun commit(m: Map<Long, Meta>) {
        val old = map.value
        map.value = m
        stats.value = m.values.groupBy { it.cat }.mapValues { (_, v) -> CatStat(v.size, v.sumOf { it.size }) }
        persist(old, m)
    }

    private class Db(ctx: Context) : SQLiteOpenHelper(ctx, "local_index.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE files(id INTEGER PRIMARY KEY, name TEXT, size INTEGER, date INTEGER, " +
                    "react INTEGER, viewed INTEGER, locked INTEGER, album TEXT, folder TEXT, playlists TEXT)"
            )
        }
        override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}
    }

    private var db: Db? = null

    private fun cv(x: Meta) = ContentValues().apply {
        put("id", x.id); put("name", x.name); put("size", x.size); put("date", x.date)
        put("react", x.reaction); put("viewed", x.viewed); put("locked", if (x.locked) 1 else 0)
        put("album", x.album); put("folder", x.folder)
        put("playlists", JSONArray(x.playlists.toList()).toString())
    }

    private fun persist(old: Map<Long, Meta>, now: Map<Long, Meta>) {
        val h = db ?: return
        scope.launch {
            try {
                val w = h.writableDatabase
                w.beginTransaction()
                try {
                    for (id in old.keys) if (id !in now) w.delete("files", "id=?", arrayOf(id.toString()))
                    for ((id, v) in now) if (old[id] != v) w.insertWithOnConflict("files", null, cv(v), SQLiteDatabase.CONFLICT_REPLACE)
                    w.setTransactionSuccessful()
                } finally { w.endTransaction() }
            } catch (_: Exception) { }
        }
    }

    private fun load() {
        try {
            val out = HashMap<Long, Meta>()
            db!!.readableDatabase.rawQuery(
                "SELECT id,name,size,date,react,viewed,locked,album,folder,playlists FROM files", null
            ).use { c ->
                while (c.moveToNext()) {
                    val pl = HashSet<String>()
                    try { JSONArray(c.getString(9)).let { a -> for (j in 0 until a.length()) pl.add(a.getString(j)) } } catch (_: Exception) { }
                    val name = c.getString(1)
                    out[c.getLong(0)] = Meta(
                        c.getLong(0), name, c.getLong(2), c.getInt(3), Cat.of(name),
                        c.getInt(4), c.getLong(5), c.getInt(6) == 1, c.getString(7) ?: "", c.getString(8) ?: "", pl
                    )
                }
            }
            if (out.isEmpty()) migrateOld(out)
            map.value = out
            stats.value = out.values.groupBy { it.cat }.mapValues { (_, v) -> CatStat(v.size, v.sumOf { it.size }) }
        } catch (_: Exception) { }
    }

    /** পুরনো SharedPreferences ইনডেক্স থাকলে একবার SQLite-এ তুলে আনা */
    private fun migrateOld(out: HashMap<Long, Meta>) {
        val p = prefs ?: return
        val raw = p.getString(KEY, null) ?: return
        try {
            val arr = JSONArray(raw)
            for (k in 0 until arr.length()) {
                val o = arr.getJSONObject(k)
                val pl = HashSet<String>()
                o.optJSONArray("p")?.let { for (j in 0 until it.length()) pl.add(it.getString(j)) }
                val name = o.getString("n")
                out[o.getLong("i")] = Meta(
                    o.getLong("i"), name, o.getLong("s"), o.getInt("d"), Cat.of(name),
                    o.optInt("r", 0), o.optLong("v", 0L), o.optBoolean("l", false), o.optString("a", ""), "", pl
                )
            }
            persist(emptyMap(), out)
            p.edit().remove(KEY).apply()
        } catch (_: Exception) { }
    }
}
