package com.unofficial.unlimcloud

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/**
 * TdDataSource-এর এনক্রিপ্টেড সংস্করণ: TDLib থেকে এনক্রিপ্টেড চাঙ্ক স্ট্রিম করে, ফোনেই ডিক্রিপ্ট করে
 * ExoPlayer-কে দেয়। সিক করলে শুধু দরকারি চাঙ্ক থেকে নামা শুরু হয়। ডিস্কে প্লেইন কপি লেখা হয় না।
 */
@UnstableApi
class VaultDataSource : BaseDataSource(true) {
    private var uri: Uri? = null
    private var fileId = 0
    private var raf: RandomAccessFile? = null
    private var dec: VaultCrypto.FileDecryptor? = null
    private var cipherSize = 0L
    private var position = 0L
    private var remaining = 0L
    private var buf = ByteArray(0)
    private var bufIdx = -1L
    private var opened = false
    private var winEnd = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        fileId = dataSpec.uri.lastPathSegment?.toIntOrNull() ?: throw IOException("Invalid uri")
        val keys = EncVault.keys ?: throw IOException("Vault locked")
        val info = TdManager.fileInfo(fileId) ?: throw IOException("TDLib file not found")
        cipherSize = if (info.size.toLong() > 0L) info.size.toLong() else info.expectedSize.toLong()
        val plainSize = VaultCrypto.plainSize(cipherSize)
        if (plainSize < 0L) throw IOException("Bad vault file")

        // হেডার (salt) শুরুতেই লাগে
        TdManager.streamFrom(fileId, 0L)
        waitPrefix(0L, VaultCrypto.HEADER_LEN.toLong())
        dec = VaultCrypto.FileDecryptor(keys, readRaw(0L, VaultCrypto.HEADER_LEN))

        position = dataSpec.position
        if (position < 0L || position > plainSize) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, plainSize - position) else plainSize - position
        if (remaining > 0L) {
            val co = VaultCrypto.cipherOffset(position / VaultCrypto.CHUNK)
            winEnd = co + STREAM_WINDOW
            TdManager.streamFrom(fileId, co, STREAM_WINDOW)
        }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val idx = position / VaultCrypto.CHUNK
        if (idx != bufIdx) loadChunk(idx)
        val inChunk = (position - idx * VaultCrypto.CHUNK).toInt()
        val n = minOf(length.toLong(), remaining, (buf.size - inChunk).toLong()).toInt()
        if (n <= 0) return C.RESULT_END_OF_INPUT
        System.arraycopy(buf, inChunk, buffer, offset, n)
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    private fun loadChunk(idx: Long) {
        val start = VaultCrypto.cipherOffset(idx)
        val len = minOf((VaultCrypto.CHUNK + VaultCrypto.TAG).toLong(), cipherSize - start).toInt()
        val last = start + len >= cipherSize
        if (start + STREAM_WINDOW / 2 > winEnd && winEnd < cipherSize) {
            winEnd = start + STREAM_WINDOW
            TdManager.streamFrom(fileId, start, STREAM_WINDOW)
        }
        waitPrefix(start, len.toLong())
        buf = dec!!.open(idx, last, readRaw(start, len))
        bufIdx = idx
    }

    private fun waitPrefix(off: Long, need: Long) {
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            if (TdManager.prefixSize(fileId, off) >= need) return
            try {
                Thread.sleep(40)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
        }
    }

    private fun readRaw(off: Long, len: Int): ByteArray {
        var f = raf
        if (f == null) {
            val path = TdManager.fileInfo(fileId)?.local?.path ?: ""
            if (path.isEmpty()) throw IOException("No local file")
            f = RandomAccessFile(path, "r")
            raf = f
        }
        val b = ByteArray(len)
        f.seek(off)
        f.readFully(b)
        return b
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            raf?.close()
        } catch (_: IOException) {
        }
        raf = null
        uri = null
        dec = null
        buf = ByteArray(0)
        bufIdx = -1L
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}
