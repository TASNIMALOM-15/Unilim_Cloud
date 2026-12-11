package com.unofficial.unlimcloud

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * ভল্টের কী (৯৬ বাইট) Android Keystore-এর AES-GCM কী দিয়ে এনক্রিপ্ট করে রাখে;
 * সেই কী প্রতিবার ফিঙ্গারপ্রিন্ট ছাড়া ব্যবহার করা যায় না। পাসফ্রেজ নিজে কোথাও সেভ হয় না।
 */
object VaultBio {
    private const val ALIAS = "uc_vault_bio"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("vault_bio", Context.MODE_PRIVATE)

    fun available(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        if (Build.VERSION.SDK_INT >= 29) {
            @Suppress("DEPRECATION")
            return c.getSystemService(BiometricManager::class.java)?.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        }
        return c.packageManager.hasSystemFeature("android.hardware.fingerprint")
    }

    fun enabled(c: Context) = prefs(c).getString("blob", null) != null
    fun declined(c: Context) = prefs(c).getBoolean("declined", false)
    fun decline(c: Context) { prefs(c).edit().putBoolean("declined", true).apply() }

    fun disable(c: Context) {
        prefs(c).edit().remove("blob").remove("iv").apply()
        try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } catch (_: Exception) {}
    }

    private fun newKey(): SecretKey {
        val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= 30) b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(b.build()) }.generateKey()
    }

    private fun prompt(c: Context, title: String, cipher: Cipher, onOk: (Cipher) -> Unit, onFail: () -> Unit) {
        val builder = BiometricPrompt.Builder(c)
            .setTitle(title)
            .setNegativeButton(tr("Cancel", "বাতিল"), c.mainExecutor) { _, _ -> onFail() }
        if (Build.VERSION.SDK_INT >= 30) builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        builder.build().authenticate(BiometricPrompt.CryptoObject(cipher), CancellationSignal(), c.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) {
                    val ci = r?.cryptoObject?.cipher
                    if (ci != null) onOk(ci) else onFail()
                }
                override fun onAuthenticationError(code: Int, msg: CharSequence?) = onFail()
            })
    }

    fun enable(c: Context, k: VaultCrypto.Keys, onDone: (Boolean) -> Unit) {
        try {
            try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } catch (_: Exception) {}
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, newKey()) }
            prompt(c, tr("Enable fingerprint unlock", "ফিঙ্গারপ্রিন্ট আনলক চালু করুন"), cipher, { ci ->
                try {
                    val ct = ci.doFinal(k.file + k.meta + k.verifier)
                    prefs(c).edit().putString("blob", VaultCrypto.b64(ct)).putString("iv", VaultCrypto.b64(ci.iv)).apply()
                    onDone(true)
                } catch (_: Exception) { onDone(false) }
            }, { disable(c); onDone(false) })
        } catch (_: Exception) { disable(c); onDone(false) }
    }

    fun unlock(c: Context, onResult: (VaultCrypto.Keys?) -> Unit) {
        val p = prefs(c)
        val blob = p.getString("blob", null) ?: return onResult(null)
        val iv = p.getString("iv", null) ?: return onResult(null)
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        // Keystore কল ধীর হতে পারে — মেইন থ্রেডের বাইরে করে, শুধু প্রম্পট মেইনে দেখাই
        Thread {
            try {
                val key = (KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as? SecretKey)
                if (key == null) { disable(c); main.post { onResult(null) }; return@Thread }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, VaultCrypto.unb64(iv)))
                }
                main.post {
                    try {
                        prompt(c, tr("Unlock vault", "ভল্ট আনলক"), cipher, { ci ->
                            Thread {
                                val k = try {
                                    val raw = ci.doFinal(VaultCrypto.unb64(blob))
                                    VaultCrypto.Keys(raw.copyOfRange(0, 32), raw.copyOfRange(32, 64), raw.copyOfRange(64, 96))
                                } catch (_: Exception) { null }
                                main.post { onResult(k) }
                            }.start()
                        }, { onResult(null) })
                    } catch (_: Exception) { onResult(null) }
                }
            } catch (e: KeyPermanentlyInvalidatedException) {
                disable(c)   // নতুন আঙুল যোগ হলে কী বাতিল — পাসফ্রেজ দিয়ে আবার চালু করতে হবে
                main.post { onResult(null) }
            } catch (_: Exception) { main.post { onResult(null) } }
        }.start()
    }
}
