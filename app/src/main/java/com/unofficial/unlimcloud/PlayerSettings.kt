package com.unofficial.unlimcloud

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

/** ভিডিও প্লেয়ারের কাস্টমাইজেশন সেটিংস (হালকা SharedPreferences) */
object PlayerSettings {
    val doubleTapSeek = MutableStateFlow(true)
    val seekSeconds = MutableStateFlow(10)
    val brightnessSwipe = MutableStateFlow(true)
    val volumeSwipe = MutableStateFlow(true)
    val horizontalSeek = MutableStateFlow(true)
    val pinchZoom = MutableStateFlow(true)
    /** 0 Fit, 1 Crop to fill, 2 Stretch, 3 Original (1:1) */
    val defaultAspect = MutableStateFlow(0)
    /** 0 Auto, 1 Landscape, 2 Portrait */
    val defaultRotation = MutableStateFlow(0)
    val quickSeekSec = MutableStateFlow(10)
    val boostEnabled = MutableStateFlow(false)
    /** বুস্টের সর্বোচ্চ সীমা (%): 50 বা 100 (মানে 150% / 200%) */
    val boostMaxPct = MutableStateFlow(50)
    val boostHeadphones = MutableStateFlow(false)
    val defaultSpeed = MutableStateFlow(1f)
    val centerPlayPause = MutableStateFlow(true)
    val autoPlayNext = MutableStateFlow(false)
    val hdrMode = MutableStateFlow(true)
    val nightMode = MutableStateFlow(false)
    val continueBtn = MutableStateFlow(true)
    val continueSecs = MutableStateFlow(6)
    val subSize = MutableStateFlow(22f)
    val subColor = MutableStateFlow(0xFFFFFFFF.toInt())
    val subBg = MutableStateFlow(0x80000000.toInt())
    val subBold = MutableStateFlow(false)
    val subItalic = MutableStateFlow(false)
    /** 0 ডিফল্ট, 1 Sans, 2 Serif, 3 Mono, 4 Casual */
    val subFont = MutableStateFlow(0)
    /** নিচ থেকে ফাঁকা অংশ (স্ক্রিনের ভগ্নাংশ) — বেশি = সাবটাইটেল উপরে */
    val subPos = MutableStateFlow(0.08f)
    val subEncoding = MutableStateFlow("UTF-8")
    /** পছন্দের সাবটাইটেল ভাষা, কমা দিয়ে আলাদা (ক্রমানুযায়ী) */
    val subLangs = MutableStateFlow("")
    /** পছন্দের অডিও ভাষা ("" = অটো) */
    val audioLang = MutableStateFlow("")
    val delayStepMs = MutableStateFlow(50)
    /** 1 কম, 2 মাঝারি, 3 বেশি */
    val nightIntensity = MutableStateFlow(2)
    /** 0 ক্রমানুযায়ী, 1 শাফল, 2 বর্তমানটি রিপিট, 3 শেষে থামুন */
    val playMode = MutableStateFlow(3)
    val rememberSpeed = MutableStateFlow(false)

    val hideSecs = MutableStateFlow(3)
    /** চেপে ধরলে যে স্পিডে চলবে; 0 = বন্ধ */
    val longSpeed = MutableStateFlow(2f)
    val autoPip = MutableStateFlow(true)
    val headsetPause = MutableStateFlow(true)
    val audioFocus = MutableStateFlow(true)

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("unlim_player_settings", Context.MODE_PRIVATE)
        prefs = p
        doubleTapSeek.value = p.getBoolean("double_tap", true)
        seekSeconds.value = p.getInt("seek_sec", 10).coerceIn(1, 60)
        brightnessSwipe.value = p.getBoolean("swipe_brightness", true)
        volumeSwipe.value = p.getBoolean("swipe_volume", true)
        horizontalSeek.value = p.getBoolean("swipe_seek", true)
        pinchZoom.value = p.getBoolean("pinch_zoom", true)
        defaultAspect.value = p.getInt("aspect", 0).coerceIn(0, 3)
        defaultRotation.value = p.getInt("rotation", 0).coerceIn(0, 2)
        quickSeekSec.value = p.getInt("quick_seek", 10).coerceIn(1, 60)
        boostEnabled.value = p.getBoolean("boost", false)
        boostMaxPct.value = p.getInt("boost_max", 50).coerceIn(10, 100)
        boostHeadphones.value = p.getBoolean("boost_hp", false)
        centerPlayPause.value = p.getBoolean("center_pp", true)
        autoPlayNext.value = p.getBoolean("auto_next", false)
        hdrMode.value = p.getBoolean("hdr", true)
        nightMode.value = p.getBoolean("night", false)
        continueBtn.value = p.getBoolean("continue_btn", true)
        continueSecs.value = p.getInt("continue_secs", 6).coerceIn(2, 30)
        subSize.value = p.getFloat("sub_size", 22f).coerceIn(12f, 48f)
        subColor.value = p.getInt("sub_color", 0xFFFFFFFF.toInt())
        subBg.value = p.getInt("sub_bg", 0x80000000.toInt())
        subBold.value = p.getBoolean("sub_bold", false)
        subItalic.value = p.getBoolean("sub_italic", false)
        subFont.value = p.getInt("sub_font", 0).coerceIn(0, 4)
        subPos.value = p.getFloat("sub_pos", 0.08f).coerceIn(0f, 0.5f)
        subEncoding.value = p.getString("sub_enc", "UTF-8") ?: "UTF-8"
        subLangs.value = p.getString("sub_langs", "") ?: ""
        audioLang.value = p.getString("audio_lang", "") ?: ""
        delayStepMs.value = p.getInt("delay_step", 50).coerceIn(10, 500)
        nightIntensity.value = p.getInt("night_level", 2).coerceIn(1, 3)
        playMode.value = p.getInt("play_mode", 3).coerceIn(0, 3)
        defaultSpeed.value = p.getFloat("speed", 1f).coerceIn(0.25f, 4f)
        rememberSpeed.value = p.getBoolean("speed_remember", false)
        hideSecs.value = p.getInt("hide_secs", 3).coerceIn(1, 30)
        longSpeed.value = p.getFloat("long_speed", 2f).coerceIn(0f, 4f)
        autoPip.value = p.getBoolean("auto_pip", true)
        headsetPause.value = p.getBoolean("headset_pause", true)
        audioFocus.value = p.getBoolean("audio_focus", true)
    }

    fun setDoubleTap(v: Boolean) { doubleTapSeek.value = v; prefs?.edit()?.putBoolean("double_tap", v)?.apply() }
    fun setSeekSeconds(v: Int) { seekSeconds.value = v; prefs?.edit()?.putInt("seek_sec", v)?.apply() }
    fun setBrightnessSwipe(v: Boolean) { brightnessSwipe.value = v; prefs?.edit()?.putBoolean("swipe_brightness", v)?.apply() }
    fun setVolumeSwipe(v: Boolean) { volumeSwipe.value = v; prefs?.edit()?.putBoolean("swipe_volume", v)?.apply() }
    fun setHorizontalSeek(v: Boolean) { horizontalSeek.value = v; prefs?.edit()?.putBoolean("swipe_seek", v)?.apply() }
    fun setPinchZoom(v: Boolean) { pinchZoom.value = v; prefs?.edit()?.putBoolean("pinch_zoom", v)?.apply() }
    fun setDefaultAspect(v: Int) { defaultAspect.value = v; prefs?.edit()?.putInt("aspect", v)?.apply() }
    fun setDefaultRotation(v: Int) { defaultRotation.value = v; prefs?.edit()?.putInt("rotation", v)?.apply() }
    fun setQuickSeek(v: Int) { quickSeekSec.value = v; prefs?.edit()?.putInt("quick_seek", v)?.apply() }
    fun setBoostEnabled(v: Boolean) { boostEnabled.value = v; prefs?.edit()?.putBoolean("boost", v)?.apply() }
    fun setBoostMax(v: Int) { boostMaxPct.value = v; prefs?.edit()?.putInt("boost_max", v)?.apply() }
    fun setBoostHeadphones(v: Boolean) { boostHeadphones.value = v; prefs?.edit()?.putBoolean("boost_hp", v)?.apply() }
    fun setDefaultSpeed(v: Float) { defaultSpeed.value = v; prefs?.edit()?.putFloat("speed", v)?.apply() }
    fun setRememberSpeed(v: Boolean) { rememberSpeed.value = v; prefs?.edit()?.putBoolean("speed_remember", v)?.apply() }
    fun setCenterPlayPause(v: Boolean) { centerPlayPause.value = v; prefs?.edit()?.putBoolean("center_pp", v)?.apply() }
    fun setAutoPlayNext(v: Boolean) { autoPlayNext.value = v; prefs?.edit()?.putBoolean("auto_next", v)?.apply() }
    fun setHdrMode(v: Boolean) { hdrMode.value = v; prefs?.edit()?.putBoolean("hdr", v)?.apply() }
    fun setNightMode(v: Boolean) { nightMode.value = v; prefs?.edit()?.putBoolean("night", v)?.apply() }
    fun setNightIntensity(v: Int) { nightIntensity.value = v; prefs?.edit()?.putInt("night_level", v)?.apply() }
    fun setPlayMode(v: Int) { playMode.value = v; prefs?.edit()?.putInt("play_mode", v)?.apply() }
    fun setAudioLang(v: String) { audioLang.value = v; prefs?.edit()?.putString("audio_lang", v)?.apply() }
    fun setDelayStep(v: Int) { delayStepMs.value = v; prefs?.edit()?.putInt("delay_step", v)?.apply() }
    fun setSubSize(v: Float) { subSize.value = v; prefs?.edit()?.putFloat("sub_size", v)?.apply() }
    fun setSubColor(v: Int) { subColor.value = v; prefs?.edit()?.putInt("sub_color", v)?.apply() }
    fun setSubBg(v: Int) { subBg.value = v; prefs?.edit()?.putInt("sub_bg", v)?.apply() }
    fun setSubBold(v: Boolean) { subBold.value = v; prefs?.edit()?.putBoolean("sub_bold", v)?.apply() }
    fun setSubItalic(v: Boolean) { subItalic.value = v; prefs?.edit()?.putBoolean("sub_italic", v)?.apply() }
    fun setSubFont(v: Int) { subFont.value = v; prefs?.edit()?.putInt("sub_font", v)?.apply() }
    fun setSubPos(v: Float) { subPos.value = v; prefs?.edit()?.putFloat("sub_pos", v)?.apply() }
    fun setSubEncoding(v: String) { subEncoding.value = v; prefs?.edit()?.putString("sub_enc", v)?.apply() }
    fun setSubLangs(v: String) { subLangs.value = v; prefs?.edit()?.putString("sub_langs", v)?.apply() }
    fun setHideSecs(v: Int) { hideSecs.value = v; prefs?.edit()?.putInt("hide_secs", v)?.apply() }
    fun setLongSpeed(v: Float) { longSpeed.value = v; prefs?.edit()?.putFloat("long_speed", v)?.apply() }
    fun setAutoPip(v: Boolean) { autoPip.value = v; prefs?.edit()?.putBoolean("auto_pip", v)?.apply() }
    fun setHeadsetPause(v: Boolean) { headsetPause.value = v; prefs?.edit()?.putBoolean("headset_pause", v)?.apply() }
    fun setAudioFocus(v: Boolean) { audioFocus.value = v; prefs?.edit()?.putBoolean("audio_focus", v)?.apply() }
    fun setContinueBtn(v: Boolean) { continueBtn.value = v; prefs?.edit()?.putBoolean("continue_btn", v)?.apply() }
    fun setContinueSecs(v: Int) { continueSecs.value = v; prefs?.edit()?.putInt("continue_secs", v)?.apply() }
}
