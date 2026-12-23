package com.unofficial.unlimcloud

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

enum class PrepKind { PHOTO, VIDEO, AUDIO, APK, ARCHIVE, PDF, TEXT, OTHER }

/** কপির ধাপে পাওয়া তথ্য: দ্রুত থাম্বনেইল, SHA-256, faststart হয়েছে কি না */
class PrepInfo(
    val thumb: File?,
    val thumbW: Int,
    val thumbH: Int,
    val sha256: String?,
    val faststart: Boolean
)

class QuickResult(val thumb: File, val w: Int, val h: Int)

/** ছবি-সংক্রান্ত ছোট হেল্পার */
internal object Img {
    fun decodeSampled(path: String, maxSide: Int): Bitmap? {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, b)
        if (b.outWidth <= 0 || b.outHeight <= 0) return null
        var s = 1
        while (max(b.outWidth, b.outHeight) / (s * 2) >= maxSide) s *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = s }
        return BitmapFactory.decodeFile(path, o)
    }

    fun bounds(path: String): IntArray? {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, b)
        return if (b.outWidth > 0 && b.outHeight > 0) intArrayOf(b.outWidth, b.outHeight) else null
    }

    fun exifRotation(path: String): Int = try {
        when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) {
        0
    }

    fun rotate(b: Bitmap, deg: Int): Bitmap {
        if (deg == 0) return b
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    fun fitMax(b: Bitmap, maxSide: Int): Bitmap {
        val longest = max(b.width, b.height)
        if (longest <= maxSide) return b
        val f = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            b, max(1, (b.width * f).toInt()), max(1, (b.height * f).toInt()), true
        )
    }

    /** JPEG-এ স্বচ্ছতা চলে না, তাই সাদা জমিনে বসানো হয় */
    fun flatten(b: Bitmap): Bitmap {
        if (!b.hasAlpha()) return b
        val o = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(o)
        c.drawColor(Color.WHITE)
        c.drawBitmap(b, 0f, 0f, null)
        return o
    }

    fun jpegBytes(b: Bitmap, quality: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        flatten(b).compress(Bitmap.CompressFormat.JPEG, quality, bos)
        return bos.toByteArray()
    }

    fun pngBytes(b: Bitmap): ByteArray {
        val bos = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return bos.toByteArray()
    }

    fun saveJpeg(b: Bitmap, f: File, quality: Int) {
        FileOutputStream(f).use { flatten(b).compress(Bitmap.CompressFormat.JPEG, quality, it) }
    }
}

/**
 * আপলোডের সময় প্রিভিউ বানানোর কাজ দুই ধাপে:
 *  - quick(): কপির ঠিক পরে, ১ সেকেন্ডেরও কম। নেটিভ থাম্বনেইল (তালিকা/গ্রিডের জন্য) বানায়, যাতে আপলোড দেরি না হয়।
 *  - buildSidecar(): আপলোড চলার সময় ব্যাকগ্রাউন্ডে। ভারী কাজ (seek-sheet, প্রিভিউ, APK/ZIP তথ্য)।
 */
object MediaPrep {
    private var ctx: Context? = null

    fun init(c: Context) {
        ctx = c.applicationContext
    }

    private val PHOTO = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    private val VIDEO = setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp", "ts", "mts", "m2ts", "avi")
    private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "amr")
    private val ARCHIVE = setOf("zip", "jar", "cbz", "epub", "apks", "xapk", "apkm")
    private val TEXT = setOf(
        "txt", "md", "json", "csv", "log", "xml", "html", "css", "js", "kt", "java", "py",
        "c", "cpp", "h", "yml", "yaml", "ini", "conf", "sh", "sql"
    )
    private val MP4_FAMILY = setOf("mp4", "m4v", "mov", "3gp")

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    fun isMp4Family(name: String) = ext(name) in MP4_FAMILY

    fun kindOf(name: String): PrepKind {
        val e = ext(name)
        return when {
            e == "apk" -> PrepKind.APK
            e == "pdf" -> PrepKind.PDF
            e in PHOTO -> PrepKind.PHOTO
            e in VIDEO -> PrepKind.VIDEO
            e in AUDIO -> PrepKind.AUDIO
            e in ARCHIVE -> PrepKind.ARCHIVE
            e in TEXT -> PrepKind.TEXT
            else -> PrepKind.OTHER
        }
    }

    // ============================================================ ধাপ ১: দ্রুত থাম্বনেইল

    fun quick(file: File, name: String, metaDir: File): QuickResult? {
        try {
            metaDir.mkdirs()
            val path = file.absolutePath
            val bmp: Bitmap = when (kindOf(name)) {
                PrepKind.PHOTO ->
                    Img.decodeSampled(path, 960)?.let { Img.rotate(it, Img.exifRotation(path)) }
                PrepKind.VIDEO -> videoFrame(path, null)
                PrepKind.AUDIO -> audioCover(path)
                PrepKind.APK -> apkInfo(path, 256)?.icon
                PrepKind.PDF -> pdfPage(path, 960)
                else -> null
            } ?: return null
            val small = Img.fitMax(bmp, 960)
            val out = File(metaDir, "thumb.jpg")
            // টেলিগ্রামের থাম্বনেইল সীমা ~২০০KB: সর্বোচ্চ কোয়ালিটি দিয়ে শুরু, বড় হলে ধাপে কমানো
            var q = 92
            var bytes = Img.jpegBytes(small, q)
            while (bytes.size > 190_000 && q > 60) { q -= 8; bytes = Img.jpegBytes(small, q) }
            out.writeBytes(bytes)
            return QuickResult(out, small.width, small.height)
        } catch (e: Throwable) {
            return null
        }
    }

    // ============================================================ ধাপ ২: ভারী কাজ (সাইডকার)

    /** `.ucm` (ভেতরে ZIP) ফাইল বানায়। ব্যর্থ বা বাতিল হলে null। */
    fun buildSidecar(job: MetaJob): File? {
        val kind = kindOf(job.name)
        val meta = JSONObject()
            .put("v", 1)
            .put("kind", kind.name.lowercase())
            .put("name", job.name)
            .put("size", job.file.length())
            .put("mtime", job.file.lastModified())
        job.prep?.sha256?.let { meta.put("sha256", it) }
        job.prep?.let { meta.put("faststart", it.faststart) }
        val entries = LinkedHashMap<String, ByteArray>()
        val path = job.file.absolutePath

        try {
            when (kind) {
                PrepKind.PHOTO -> deepPhoto(path, meta, entries)
                PrepKind.VIDEO -> deepVideo(job, meta, entries)
                PrepKind.AUDIO -> deepAudio(path, meta, entries)
                PrepKind.APK -> {
                    deepApk(path, meta, entries)
                    deepZip(job.file, meta, entries)
                }
                PrepKind.ARCHIVE -> deepZip(job.file, meta, entries)
                PrepKind.PDF -> deepPdf(path, meta, entries)
                PrepKind.TEXT -> deepText(job.file, meta)
                PrepKind.OTHER -> {}
            }
        } catch (e: Throwable) {
            // যতটুকু তৈরি হয়েছে ততটুকুই পাঠানো হবে
        }
        if (job.cancelled) return null

        val dir = File(job.dir, "meta").apply { mkdirs() }
        val out = File(dir, "UC-build-${System.nanoTime()}.ucm")
        ZipOutputStream(BufferedOutputStream(FileOutputStream(out))).use { zos ->
            zos.setLevel(Deflater.BEST_SPEED)
            zos.putNextEntry(ZipEntry("meta.json"))
            zos.write(meta.toString().toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            for ((k, v) in entries) {
                zos.putNextEntry(ZipEntry(k))
                zos.write(v)
                zos.closeEntry()
            }
        }
        return out
    }

    // ------------------------------------------------------------------- ছবি

    private fun deepPhoto(path: String, meta: JSONObject, entries: MutableMap<String, ByteArray>) {
        val bounds = Img.bounds(path)
        val rot = Img.exifRotation(path)
        if (bounds != null) {
            val swap = rot == 90 || rot == 270
            meta.put("width", if (swap) bounds[1] else bounds[0])
            meta.put("height", if (swap) bounds[0] else bounds[1])
        }
        try {
            val ex = ExifInterface(path)
            val e = JSONObject()
            fun put(key: String, tag: String) {
                ex.getAttribute(tag)?.takeIf { it.isNotBlank() }?.let { e.put(key, it) }
            }
            put("date", "DateTimeOriginal")
            ex.getAttribute("DateTimeOriginal")?.trim()?.let { s ->
                try {
                    java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).parse(s)?.time?.let { meta.put("taken", it) }
                } catch (_: Exception) {
                }
            }
            put("make", "Make")
            put("model", "Model")
            put("aperture", "FNumber")
            put("exposure", "ExposureTime")
            put("focal", "FocalLength")
            put("iso", "ISOSpeedRatings")
            if (e.length() > 0) meta.put("exif", e)
        } catch (_: Exception) {
        }
        val bmp = Img.decodeSampled(path, 1280)?.let { Img.rotate(it, rot) } ?: return
        val preview = Img.fitMax(bmp, 1280)
        entries["preview.jpg"] = Img.jpegBytes(preview, 72)
        entries["blur.jpg"] = Img.jpegBytes(Img.fitMax(preview, 24), 50)
    }

    // ----------------------------------------------------------------- ভিডিও

    private fun videoFrame(path: String, atMs: Long?): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val t = (atMs ?: min(dur / 10, 5000L)) * 1000L
            return r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    private fun deepVideo(job: MetaJob, meta: JSONObject, entries: MutableMap<String, ByteArray>) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(job.file.absolutePath)
            fun md(k: Int): String? = r.extractMetadata(k)
            val dur = md(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var w = md(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = md(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = md(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                val t = w; w = h; h = t
            }
            meta.put("durationMs", dur).put("width", w).put("height", h)
            md(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { meta.put("bitrate", it) }
            md(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { meta.put("mime", it) }
            meta.put("hasAudio", md(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
            md(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toDoubleOrNull()?.let { meta.put("fps", it) }
            if (dur > 0) buildSheet(job, r, dur, meta, entries)
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    /** প্রতি N সেকেন্ডে একটি ছোট ফ্রেম নিয়ে বড় ছবির (sprite) গ্রিডে সাজায়। */
    private fun buildSheet(
        job: MetaJob,
        r: MediaMetadataRetriever,
        dur: Long,
        meta: JSONObject,
        entries: MutableMap<String, ByteArray>
    ) {
        val cols = 10
        val perSheet = 50
        val maxTiles = 600
        val budgetMs = 100_000L
        var interval = MediaPrepSettings.sheetIntervalSec.value.coerceIn(2, 60)
        val durSec = dur / 1000.0
        var count = ceil(durSec / interval).toInt().coerceAtLeast(1)
        if (count > maxTiles) {
            interval = ceil(durSec / maxTiles).toInt().coerceAtLeast(interval)
            count = ceil(durSec / interval).toInt().coerceAtLeast(1)
        }
        val tw = 320
        var th = 0
        var sheet: Bitmap? = null
        var canvas: Canvas? = null
        var sheetNo = 0
        var inSheet = 0
        var done = 0
        var last: Bitmap? = null
        var nullStreak = 0
        val files = JSONArray()
        val started = SystemClock.elapsedRealtime()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        fun flush() {
            val s = sheet ?: return
            if (inSheet > 0) {
                val name = "sprite_$sheetNo.jpg"
                entries[name] = Img.jpegBytes(s, 78)
                files.put(name)
                sheetNo++
            }
            s.recycle()
            sheet = null
            canvas = null
            inSheet = 0
        }

        for (i in 0 until count) {
            if (job.cancelled || SystemClock.elapsedRealtime() - started > budgetMs) break
            val tMs = min(i.toLong() * interval * 1000L + interval * 500L, max(0L, dur - 1))
            var frame: Bitmap? = null
            try {
                frame = if (th > 0 && Build.VERSION.SDK_INT >= 27) {
                    r.getScaledFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, tw, th)
                } else {
                    r.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
            } catch (_: Exception) {
            }
            if (frame == null) {
                nullStreak++
                if (last == null && nullStreak >= 5) break
            } else {
                nullStreak = 0
                if (th == 0) th = (tw * frame.height / max(1, frame.width)).coerceIn(120, 480)
                last = if (frame.width == tw && frame.height == th) frame
                else Bitmap.createScaledBitmap(frame, tw, th, true)
            }
            val tile = last ?: continue

            if (sheet == null) {
                val rows = ceil(min(perSheet, count - i) / cols.toDouble()).toInt().coerceAtLeast(1)
                val b = Bitmap.createBitmap(cols * tw, rows * th, Bitmap.Config.ARGB_8888)
                sheet = b
                canvas = Canvas(b)
            }
            val col = inSheet % cols
            val row = inSheet / cols
            canvas?.drawBitmap(tile, null, Rect(col * tw, row * th, col * tw + tw, row * th + th), paint)
            inSheet++
            done++
            if (inSheet >= perSheet) flush()
        }
        flush()

        if (done > 0 && th > 0 && files.length() > 0) {
            meta.put(
                "sheet",
                JSONObject()
                    .put("interval", interval)
                    .put("tw", tw)
                    .put("th", th)
                    .put("cols", cols)
                    .put("perSheet", perSheet)
                    .put("count", done)
                    .put("files", files)
            )
        }
    }

    // ------------------------------------------------------------------ অডিও

    private fun audioCover(path: String): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            val pic = r.embeddedPicture ?: return null
            return BitmapFactory.decodeByteArray(pic, 0, pic.size)
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    private fun deepAudio(path: String, meta: JSONObject, entries: MutableMap<String, ByteArray>) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            fun put(key: String, k: Int) {
                r.extractMetadata(k)?.takeIf { it.isNotBlank() }?.let { meta.put(key, it) }
            }
            put("title", MediaMetadataRetriever.METADATA_KEY_TITLE)
            put("artist", MediaMetadataRetriever.METADATA_KEY_ARTIST)
            put("album", MediaMetadataRetriever.METADATA_KEY_ALBUM)
            put("genre", MediaMetadataRetriever.METADATA_KEY_GENRE)
            put("year", MediaMetadataRetriever.METADATA_KEY_YEAR)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { meta.put("durationMs", it) }
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { meta.put("bitrate", it) }
            val pic = r.embeddedPicture
            if (pic != null) {
                BitmapFactory.decodeByteArray(pic, 0, pic.size)?.let { b ->
                    val p = Img.fitMax(b, 600)
                    entries["preview.jpg"] = Img.jpegBytes(p, 75)
                    entries["blur.jpg"] = Img.jpegBytes(Img.fitMax(p, 24), 50)
                }
            }
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    // -------------------------------------------------------------------- APK

    class ApkMeta(
        val label: String,
        val pkg: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int,
        val targetSdk: Int,
        val perms: List<String>,
        val signer: String?,
        val debuggable: Boolean,
        val icon: Bitmap?
    )

    private fun apkInfo(path: String, iconSize: Int): ApkMeta? {
        val c = ctx ?: return null
        val pm = c.packageManager
        var flags = PackageManager.GET_PERMISSIONS
        if (Build.VERSION.SDK_INT >= 28) flags = flags or PackageManager.GET_SIGNING_CERTIFICATES
        var pi = try { pm.getPackageArchiveInfo(path, flags) } catch (_: Exception) { null }
        if (pi == null) pi = try { pm.getPackageArchiveInfo(path, PackageManager.GET_PERMISSIONS) } catch (_: Exception) { null }
        if (pi == null) return null
        val ai = pi.applicationInfo ?: return null
        ai.sourceDir = path
        ai.publicSourceDir = path
        val label = try { ai.loadLabel(pm).toString() } catch (_: Exception) { pi.packageName ?: "" }
        var icon: Bitmap? = null
        try {
            val d = ai.loadIcon(pm)
            val b = Bitmap.createBitmap(iconSize, iconSize, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, iconSize, iconSize)
            d.draw(Canvas(b))
            icon = b
        } catch (_: Throwable) {
        }
        val vc = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
        var signer: String? = null
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val sig = pi.signingInfo?.apkContentsSigners?.firstOrNull()
                if (sig != null) {
                    signer = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                        .joinToString("") { "%02x".format(it) }
                }
            } catch (_: Throwable) {
            }
        }
        return ApkMeta(
            label = label,
            pkg = pi.packageName ?: "",
            versionName = pi.versionName ?: "",
            versionCode = vc,
            minSdk = ai.minSdkVersion,
            targetSdk = ai.targetSdkVersion,
            perms = pi.requestedPermissions?.toList() ?: emptyList(),
            signer = signer,
            debuggable = (ai.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0,
            icon = icon
        )
    }

    private fun deepApk(path: String, meta: JSONObject, entries: MutableMap<String, ByteArray>) {
        val a = apkInfo(path, 192) ?: return
        val o = JSONObject()
            .put("label", a.label)
            .put("package", a.pkg)
            .put("versionName", a.versionName)
            .put("versionCode", a.versionCode)
            .put("minSdk", a.minSdk)
            .put("targetSdk", a.targetSdk)
            .put("debuggable", a.debuggable)
            .put("permissionCount", a.perms.size)
            .put("permissions", JSONArray(a.perms.take(60).map { it.removePrefix("android.permission.") }))
        a.signer?.let { o.put("signerSha256", it) }
        meta.put("apk", o)
        a.icon?.let { entries["icon.png"] = Img.pngBytes(it) }
    }

    // -------------------------------------------------------------------- ZIP

    private const val MAX_ENTRIES = 8000

    /** ZIP-এর সূচি (central directory) পড়ে; পুরো ফাইল ডিকম্প্রেস করতে হয় না। */
    private fun deepZip(file: File, meta: JSONObject, entries: MutableMap<String, ByteArray>) {
        ZipFile(file).use { zf ->
            val arr = JSONArray()
            var total = 0L
            var n = 0
            val en = zf.entries()
            val abis = LinkedHashSet<String>()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                n++
                if (e.size > 0) total += e.size
                val nm = e.name
                if (nm.startsWith("lib/")) nm.removePrefix("lib/").substringBefore('/').takeIf { it.isNotEmpty() }?.let { abis.add(it) }
                if (arr.length() < MAX_ENTRIES) {
                    arr.put(
                        JSONArray()
                            .put(nm)
                            .put(e.size)
                            .put(e.compressedSize)
                            .put(if (e.isDirectory) 1 else 0)
                            .put(if (e.time > 0) e.time / 1000 else 0)
                    )
                }
            }
            meta.put("entryCount", n).put("uncompressed", total).put("truncated", n > MAX_ENTRIES)
            if (abis.isNotEmpty()) meta.put("abis", JSONArray(abis.toList()))
            entries["entries.json"] = arr.toString().toByteArray(Charsets.UTF_8)
        }
    }

    // -------------------------------------------------------------------- PDF

    private fun pdfPage(path: String, width: Int): Bitmap? {
        val pfd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val pr = PdfRenderer(pfd)
            try {
                if (pr.pageCount <= 0) return null
                val page = pr.openPage(0)
                try {
                    val h = max(1, (width.toFloat() * page.height / max(1, page.width)).toInt())
                    val b = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                    b.eraseColor(Color.WHITE)
                    page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return b
                } finally {
                    page.close()
                }
            } finally {
                pr.close()
            }
        } finally {
            try { pfd.close() } catch (_: Exception) {}
        }
    }

    private fun deepPdf(path: String, meta: JSONObject, entries: MutableMap<String, ByteArray>) {
        val pfd = ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val pr = PdfRenderer(pfd)
            try {
                meta.put("pages", pr.pageCount)
            } finally {
                pr.close()
            }
        } finally {
            try { pfd.close() } catch (_: Exception) {}
        }
        pdfPage(path, 900)?.let { entries["preview.jpg"] = Img.jpegBytes(it, 72) }
    }

    // ------------------------------------------------------------------ টেক্সট

    private fun deepText(file: File, meta: JSONObject) {
        val buf = ByteArray(4096)
        val n = FileInputStream(file).use { it.read(buf) }
        if (n <= 0) return
        for (i in 0 until n) if (buf[i].toInt() == 0) return   // বাইনারি
        var s = String(buf, 0, n, Charsets.UTF_8)
        if (s.length > 2000) s = s.substring(0, 2000)
        meta.put("snippet", s)
    }
}
