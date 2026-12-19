package com.unofficial.unlimcloud

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** অ্যাপের ভাষা। ডিফল্ট English; সেটিংস থেকে বাংলা বেছে নেওয়া যায়। */
object Lang {
    private const val PREFS = "language"
    private const val KEY = "code"

    /** Compose state, তাই ভাষা বদলালে স্ক্রিন সাথে সাথে আপডেট হয় */
    var code by mutableStateOf("en")
        private set

    val locale: Locale get() = if (code == "bn") Locale("bn", "BD") else Locale.US

    fun init(context: Context) {
        code = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "en") ?: "en"
    }

    fun set(context: Context, value: String) {
        code = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value).apply()
    }
}

fun tr(en: String, bn: String): String = if (Lang.code == "bn") bn else en
