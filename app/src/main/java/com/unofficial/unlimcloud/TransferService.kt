package com.unofficial.unlimcloud

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * আপলোড/ডাউনলোড চলাকালীন অ্যাপ ব্যাকগ্রাউন্ডে গেলেও প্রসেস বাঁচিয়ে রাখে।
 * কোনো স্থানান্তর না থাকলে নিজে থেকেই বন্ধ হয়ে যায়।
 */
class TransferService : Service() {

    companion object {
        const val ACTION_CANCEL_ALL = "com.unofficial.unlimcloud.CANCEL_ALL"
        private const val NOTIF_ID = 1001
    }

    private var lastNotify = 0L
    private val startedAt = SystemClock.elapsedRealtime()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannels(this)
        val first = Notifications.transfer(this, 0, 0, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, first)
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        scope.launch {
            kotlinx.coroutines.flow.combine(TdManager.transfers, MetaPipeline.progress) { a, b -> a to b }.collect { (map, pg) ->
                if (map.isEmpty() && pg.second == 0) {
                    // কিল হওয়ার পর সিস্টেম সার্ভিস ফিরিয়ে আনলে আপলোড পুনরুদ্ধারের জন্য কিছুক্ষণ অপেক্ষা
                    if (UploadJournal.all().isNotEmpty() && SystemClock.elapsedRealtime() - startedAt < 180_000L) return@collect
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    if (nowMs - lastNotify < 1000L) return@collect   // নোটিফিকেশন সর্বোচ্চ ১ বার/সেকেন্ড
                    lastNotify = nowMs
                    val uploads = map.values.count { it.upload }
                    val downloads = map.size - uploads
                    val avg = if (map.isEmpty()) 0 else (map.values.map { it.progress }.average() * 100).toInt()
                    val spd = map.values.sumOf { if (it.state == TState.ACTIVE && !it.preparing) it.speed else 0L }
                    nm.notify(NOTIF_ID, Notifications.transfer(this@TransferService, uploads, downloads, avg, spd, if (pg.second > 0) pg else null))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_ALL) TdManager.cancelAll()
        // intent == null: প্রসেস কিল হওয়ার পর সিস্টেম সার্ভিস ফিরিয়েছে -> TdManager চালু হলে আপলোড নিজে থেকেই চলতে থাকবে
        if (intent == null) {
            TdManager.init(applicationContext)
            scope.launch {
                kotlinx.coroutines.delay(185_000L)
                if (TdManager.transfers.value.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
