package com.unofficial.unlimcloud

import android.util.Base64
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * এনক্রিপ্টেড ভল্টের ক্রিপ্টো (শুধু Android/JDK স্ট্যান্ডার্ড লাইব্রেরি, বাইরের নির্ভরতা নেই)।
 *
 * পাসফ্রেজ --PBKDF2-HMAC-SHA256 (৬ লক্ষ বার)--> মাস্টার কী --HMAC--> ফাইল-কী / মেটা-কী / ভেরিফায়ার
 *
 * ফাইলের ফরম্যাট ("UCV1"):  MAGIC(4) | SALT(16) | চাঙ্ক ০ | চাঙ্ক ১ | ...
 *  - প্রতিটি চাঙ্ক ১ MiB প্লেইনটেক্সট (শেষটি ছোট হতে পারে) + ১৬ বাইট GCM ট্যাগ
 *  - ফাইল-কী = HMAC(ফাইল-মাস্টার, "uc-fk" + SALT), তাই প্রতিটি ফাইলের কী আলাদা
 *  - নন্স = ০০০০ + চাঙ্ক নম্বর (৮ বাইট); AAD = হেডার + চাঙ্ক নম্বর + "শেষ চাঙ্ক কি না"
 *    ফলে চাঙ্ক সরানো/পুনর্বিন্যাস/ছাঁটাই ধরা পড়ে
 *  - চাঙ্ক আলাদাভাবে এনক্রিপ্টেড, তাই ভিডিও সিক করে চালানো যায়
 */
object VaultCrypto {
    const val CHUNK = 1 shl 20
    const val TAG = 16
    const val HEADER_LEN = 20
    private const val CHUNK_CIPHER = CHUNK + TAG
    private const val KDF_ITER = 600_000
    private val MAGIC = byteArrayOf(0x55, 0x43, 0x56, 0x31)   // "UCV1"
    private val rng = SecureRandom()

    class Keys(val file: ByteArray, val meta: ByteArray, val verifier: ByteArray)

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    // ----------------------------------------------------------- কী তৈরি

    private fun pbkdf2(password: ByteArray, salt: ByteArray, iter: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        mac.update(salt)
        mac.update(byteArrayOf(0, 0, 0, 1))
        var u = mac.doFinal()
        val t = u.copyOf()
        for (i in 1 until iter) {
            u = mac.doFinal(u)
            for (j in t.indices) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
        }
        return t
    }

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { m.update(it) }
        return m.doFinal()
    }

    /** ধীর (১–৩ সেকেন্ড): শুধু ব্যাকগ্রাউন্ড থ্রেডে ডাকুন */
    fun deriveKeys(passphrase: String, salt: ByteArray): Keys {
        val master = pbkdf2(passphrase.toByteArray(Charsets.UTF_8), salt, KDF_ITER)
        return Keys(
            file = hmac(master, "uc-file".toByteArray()),
            meta = hmac(master, "uc-meta".toByteArray()),
            verifier = hmac(master, "uc-verify".toByteArray())
        )
    }

    fun verify(k: Keys, expected: ByteArray): Boolean = MessageDigest.isEqual(k.verifier, expected)

    fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)
    fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)

    // ------------------------------------------------------ মেটাডেটা (নাম, সাইজ…)

    /** JSON -> base64url(নন্স ‖ AES-GCM)। ক্যাপশনে বসানো হয়, Telegram শুধু এলোমেলো টেক্সট দেখে। */
    fun sealMeta(k: Keys, json: String): String {
        val nonce = randomBytes(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k.meta, "AES"), GCMParameterSpec(128, nonce))
        return b64(nonce + c.doFinal(json.toByteArray(Charsets.UTF_8)))
    }

    fun openMeta(k: Keys, text: String): String? = try {
        val raw = unb64(text)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(k.meta, "AES"), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }

    // ----------------------------------------------------------- সাইজ হিসাব

    /** এনক্রিপ্টেড ফাইলের সাইজ থেকে আসল সাইজ; ভুল হলে -1 */
    fun plainSize(cipherSize: Long): Long {
        val body = cipherSize - HEADER_LEN
        if (body < TAG) return -1
        val n = (body + CHUNK_CIPHER - 1) / CHUNK_CIPHER
        return body - n * TAG
    }

    fun cipherOffset(chunk: Long): Long = HEADER_LEN + chunk * CHUNK_CIPHER

    // ---------------------------------------------------------- চাঙ্ক সিল/ওপেন

    private fun fileKey(k: Keys, salt: ByteArray) = SecretKeySpec(hmac(k.file, "uc-fk".toByteArray(), salt), "AES")

    private fun nonce(idx: Long): ByteArray {
        val n = ByteArray(12)
        for (i in 0 until 8) n[11 - i] = (idx ushr (8 * i)).toByte()
        return n
    }

    private fun aad(header: ByteArray, idx: Long, last: Boolean): ByteArray {
        val a = ByteArray(HEADER_LEN + 9)
        System.arraycopy(header, 0, a, 0, HEADER_LEN)
        for (i in 0 until 8) a[HEADER_LEN + 7 - i] = (idx ushr (8 * i)).toByte()
        a[HEADER_LEN + 8] = if (last) 1 else 0
        return a
    }

    private fun readFully(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(buf, got, n - got)
            if (r < 0) break
            got += r
        }
        return if (got == n) buf else buf.copyOf(got)
    }

    /**
     * [input] পড়ে এনক্রিপ্ট করে [out]-এ লেখে। আসল ফাইলের মোট বাইট ফেরত দেয়।
     * [shouldCancel] true হলে IOException দিয়ে থামে।
     */
    fun encrypt(k: Keys, input: InputStream, out: OutputStream, onProgress: (Long) -> Unit, shouldCancel: () -> Boolean): Long {
        val salt = randomBytes(16)
        val header = MAGIC + salt
        out.write(header)
        val key = fileKey(k, salt)
        var cur = readFully(input, CHUNK)
        var idx = 0L
        var total = 0L
        while (true) {
            if (shouldCancel()) throw IOException("cancelled")
            val next = if (cur.size == CHUNK) readFully(input, CHUNK) else ByteArray(0)
            val last = next.isEmpty()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce(idx)))
            c.updateAAD(aad(header, idx, last))
            out.write(c.doFinal(cur))
            total += cur.size
            onProgress(total)
            if (last) break
            cur = next
            idx++
        }
        out.flush()
        return total
    }

    /** একটি চাঙ্ক খোলার জন্য (স্ট্রিমিং প্লেয়ার ও ফাইল ডিক্রিপ্ট — দুটোতেই) */
    class FileDecryptor(k: Keys, val header: ByteArray) {
        private val key: SecretKeySpec

        init {
            if (header.size < HEADER_LEN || !header.copyOf(4).contentEquals(MAGIC)) throw IOException("Not a vault file")
            key = fileKey(k, header.copyOfRange(4, HEADER_LEN))
        }

        fun open(idx: Long, last: Boolean, ct: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce(idx)))
            c.updateAAD(aad(header, idx, last))
            try {
                return c.doFinal(ct)
            } catch (e: Exception) {
                throw IOException("Wrong passphrase or corrupted data")
            }
        }
    }

    /** পুরো ফাইল ডিক্রিপ্ট করে [out]-এ লেখে (ফাইলটি সম্পূর্ণ নামানো থাকতে হবে) */
    fun decrypt(k: Keys, srcPath: String, out: OutputStream) {
        RandomAccessFile(srcPath, "r").use { f ->
            val total = f.length()
            if (plainSize(total) < 0) throw IOException("File too small")
            val header = ByteArray(HEADER_LEN)
            f.readFully(header)
            val dec = FileDecryptor(k, header)
            val n = (total - HEADER_LEN + CHUNK_CIPHER - 1) / CHUNK_CIPHER
            for (i in 0 until n) {
                val start = cipherOffset(i)
                val len = minOf(CHUNK_CIPHER.toLong(), total - start).toInt()
                val buf = ByteArray(len)
                f.seek(start)
                f.readFully(buf)
                out.write(dec.open(i, i == n - 1, buf))
            }
            out.flush()
        }
    }
}
