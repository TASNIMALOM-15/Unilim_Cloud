package com.unofficial.unlimcloud

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** ভল্টের সেগমেন্ট-মেসেজের রেফারেন্স */
class SegRef(val msgId: Long, val fileId: Int, val size: Long)

/** একটি ছবির হালকা তথ্য: তোলার সময়, মাপ, গড় রঙ, ঝাপসা প্রিভিউ, EXIF */
class PEntry(val taken: Long, val w: Int, val h: Int, val color: Int, val blur: ByteArray?, val exif: JSONObject?)

/**
 * ভল্টের ছবির জন্য সেগমেন্ট ব্যবস্থা (সবকিছু এনক্রিপ্টেড; ফোনে ডিস্কেও এনক্রিপ্টেড থাকে):
 *  - আপলোড: প্রতিটি ছবির প্রিভিউ-তথ্য জমে; ব্যাচ শেষে (বা ১০০টি হলে) দুটি মেসেজ যায়:
 *      idx = সবার blur/রঙ/তারিখ/মাপ/EXIF (ছোট),  img = সবার low-res ছবি।
 *  - পড়া: লগইনের পর idx আগে নামে (গ্রিড সাথে সাথে রঙিন), img পরে ব্যাকগ্রাউন্ডে (সেটিংস অনুযায়ী শুধু WiFi-তে) ফোনে জমে।
 */
object PhotoStore {
    private const val SEG_MARK = "🔐UCG1 "
    private const val BATCH = 100

    private lateinit var ctx: Context
    private lateinit var root: File
    private lateinit var idxDir: File
    private lateinit var lowDir: File
    private lateinit var pendDir: File
    private lateinit var prefs: SharedPreferences
    @Volatile private var inited = false

    private val entries = ConcurrentHashMap<Long, PEntry>()
    private val lowIds = ConcurrentHashMap.newKeySet<Long>()
    private val imgDone = ConcurrentHashMap.newKeySet<Long>()
    private val inFlight = ConcurrentHashMap.newKeySet<Long>()
    private val lowBytes = AtomicLong(0)

    /** ইনডেক্স/ক্যাশ বদলালে বাড়ে (থ্রটলড) — UI এটা দেখে নতুন করে আঁকে */
    val tick = MutableStateFlow(0)

    private val main = Handler(Looper.getMainLooper())
    private val flushExec = Executors.newSingleThreadExecutor()
    private val ingestExec = Executors.newSingleThreadExecutor()
    private val ingesting = AtomicBoolean(false)
    private val bumpPending = AtomicBoolean(false)
    @Volatile private var loadedFor: VaultCrypto.Keys? = null
    @Volatile private var pendIdx: List<SegRef> = emptyList()
    @Volatile private var pendImg: List<SegRef> = emptyList()

    private val bmpCache = object : LruCache<String, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()
    ) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4 / 1024
    }
    private val blurCache = object : LruCache<Long, ImageBitmap>(4 * 1024) {
        override fun sizeOf(key: Long, value: ImageBitmap): Int = value.width * value.height * 4 / 1024 + 1
    }

    fun init(context: Context) {
        if (inited) return
        ctx = context.applicationContext
        root = File(ctx.filesDir, "pseg")
        idxDir = File(root, "idx").apply { mkdirs() }
        lowDir = File(root, "low").apply { mkdirs() }
        pendDir = File(root, "pending").apply { mkdirs() }
        prefs = ctx.getSharedPreferences("unlim_pseg", Context.MODE_PRIVATE)
        prefs.getStringSet("img_done", emptySet())?.forEach { s -> s.toLongOrNull()?.let { imgDone.add(it) } }
        inited = true
    }

    // ------------------------------------------------------------ পড়ার API (UI)

    fun entry(id: Long): PEntry? = entries[id]
    fun hasLow(id: Long): Boolean = lowIds.contains(id)

    fun peekLow(id: Long, maxPx: Int): ImageBitmap? = bmpCache.get("$id:$maxPx")

    /** low-res ছবি ডিক্রিপ্ট করে (শুধু মেমরিতে) maxPx-এর কাছাকাছি মাপে ডিকোড */
    suspend fun lowBitmap(id: Long, maxPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "$id:$maxPx"
        bmpCache.get(key)?.let { return@withContext it }
        if (!inited || !lowIds.contains(id)) return@withContext null
        val k = EncVault.keys ?: return@withContext null
        val bytes = decryptFile(k, File(lowDir, "$id.ucv")) ?: return@withContext null
        val bmp = decodeSampled(bytes, maxPx)?.asImageBitmap() ?: return@withContext null
        bmpCache.put(key, bmp)
        bmp
    }

    fun blurBitmap(id: Long): ImageBitmap? {
        blurCache.get(id)?.let { return it }
        val b = entries[id]?.blur ?: return null
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() ?: return null
        blurCache.put(id, bmp)
        return bmp
    }

    fun isOnWifi(): Boolean {
        if (!inited) return false
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return cm.activeNetwork != null && !cm.isActiveNetworkMetered
    }

    /** ফাইলের নাম থেকে তোলার সময় (যেমন 20261210_165035); না পেলে 0 */
    private val CAMERA_NAME = Regex("(20\\d{6})[_-](\\d{6})")
    fun fromName(name: String): Long {
        val x = CAMERA_NAME.find(name) ?: return 0L
        return try {
            SimpleDateFormat("yyyyMMddHHmmss", Locale.US).parse(x.groupValues[1] + x.groupValues[2])!!.time
        } catch (e: Exception) {
            0L
        }
    }

    // ------------------------------------------------------------ লাইফসাইকেল

    fun ensureLoaded(k: VaultCrypto.Keys) {
        if (!inited) return
        synchronized(this) {
            if (loadedFor === k) return
            loadedFor = k
        }
        ingestExec.execute {
            try {
                idxDir.listFiles()?.forEach { mergeIdx(k, it) }
                pendDir.listFiles()?.forEach { f ->
                    val id = f.name.removeSuffix(".ucv").toLongOrNull() ?: return@forEach
                    val plain = decryptFile(k, f) ?: return@forEach
                    entryFrom(unzip(plain))?.let { entries.putIfAbsent(id, it) }
                }
                var total = 0L
                lowDir.listFiles()?.forEach { f ->
                    f.name.removeSuffix(".ucv").toLongOrNull()?.let { lowIds.add(it); total += f.length() }
                }
                lowBytes.set(total)
            } catch (_: Throwable) {
            }
            bump()
            scheduleFlush(5_000)
        }
    }

    /** ভল্ট লক হলে মেমরি থেকে সব সরে যায় (ডিস্কে শুধু এনক্রিপ্টেড কপি থাকে) */
    fun onLock() {
        loadedFor = null
        entries.clear()
        lowIds.clear()
        bmpCache.evictAll()
        blurCache.evictAll()
        lowBytes.set(0)
        bump()
    }

    fun remove(ids: Set<Long>) {
        if (!inited) return
        ids.forEach { id ->
            entries.remove(id)
            blurCache.remove(id)
            if (lowIds.remove(id)) {
                val f = File(lowDir, "$id.ucv")
                lowBytes.addAndGet(-f.length())
                f.delete()
            }
            File(pendDir, "$id.ucv").delete()
        }
        bump()
    }

    /** আপলোড-ফোন ছাড়া অন্য ফোনের জন্য ক্যাশ খালি করা (low-res ফাইল) */
    fun clearLowCache() {
        if (!inited) return
        lowDir.listFiles()?.forEach { it.delete() }
        lowIds.clear()
        lowBytes.set(0)
        imgDone.clear()
        prefs.edit().remove("img_done").apply()
        bmpCache.evictAll()
        bump()
    }

    private fun bump() {
        if (bumpPending.getAndSet(true)) return
        main.postDelayed({
            bumpPending.set(false)
            tick.update { it + 1 }
        }, 400)
    }

    // ------------------------------------------------------------ আপলোড দিক

    /** MetaPipeline-এর তৈরি প্রিভিউ-ফাইল (.ucm) থেকে এন্ট্রি বানিয়ে জমা রাখে। ব্যাকগ্রাউন্ড থ্রেডে ডাকুন। */
    fun add(k: VaultCrypto.Keys, mainId: Long, built: File) {
        if (!inited) return
        val mem = unzip(built.readBytes())
        val e = entryFrom(mem) ?: return
        entries[mainId] = e
        mem["preview.jpg"]?.let { putLow(k, mainId, it) }
        // এনক্রিপ্টেড অবস্থায় জমা: সেগমেন্ট পাঠানো সফল না হওয়া পর্যন্ত থাকে (ক্র্যাশেও হারায় না)
        FileInputStream(built).use { input ->
            BufferedOutputStream(FileOutputStream(File(pendDir, "$mainId.ucv")), 1 shl 16).use { os ->
                VaultCrypto.encrypt(k, input, os, {}, { false })
            }
        }
        bump()
        if ((pendDir.list()?.size ?: 0) >= BATCH) main.post { flushExec.execute { flushNow() } }
        else scheduleFlush(20_000)
    }

    private val flushRunnable = Runnable { flushExec.execute { flushNow() } }

    private fun scheduleFlush(delayMs: Long) {
        main.removeCallbacks(flushRunnable)
        main.postDelayed(flushRunnable, delayMs)
    }

    private fun flushNow() {
        val k = EncVault.keys ?: return
        while (true) {
            val files = (pendDir.listFiles() ?: emptyArray())
                .filter { f -> f.name.removeSuffix(".ucv").toLongOrNull()?.let { it !in inFlight } == true }
                .sortedBy { it.lastModified() }
                .take(BATCH)
            if (files.isEmpty()) return

            val ids = ArrayList<Long>()
            val arr = JSONArray()
            val imgBytes = ByteArrayOutputStream()
            ZipOutputStream(imgBytes).use { z ->
                z.setLevel(Deflater.NO_COMPRESSION)
                for (f in files) {
                    val id = f.name.removeSuffix(".ucv").toLongOrNull() ?: continue
                    val plain = decryptFile(k, f)
                    val mem = plain?.let { unzip(it) }
                    val e = mem?.let { entryFrom(it) }
                    if (mem == null || e == null) {
                        f.delete()
                        continue
                    }
                    arr.put(toJson(id, e))
                    mem["preview.jpg"]?.let {
                        z.putNextEntry(ZipEntry("$id.jpg"))
                        z.write(it)
                        z.closeEntry()
                    }
                    ids.add(id)
                }
            }
            if (ids.isEmpty()) continue
            inFlight.addAll(ids)

            val idxBytes = zipOf("idx.json" to JSONObject().put("v", 1).put("e", arr).toString().toByteArray(Charsets.UTF_8))
            val tmp = File(ctx.cacheDir, "vault_up/seg_${System.nanoTime()}").apply { mkdirs() }
            val fi = File(tmp, rnd() + ".ucv")
            val fp = File(tmp, rnd() + ".ucv")
            try {
                encryptBytes(k, idxBytes, fi)
                encryptBytes(k, imgBytes.toByteArray(), fp)
            } catch (e: Exception) {
                ids.forEach { inFlight.remove(it) }
                tmp.deleteRecursively()
                scheduleFlush(60_000)
                return
            }

            val left = AtomicInteger(2)
            val idxId = AtomicLong(0)
            val imgId = AtomicLong(0)
            val finish = {
                if (left.decrementAndGet() == 0) {
                    if (idxId.get() != 0L) {
                        try { fi.copyTo(File(idxDir, "${idxId.get()}.ucv"), true) } catch (_: Exception) {}
                    }
                    if (imgId.get() != 0L) markImgDone(imgId.get())
                    val ok = idxId.get() != 0L && imgId.get() != 0L
                    if (ok) ids.forEach { File(pendDir, "$it.ucv").delete() }
                    ids.forEach { inFlight.remove(it) }
                    tmp.deleteRecursively()
                    if (!ok) scheduleFlush(60_000)
                }
            }
            EncVault.sendSegment(fi, EncVault.segCaption(k, "i", ids.size)) { id -> if (id != null) idxId.set(id); finish() }
            EncVault.sendSegment(fp, EncVault.segCaption(k, "p", ids.size)) { id -> if (id != null) imgId.set(id); finish() }
            try { Thread.sleep(1500) } catch (_: InterruptedException) { return }
        }
    }

    // ------------------------------------------------------------ নামানোর দিক

    /** ভল্ট তালিকা লোডের সময় পাওয়া সেগমেন্টগুলো জানানো হয় */
    fun sync(idx: List<SegRef>, img: List<SegRef>) {
        if (!inited) return
        pendIdx = idx.filter { !File(idxDir, "${it.msgId}.ucv").exists() }
        pendImg = img.filter { it.msgId !in imgDone }.sortedByDescending { it.msgId }
        kick()
    }

    fun kick() {
        if (!inited || (pendIdx.isEmpty() && pendImg.isEmpty())) return
        if (!ingesting.compareAndSet(false, true)) return
        ingestExec.execute {
            try { ingest() } catch (_: Throwable) {} finally { ingesting.set(false) }
        }
    }

    private fun prefetchAllowed(): Boolean = !MediaPrepSettings.prefetchWifiOnly.value || isOnWifi()

    private fun ingest() {
        val k = EncVault.keys ?: return
        for (r in pendIdx) {
            if (EncVault.keys !== k) return
            val p = EncVault.downloadCipher(r.fileId, 60_000L) ?: continue
            val dst = File(idxDir, "${r.msgId}.ucv")
            try { File(p).copyTo(dst, true) } catch (_: Exception) { continue }
            mergeIdx(k, dst)
            TdManager.send(TdApi.DeleteFile().apply { fileId = r.fileId })
            bump()
        }
        for (r in pendImg) {
            if (EncVault.keys !== k) return
            if (!prefetchAllowed()) return
            if (lowBytes.get() >= MediaPrepSettings.lowresBudgetMb.value * 1024L * 1024L) return
            val p = EncVault.downloadCipher(r.fileId, 120_000L) ?: continue
            val plain = decryptFile(k, File(p)) ?: continue
            ZipInputStream(ByteArrayInputStream(plain)).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val id = e.name.removeSuffix(".jpg").toLongOrNull()
                    val bytes = z.readBytes()
                    if (id != null && !lowIds.contains(id)) putLow(k, id, bytes)
                    e = z.nextEntry
                }
            }
            markImgDone(r.msgId)
            TdManager.send(TdApi.DeleteFile().apply { fileId = r.fileId })
            bump()
        }
    }

    private fun markImgDone(id: Long) {
        imgDone.add(id)
        prefs.edit().putStringSet("img_done", imgDone.map { it.toString() }.toSet()).apply()
    }

    private fun mergeIdx(k: VaultCrypto.Keys, f: File) {
        try {
            val plain = decryptFile(k, f) ?: return
            val json = unzip(plain)["idx.json"] ?: return
            val arr = JSONObject(String(json, Charsets.UTF_8)).getJSONArray("e")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optLong("i", 0L)
                if (id == 0L) continue
                val blur = o.optString("b", "").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) }
                entries[id] = PEntry(o.optLong("t", 0L), o.optInt("w"), o.optInt("h"), o.optInt("c"), blur, o.optJSONObject("x"))
            }
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------ সাহায্যকারী

    private fun putLow(k: VaultCrypto.Keys, id: Long, bytes: ByteArray) {
        val f = File(lowDir, "$id.ucv")
        val old = if (f.exists()) f.length() else 0L
        encryptBytes(k, bytes, f)
        lowBytes.addAndGet(f.length() - old)
        lowIds.add(id)
        bump()
    }

    private fun entryFrom(mem: Map<String, ByteArray>): PEntry? {
        val meta = try { JSONObject(String(mem["meta.json"] ?: return null, Charsets.UTF_8)) } catch (e: Exception) { return null }
        var taken = meta.optLong("taken", 0L)
        if (taken <= 0L) taken = fromName(meta.optString("name"))
        if (taken <= 0L) taken = meta.optLong("mtime", 0L)
        val blur = mem["blur.jpg"]
        var color = 0
        if (blur != null) {
            try {
                BitmapFactory.decodeByteArray(blur, 0, blur.size)?.let {
                    color = Bitmap.createScaledBitmap(it, 1, 1, true).getPixel(0, 0)
                }
            } catch (_: Throwable) {
            }
        }
        return PEntry(taken, meta.optInt("width"), meta.optInt("height"), color, blur, meta.optJSONObject("exif"))
    }

    private fun toJson(id: Long, e: PEntry): JSONObject = JSONObject()
        .put("i", id).put("t", e.taken).put("w", e.w).put("h", e.h).put("c", e.color)
        .apply {
            e.blur?.let { put("b", Base64.encodeToString(it, Base64.NO_WRAP)) }
            e.exif?.let { put("x", it) }
        }

    private fun rnd() = VaultCrypto.randomBytes(8).joinToString("") { "%02x".format(it) }

    private fun decryptFile(k: VaultCrypto.Keys, f: File): ByteArray? = try {
        val bos = ByteArrayOutputStream()
        VaultCrypto.decrypt(k, f.absolutePath, bos)
        bos.toByteArray()
    } catch (e: Exception) {
        null
    }

    private fun encryptBytes(k: VaultCrypto.Keys, bytes: ByteArray, out: File) {
        BufferedOutputStream(FileOutputStream(out), 1 shl 16).use { os ->
            VaultCrypto.encrypt(k, ByteArrayInputStream(bytes), os, {}, { false })
        }
    }

    private fun unzip(b: ByteArray): Map<String, ByteArray> {
        val m = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(b)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory) m[e.name] = z.readBytes()
                e = z.nextEntry
            }
        }
        return m
    }

    private fun zipOf(vararg items: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((n, b) in items) {
                z.putNextEntry(ZipEntry(n))
                z.write(b)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun decodeSampled(bytes: ByteArray, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= maxPx) s *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
    }
}
