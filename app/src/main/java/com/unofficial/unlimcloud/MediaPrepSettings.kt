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

    /** মূল ছবি শুধু WiFi থাকলে নিজে থেকে নামে (মোবাইল ডেটায় "মূল ছবি লোড" চাপলে নামে) */
    val wifiOnlyOriginal = MutableStateFlow(true)
    /** low-res ছবির প্যাক ব্যাকগ্রাউন্ডে শুধু WiFi-তে নামে */
    val prefetchWifiOnly = MutableStateFlow(true)
    /** low-res ক্যাশের সীমা (MB) */
    val lowresBudgetMb = MutableStateFlow(2048)

    /** ভিডিও (mp4/mov) টেলিগ্রামে ভিডিও হিসেবে যায়; মূল ফাইল অপরিবর্তিত */
    val videoAsMedia = MutableStateFlow(true)

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("unlim_media", Context.MODE_PRIVATE)
        prefs = p
        enabled.value = p.getBoolean("enabled", true)
        videoAsMedia.value = p.getBoolean("video_media", true)
        sheetIntervalSec.value = p.getInt("sheet_interval", 8).coerceIn(2, 60)
        wifiOnlyOriginal.value = p.getBoolean("wifi_original", true)
        prefetchWifiOnly.value = p.getBoolean("prefetch_wifi", true)
        lowresBudgetMb.value = p.getInt("lowres_mb", 2048).coerceIn(256, 65536)
    }

    fun setWifiOnlyOriginal(v: Boolean) {
        wifiOnlyOriginal.value = v
        prefs?.edit()?.putBoolean("wifi_original", v)?.apply()
    }

    fun setPrefetchWifiOnly(v: Boolean) {
        prefetchWifiOnly.value = v
        prefs?.edit()?.putBoolean("prefetch_wifi", v)?.apply()
    }

    fun setLowresBudgetMb(mb: Int) {
        lowresBudgetMb.value = mb
        prefs?.edit()?.putInt("lowres_mb", mb)?.apply()
        PhotoStore.kick()
    }

    fun setEnabled(v: Boolean) {
        enabled.value = v
        prefs?.edit()?.putBoolean("enabled", v)?.apply()
    }

    fun setSheetInterval(sec: Int) {
        sheetIntervalSec.value = sec.coerceIn(2, 60)
        prefs?.edit()?.putInt("sheet_interval", sheetIntervalSec.value)?.apply()
    }

    fun setVideoAsMedia(v: Boolean) {
        videoAsMedia.value = v
        prefs?.edit()?.putBoolean("video_media", v)?.apply()
    }

}
