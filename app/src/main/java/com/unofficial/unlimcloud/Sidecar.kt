package com.unofficial.unlimcloud

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import java.util.zip.ZipFile

/** সাইডকারের ভেতরের ZIP থেকে পড়ার সুবিধা */
class SidecarData(
    private val path: String,
    val meta: JSONObject,
    /** এনক্রিপ্টেড ভল্টের সাইডকার: ডিক্রিপ্ট করা ZIP-এর ভেতরের সব ফাইল শুধু মেমরিতে (ডিস্কে প্লেইন কিছু লেখা হয় না) */
    private val mem: Map<String, ByteArray>? = null
) {

    val kind: String get() = meta.optString("kind", "other")

    fun bytes(entry: String): ByteArray? {
        if (mem != null) return mem[entry]
        return try {
            ZipFile(path).use { z ->
                val e = z.getEntry(entry)
                if (e == null) null else z.getInputStream(e).use { it.readBytes() }
            }
        } catch (e: Exception) {
            null
        }
    }

    fun bitmap(entry: String, opts: BitmapFactory.Options? = null): Bitmap? {
        val b = bytes(entry) ?: return null
        return BitmapFactory.decodeByteArray(b, 0, b.size, opts)
    }

    /** ZIP/APK-এর ভেতরের ফাইলের তালিকা */
    fun zipEntries(): List<ZEntry> {
        val b = bytes("entries.json") ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(String(b, Charsets.UTF_8))
            (0 until arr.length()).map { i ->
                val a = arr.getJSONArray(i)
                ZEntry(a.getString(0), a.optLong(1), a.optLong(2), a.optInt(3) == 1, a.optLong(4))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}

class ZEntry(val name: String, val size: Long, val packed: Long, val isDir: Boolean, val timeSec: Long)

/** ভিডিও seek-sheet থেকে নির্দিষ্ট সময়ের ছোট ফ্রেম বের করে (প্লেয়ারে স্ক্রাব করার সময় দেখানোর জন্য) */
class SeekSheet private constructor(
    private val data: SidecarData,
    val interval: Int,
    val tw: Int,
    val th: Int,
    private val cols: Int,
    private val perSheet: Int,
    val count: Int,
    private val files: List<String>
) {
    private val sheets = LruCache<Int, Bitmap>(3)

    fun tileAt(positionMs: Long): Bitmap? {
        if (count <= 0) return null
        val idx = (positionMs / 1000L / interval).toInt().coerceIn(0, count - 1)
        val sheetNo = idx / perSheet
        if (sheetNo >= files.size) return null
        var sheet = sheets.get(sheetNo)
        if (sheet == null) {
            val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            sheet = data.bitmap(files[sheetNo], o) ?: return null
            sheets.put(sheetNo, sheet)
        }
        val within = idx % perSheet
        val x = (within % cols) * tw
        val y = (within / cols) * th
        if (x + tw > sheet.width || y + th > sheet.height) return null
        return Bitmap.createBitmap(sheet, x, y, tw, th)
    }

    companion object {
        fun from(d: SidecarData?): SeekSheet? {
            val s = d?.meta?.optJSONObject("sheet") ?: return null
            val arr = s.optJSONArray("files") ?: return null
            val files = (0 until arr.length()).map { arr.getString(it) }
            if (files.isEmpty()) return null
            return SeekSheet(
                d, s.optInt("interval", 8), s.optInt("tw", 160), s.optInt("th", 90),
                s.optInt("cols", 10), s.optInt("perSheet", 100), s.optInt("count", 0), files
            )
        }
    }
}

/** সাইডকার নামিয়ে (ছোট ফাইল) খুলে দেয়। ব্যাকগ্রাউন্ড থ্রেড থেকে ডাকুন। */
object SidecarStore {
    private val cache = LruCache<Long, SidecarData>(16)
    private val encCache = LruCache<Long, SidecarData>(6)   // ভল্টের মেসেজ আইডি আলাদা চ্যাটের, তাই আলাদা ক্যাশ

    fun clearEnc() = encCache.evictAll()

    fun load(mainMessageId: Long, enc: Boolean = false): SidecarData? {
        if (mainMessageId == 0L) return null
        if (enc) {
            encCache.get(mainMessageId)?.let { return it }
            val d = EncVault.loadSidecar(mainMessageId) ?: return null
            encCache.put(mainMessageId, d)
            return d
        }
        cache.get(mainMessageId)?.let { return it }
        val ref = TdManager.sidecarRef(mainMessageId) ?: return null
        val f = TdManager.callBlocking(
            TdApi.DownloadFile().apply {
                fileId = ref.fileId
                priority = 32
                offset = 0
                limit = 0
                synchronous = true
            },
            90_000L
        ) as? TdApi.File ?: return null
        if (!f.local.isDownloadingCompleted || f.local.path.isEmpty()) return null
        return try {
            val meta = ZipFile(f.local.path).use { z ->
                val e = z.getEntry("meta.json") ?: return null
                JSONObject(String(z.getInputStream(e).use { it.readBytes() }, Charsets.UTF_8))
            }
            SidecarData(f.local.path, meta).also { cache.put(mainMessageId, it) }
        } catch (e: Exception) {
            null
        }
    }
}
