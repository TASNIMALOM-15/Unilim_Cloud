package com.unofficial.unlimcloud

import android.content.Intent
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * অন্য অ্যাপ (ফাইল ম্যানেজার, গ্যালারি ইত্যাদি) থেকে "Share → Unlim Cloud" করলে
 * আসা ফাইলগুলো এখানে জমা থাকে। লগইন শেষে UI একটি ডায়ালগে ফোল্ডার জিজ্ঞেস করে আপলোড শুরু করে।
 */
object ShareInbox {
    val pending = MutableStateFlow<List<Uri>>(emptyList())

    /** ইনটেন্টটি শেয়ার-অনুরোধ হলে true ফেরত দেয় (ফাইল পাওয়া না গেলেও)। */
    fun handle(intent: Intent?): Boolean {
        if (intent == null) return false
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return false

        val uris = LinkedHashSet<Uri>()
        try {
            if (action == Intent.ACTION_SEND) {
                singleStream(intent)?.let { uris.add(it) }
            } else {
                multiStream(intent)?.let { uris.addAll(it) }
            }
            val clip = intent.clipData
            if (uris.isEmpty() && clip != null) {
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
            }
        } catch (_: Exception) {
            // ভুল ডেটা এলে নিচে "ফাইল পাওয়া যায়নি" বার্তা দেখানো হবে
        }

        if (uris.isEmpty()) {
            TdManager.message.value = tr("No file found in the shared content", "শেয়ার করা বিষয়বস্তুতে কোনো ফাইল পাওয়া যায়নি")
        } else {
            pending.value = uris.toList()
        }
        return true
    }

    fun clear() {
        pending.value = emptyList()
    }

    private fun singleStream(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }

    private fun multiStream(intent: Intent): List<Uri>? =
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        }
}
