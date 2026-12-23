package com.unofficial.unlimcloud

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

object Notifications {
    private const val CH_TRANSFER = "transfers"
    private const val CH_DONE = "done"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CH_TRANSFER, tr("File transfers", "ফাইল স্থানান্তর"), NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_DONE, tr("Completed downloads", "সম্পন্ন ডাউনলোড"), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    /** চলমান আপলোড/ডাউনলোডের স্থায়ী নোটিফিকেশন (foreground service-এর জন্য)। */
    fun transfer(ctx: Context, uploads: Int, downloads: Int, progressPercent: Int, speed: Long = 0L, preview: Pair<Int, Int>? = null): Notification {
        val parts = ArrayList<String>()
        if (uploads > 0) parts.add(tr("Uploads: $uploads", "$uploads আপলোড"))
        if (downloads > 0) parts.add(tr("Downloads: $downloads", "$downloads ডাউনলোড"))
        val base = if (parts.isEmpty()) tr("Preparing…", "প্রস্তুত হচ্ছে…") else parts.joinToString(" • ") + tr(" in progress", " চলছে")
        val previewText = preview?.let { tr("Preview (Thumbnail, seek-sheet, album art) uploading • ${it.first}/${it.second} done", "প্রিভিউ (থাম্বনেইল, সিক-শিট, অ্যালবাম আর্ট) আপলোড হচ্ছে • ${it.first}/${it.second} শেষ") }
        val text = if (parts.isEmpty() && previewText != null) previewText else if (speed > 0L) base + " • " + formatSize(speed) + "/s" else base

        val openApp = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelAll = PendingIntent.getService(
            ctx, 1,
            Intent(ctx, TransferService::class.java).setAction(TransferService.ACTION_CANCEL_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(ctx, CH_TRANSFER)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("Unlim Cloud")
            .setContentText(text)
            .setProgress(100, if (parts.isEmpty() && preview != null) (preview.first * 100 / preview.second.coerceAtLeast(1)) else progressPercent.coerceIn(0, 100), parts.isEmpty() && preview == null)
            .apply { if (previewText != null && parts.isNotEmpty()) setSubText(previewText) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .addAction(0, tr("Cancel all", "সব বাতিল"), cancelAll)
            .build()
    }

    /** একটি ডাউনলোড শেষ হলে সাধারণ নোটিফিকেশন। */
    @SuppressLint("MissingPermission")
    fun done(ctx: Context, title: String, text: String) {
        try {
            ensureChannels(ctx)
            val openApp = PendingIntent.getActivity(
                ctx, 2, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(ctx, CH_DONE)
                .setSmallIcon(R.drawable.ic_stat_done)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(openApp)
                .build()
            NotificationManagerCompat.from(ctx).notify(text.hashCode(), n)
        } catch (e: Exception) {
            // নোটিফিকেশনের অনুমতি না থাকলে চুপচাপ বাদ
        }
    }
}
