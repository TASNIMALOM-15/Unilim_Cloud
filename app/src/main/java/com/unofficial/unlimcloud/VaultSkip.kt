package com.unofficial.unlimcloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** লক থামানো থাকলে ভল্টের কী Keystore দিয়ে এনক্রিপ্ট করে রাখে (আঙুলের ছাপ ছাড়া খোলে)। */
object VaultSkip {
    private const val ALIAS = "uc_vault_skip"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("vault_skip", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    fun save(c: Context, k: VaultCrypto.Keys) {
        try {
            val ci = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            val ct = ci.doFinal(k.file + k.meta + k.verifier)
            prefs(c).edit().putString("blob", VaultCrypto.b64(ct)).putString("iv", VaultCrypto.b64(ci.iv)).apply()
        } catch (_: Exception) {}
    }

    fun load(c: Context): VaultCrypto.Keys? = try {
        val p = prefs(c)
        val ci = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, VaultCrypto.unb64(p.getString("iv", null)!!)))
        }
        val raw = ci.doFinal(VaultCrypto.unb64(p.getString("blob", null)!!))
        VaultCrypto.Keys(raw.copyOfRange(0, 32), raw.copyOfRange(32, 64), raw.copyOfRange(64, 96))
    } catch (_: Exception) { null }

    fun clear(c: Context) { prefs(c).edit().clear().apply() }
}
