package com.unofficial.unlimcloud

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.ref.WeakReference

/** AdMob: ব্যানার (Channels ট্যাব বাদে) + অ্যাপ-ওপেন। সব কিছু লেজি; ল্যাগ এড়াতে লোড ব্যাকগ্রাউন্ডে। */
object Ads {
    const val BANNER_ID = "ca-app-pub-9799619202713705/2609986772"
    const val APP_OPEN_ID = "ca-app-pub-9799619202713705/7295337244"
    val BANNER_HEIGHT = 50.dp

    /** সম্মতি (UMP) শেষে ও SDK চালু হলে true */
    val ready = MutableStateFlow(false)
    /** ব্যানার সত্যিই লোড হলে true (তখনই জায়গা রাখা হয়) */
    val bannerLoaded = MutableStateFlow(false)

    private var started = false
    @Volatile private var initing = false
    private var appOpen: AppOpenAd? = null
    private var appOpenTime = 0L
    private var loading = false
    private var showing = false
    private var stopAt = 0L
    private var wantShow = false
    private var deadline = 0L
    private var actRef: WeakReference<Activity>? = null

    fun start(activity: Activity) {
        actRef = WeakReference(activity)
        if (started) return
        started = true
        val info = UserMessagingPlatform.getConsentInformation(activity)
        val after = {
            if (info.canRequestAds() && !ready.value && !initing) {
                initing = true
                Thread {
                    try { MobileAds.initialize(activity.applicationContext) } catch (_: Throwable) {}
                    ready.value = true
                    activity.runOnUiThread { loadAppOpen(activity.applicationContext) }
                }.start()
            }
        }
        try {
            info.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { after() }
            }, { after() })
        } catch (_: Throwable) { after() }
        // আগের সম্মতি থাকলে সঙ্গে সঙ্গে চালু
        after()
    }

    fun onStart(activity: Activity) {
        actRef = WeakReference(activity)
        val now = System.currentTimeMillis()
        val cold = stopAt == 0L
        if (cold) { wantShow = true; deadline = now + 6000 }
        else if (now - stopAt > 30_000) { wantShow = true; deadline = now + 3000 }
        tryShow()
    }

    fun onStop() { stopAt = System.currentTimeMillis() }

    private fun loadAppOpen(ctx: Context) {
        if (loading || appOpen != null || !ready.value) return
        loading = true
        try {
            AppOpenAd.load(ctx, APP_OPEN_ID, AdRequest.Builder().build(), object : AppOpenAd.AppOpenAdLoadCallback() {
                override fun onAdLoaded(ad: AppOpenAd) {
                    loading = false; appOpen = ad; appOpenTime = System.currentTimeMillis()
                    tryShow()
                }
                override fun onAdFailedToLoad(e: LoadAdError) { loading = false }
            })
        } catch (_: Throwable) { loading = false }
    }

    private fun tryShow() {
        val ad = appOpen ?: return
        val act = actRef?.get() ?: return
        if (!wantShow || showing || System.currentTimeMillis() > deadline) return
        if (System.currentTimeMillis() - appOpenTime > 4 * 3600_000L) { appOpen = null; loadAppOpen(act.applicationContext); return }
        wantShow = false
        showing = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() { showing = false; appOpen = null; loadAppOpen(act.applicationContext) }
            override fun onAdFailedToShowFullScreenContent(e: com.google.android.gms.ads.AdError) { showing = false; appOpen = null; loadAppOpen(act.applicationContext) }
        }
        try { ad.show(act) } catch (_: Throwable) { showing = false }
    }
}

/** স্ট্যান্ডার্ড ব্যানার (320x50). SDK প্রস্তুত না হওয়া পর্যন্ত কিছুই আঁকে না। */
@Composable
fun AdBanner(modifier: Modifier = Modifier) {
    val ready by Ads.ready.collectAsState()
    if (!ready) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val view = remember {
        AdView(ctx).apply {
            setAdSize(AdSize.BANNER)
            adUnitId = Ads.BANNER_ID
            adListener = object : AdListener() {
                override fun onAdLoaded() { Ads.bannerLoaded.value = true }
                override fun onAdFailedToLoad(e: LoadAdError) { Ads.bannerLoaded.value = false }
            }
        }
    }
    LaunchedEffect(view) { try { view.loadAd(AdRequest.Builder().build()) } catch (_: Throwable) {} }
    DisposableEffect(view) {
        onDispose { try { view.destroy() } catch (_: Throwable) {}; Ads.bannerLoaded.value = false }
    }
    AndroidView(factory = { view }, modifier = modifier.fillMaxWidth().height(Ads.BANNER_HEIGHT))
}
