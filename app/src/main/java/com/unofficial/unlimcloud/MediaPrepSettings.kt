package com.unofficial.unlimcloud

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

/** আপলোডের সময় প্রিভিউ/মেটাডাটা তৈরির সেটিংস। */
object MediaPrepSettings {
    /** false হলে ফাইল আগের মতোই সরাসরি আপলোড হয় (থাম্বনেইল/প্রিভিউ ছাড়া)। */
    val enabled = MutableStateFlow(true)

    /** ভিডিওর seek-sheet-এ কত সেকেন্ড পরপর একটি ছবি */
    val sheetIntervalSec = MutableStateFlow(8)

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("unlim_media", Context.MODE_PRIVATE)
        prefs = p
        enabled.value = p.getBoolean("enabled", true)
        sheetIntervalSec.value = p.getInt("sheet_interval", 8).coerceIn(2, 60)
    }

    fun setEnabled(v: Boolean) {
        enabled.value = v
        prefs?.edit()?.putBoolean("enabled", v)?.apply()
    }

    fun setSheetInterval(sec: Int) {
        sheetIntervalSec.value = sec.coerceIn(2, 60)
        prefs?.edit()?.putInt("sheet_interval", sheetIntervalSec.value)?.apply()
    }
}
