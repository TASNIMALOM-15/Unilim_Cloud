package com.unofficial.unlimcloud

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * MP4/MOV ফাইলের `moov` অংশ (সূচি) শেষ থেকে শুরুতে এনে কপি করে ("faststart")।
 * ভিডিও re-encode হয় না, ফাইল কপির সময়ই কাজটা হয়ে যায় (বাড়তি সময় প্রায় শূন্য)।
 * ফলে প্লেয়ার শুরুতেই সূচি পায়, ফাইলের শেষে লাফ দিয়ে খুঁজতে হয় না → দ্রুত চালু ও সিক।
 */
object Mp4FastStart {

    enum class Result { DONE, NOT_APPLICABLE, CANCELLED }

    private class Atom(val type: String, val offset: Long, val size: Long)

    private const val MASK = 0xFFFFFFFFL

    fun tryCopy(
        resolver: ContentResolver,
        uri: Uri,
        dst: File,
        digest: MessageDigest?,
        cancelled: () -> Boolean,
        progress: (Long) -> Unit
    ): Result {
        try {
            val pfd = resolver.openFileDescriptor(uri, "r") ?: return Result.NOT_APPLICABLE
            pfd.use {
                FileInputStream(it.fileDescriptor).use { fis ->
                    val ch = fis.channel
                    val total = ch.size()
                    if (total < 32) return Result.NOT_APPLICABLE
                    val atoms = scan(ch, total) ?: return Result.NOT_APPLICABLE

                    if (atoms.first().type != "ftyp") return Result.NOT_APPLICABLE
                    if (atoms.any { a -> a.type == "moof" }) return Result.NOT_APPLICABLE  // fragmented MP4
                    val ftyp = atoms.first()
                    val moov = atoms.firstOrNull { a -> a.type == "moov" } ?: return Result.NOT_APPLICABLE
                    val mdats = atoms.filter { a -> a.type == "mdat" }
                    if (mdats.isEmpty()) return Result.NOT_APPLICABLE
                    // moov ইতোমধ্যে mdat-এর আগে থাকলে কিছু করার নেই
                    if (mdats.any { a -> a.offset > moov.offset }) return Result.NOT_APPLICABLE
                    if (moov.size < 16 || moov.size > 64L * 1024 * 1024) return Result.NOT_APPLICABLE

                    val moovBytes = ByteArray(moov.size.toInt())
                    readFully(ch, moov.offset, moovBytes)
                    // moov-এর হেডার ৮ বাইটের না হলে (৬৪-বিট সাইজ) ছেড়ে দিই
                    if (moovBytes[4] != 'm'.code.toByte() || (u32(moovBytes, 0) < 8L)) return Result.NOT_APPLICABLE
                    val bb = ByteBuffer.wrap(moovBytes)
                    if (!walk(bb, 8, moovBytes.size, moov.offset, moov.size)) return Result.NOT_APPLICABLE

                    var done = 0L
                    var aborted = false
                    FileOutputStream(dst).use { out ->
                        val buf = ByteArray(1 shl 20)
                        fun emit(b: ByteArray, n: Int) {
                            out.write(b, 0, n)
                            digest?.update(b, 0, n)
                            done += n
                            progress(done)
                        }

                        fun copyRange(from: Long, len: Long): Boolean {
                            var pos = from
                            var left = len
                            val bbuf = ByteBuffer.wrap(buf)
                            while (left > 0) {
                                if (cancelled()) return false
                                bbuf.clear()
                                bbuf.limit(minOf(left, buf.size.toLong()).toInt())
                                val n = ch.read(bbuf, pos)
                                if (n <= 0) throw java.io.IOException(tr("File is incomplete", "ফাইল অসম্পূর্ণ"))
                                emit(buf, n)
                                pos += n
                                left -= n
                            }
                            return true
                        }

                        val ftypEnd = ftyp.offset + ftyp.size
                        val ok = copyRange(ftyp.offset, ftyp.size) &&
                            run { emit(moovBytes, moovBytes.size); true } &&
                            copyRange(ftypEnd, moov.offset - ftypEnd) &&
                            copyRange(moov.offset + moov.size, total - (moov.offset + moov.size))
                        if (!ok) aborted = true
                    }
                    if (aborted) {
                        dst.delete()
                        return Result.CANCELLED
                    }
                    return Result.DONE
                }
            }
        } catch (e: Throwable) {
            dst.delete()
            digest?.reset()
            return Result.NOT_APPLICABLE
        }
        @Suppress("UNREACHABLE_CODE")
        return Result.NOT_APPLICABLE
    }

    // ---------------------------------------------------------------- হেল্পার

    private fun u32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or
            ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)

    private fun readFully(ch: FileChannel, pos: Long, out: ByteArray) {
        val bb = ByteBuffer.wrap(out)
        var p = pos
        while (bb.hasRemaining()) {
            val n = ch.read(bb, p)
            if (n <= 0) throw java.io.IOException(tr("Could not read", "পড়া যায়নি"))
            p += n
        }
    }

    /** শীর্ষ-স্তরের অ্যাটমগুলোর তালিকা। ফাইল ভাঙা মনে হলে null। */
    private fun scan(ch: FileChannel, total: Long): List<Atom>? {
        val list = ArrayList<Atom>()
        var pos = 0L
        val hdr = ByteBuffer.allocate(16)
        while (pos + 8 <= total) {
            hdr.clear()
            val n = ch.read(hdr, pos)
            if (n < 8) return null
            val size32 = hdr.getInt(0).toLong() and MASK
            val t = ByteArray(4)
            for (i in 0 until 4) t[i] = hdr.get(4 + i)
            val type = String(t, Charsets.ISO_8859_1)
            val size = when (size32) {
                1L -> if (n >= 16) hdr.getLong(8) else return null
                0L -> total - pos
                else -> size32
            }
            if (size < 8 || pos + size > total) return null
            list.add(Atom(type, pos, size))
            pos += size
            if (list.size > 20000) return null
        }
        return if (pos == total) list else null
    }

    /** moov-এর ভেতরে stco/co64 খুঁজে chunk offset-এ moov-এর সাইজ যোগ করে। */
    private fun walk(bb: ByteBuffer, start: Int, end: Int, moovOffset: Long, shift: Long): Boolean {
        var p = start
        while (p + 8 <= end) {
            val size = bb.getInt(p).toLong() and MASK
            if (size < 8 || p + size > end) return false
            val type = String(
                byteArrayOf(bb.get(p + 4), bb.get(p + 5), bb.get(p + 6), bb.get(p + 7)),
                Charsets.ISO_8859_1
            )
            val next = (p + size).toInt()
            when (type) {
                "trak", "mdia", "minf", "stbl" -> if (!walk(bb, p + 8, next, moovOffset, shift)) return false
                "cmov" -> return false
                "stco" -> {
                    val count = bb.getInt(p + 12).toLong() and MASK
                    if (p + 16 + count * 4 > next) return false
                    for (i in 0 until count.toInt()) {
                        val idx = p + 16 + i * 4
                        val v = bb.getInt(idx).toLong() and MASK
                        val nv = if (v < moovOffset) v + shift else v
                        if (nv > MASK) return false
                        bb.putInt(idx, nv.toInt())
                    }
                }
                "co64" -> {
                    val count = bb.getInt(p + 12).toLong() and MASK
                    if (p + 16 + count * 8 > next) return false
                    for (i in 0 until count.toInt()) {
                        val idx = p + 16 + i * 8
                        val v = bb.getLong(idx)
                        bb.putLong(idx, if (v < moovOffset) v + shift else v)
                    }
                }
            }
            p = next
        }
        return true
    }
}
