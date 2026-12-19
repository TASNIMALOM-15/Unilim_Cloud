package com.unofficial.unlimcloud

import org.drinkless.tdlib.TdApi

/**
 * TDLib-এর ক্লাসের গঠন সংস্করণ অনুযায়ী বদলায় (যেমন thumbnail ফিল্ড InputDocument-এ নাকি
 * InputMessageDocument-এ)। তাই এখানে reflection দিয়ে যেটা আছে সেটাতেই বসানো হয়, যাতে বিল্ড না ভাঙে।
 */
internal object TdCompat {

    /** নামের ফিল্ড যে অবজেক্টে আছে প্রথমটিতে মান বসায় (TDLib সংস্করণ ভেদে কাঠামো আলাদা) */
    fun setAny(targets: Array<Any>, name: String, value: Any) {
        for (t in targets) {
            try {
                val f = t.javaClass.getField(name)
                f.set(t, value)
                return
            } catch (_: Throwable) {
            }
        }
    }

    /** ডকুমেন্টের নেটিভ থাম্বনেইল (JPEG, ≤৩২০px) বসায়। সফল হলে true। */
    fun setThumbnail(content: Any, inner: Any, thumbPath: String, w: Int, h: Int): Boolean {
        try {
            val cls = Class.forName("org.drinkless.tdlib.TdApi\$InputThumbnail")
            val th = cls.getDeclaredConstructor().newInstance()
            cls.getField("thumbnail").set(th, TdApi.InputFileLocal().apply { path = thumbPath })
            cls.getField("width").setInt(th, w)
            cls.getField("height").setInt(th, h)
            for (target in arrayOf(inner, content)) {
                try {
                    val f = target.javaClass.getField("thumbnail")
                    if (f.type == cls) {
                        f.set(target, th)
                        return true
                    }
                } catch (_: NoSuchFieldException) {
                    // পরের অবজেক্টে চেষ্টা
                }
            }
        } catch (_: Throwable) {
            // থাম্বনেইল ছাড়াই আপলোড চলবে
        }
        return false
    }
}
