package com.unofficial.unlimcloud

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.PlayerView
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

private val VIDEO_EXT = setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp", "ts", "mts", "m2ts")

/** অ্যাপের ভেতরে স্ট্রিম করে চালানো যায় এমন ভিডিও কি না (এক্সটেনশন দেখে) */
fun CloudFile.isVideo(): Boolean = name.substringAfterLast('.', "").lowercase() in VIDEO_EXT

fun launchPlayer(ctx: Context, f: CloudFile) {
    ctx.startActivity(
        Intent(ctx, PlayerActivity::class.java)
            .putExtra("fileId", f.fileId)
            .putExtra("messageId", f.messageId)
            .putExtra("name", f.name)
            .putExtra("size", f.size)
    )
}

/**
 * TDLib ফাইলকে ExoPlayer-এর কাছে "স্ট্রিম" হিসেবে দেয়।
 * ডাউনলোড শেষ হওয়ার অপেক্ষা না করে, যতটুকু অংশ এসেছে ততটুকু পড়ে চালানো শুরু হয়।
 * সিক করলে নতুন অফসেট থেকে ডাউনলোড শুরু হয়।
 */
@UnstableApi
class TdDataSource : BaseDataSource(true) {
    private var uri: Uri? = null
    private var fileId = 0
    private var raf: RandomAccessFile? = null
    private var position = 0L
    private var bytesRemaining = 0L
    private var availableEnd = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val u = dataSpec.uri
        uri = u
        fileId = u.lastPathSegment?.toIntOrNull() ?: throw IOException("Invalid td uri")
        val info = TdManager.fileInfo(fileId) ?: throw IOException("TDLib file not found")
        val size = if (info.size.toLong() > 0L) info.size.toLong() else info.expectedSize.toLong()
        if (size <= 0L) throw IOException("Unknown file size")
        position = dataSpec.position
        if (position < 0L || position > size) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            minOf(dataSpec.length, size - position)
        } else {
            size - position
        }
        availableEnd = position
        TdManager.streamFrom(fileId, position)
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), bytesRemaining).toInt()
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            if (position >= availableEnd) {
                availableEnd = position + TdManager.prefixSize(fileId, position)
            }
            val avail = availableEnd - position
            if (avail > 0L) {
                var f = raf
                if (f == null) {
                    f = openRaf()
                    raf = f
                }
                if (f != null) {
                    val n = minOf(want.toLong(), avail).toInt()
                    f.seek(position)
                    val r = f.read(buffer, offset, n)
                    if (r > 0) {
                        position += r
                        bytesRemaining -= r
                        bytesTransferred(r)
                        return r
                    }
                    availableEnd = position
                }
            }
            shortSleep()
        }
    }

    private fun openRaf(): RandomAccessFile? {
        val path = TdManager.fileInfo(fileId)?.local?.path ?: return null
        if (path.isEmpty()) return null
        val file = File(path)
        return if (file.exists()) RandomAccessFile(file, "r") else null
    }

    private fun shortSleep() {
        try {
            Thread.sleep(40)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        }
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            raf?.close()
        } catch (e: IOException) {
            // গুরুত্বপূর্ণ নয়
        }
        raf = null
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}

@UnstableApi
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var topBar: LinearLayout
    private lateinit var errorBox: LinearLayout
    private lateinit var prefs: SharedPreferences
    private var fileId = 0
    private var messageId = 0L
    private var fileName = ""
    private var fileSize = 0L
    private var inPip = false
    private var failed = false
    private var seekSheet: SeekSheet? = null
    private lateinit var previewBox: LinearLayout
    private lateinit var previewImage: android.widget.ImageView
    private lateinit var previewTime: TextView

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TdManager.init(applicationContext)
        prefs = getSharedPreferences("unlim_player", Context.MODE_PRIVATE)
        fileId = intent.getIntExtra("fileId", 0)
        messageId = intent.getLongExtra("messageId", 0L)
        fileName = intent.getStringExtra("name") ?: "video"
        fileSize = intent.getLongExtra("size", 0L)
        if (fileId == 0) {
            finish()
            return
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerView = PlayerView(this).apply {
            useController = true
            controllerShowTimeoutMs = 3000
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setBackgroundColor(Color.BLACK)
        }
        root.addView(playerView, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x66000000)
            setPadding(dp(8), dp(12), dp(16), dp(8))
        }
        val back = TextView(this).apply {
            text = "←"
            textSize = 26f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(4), dp(16), dp(4))
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = fileName
            textSize = 16f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        topBar.addView(back)
        topBar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            if (!inPip && !failed) topBar.visibility = vis else topBar.visibility = View.GONE
        })

        errorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        errorBox.addView(TextView(this).apply {
            text = "এই ভিডিও অ্যাপের ভেতরে চালানো গেল না।"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        })
        errorBox.addView(Button(this).apply {
            text = "অন্য অ্যাপে খুলুন"
            setOnClickListener {
                TdManager.download(
                    CloudFile(messageId, fileId, fileName, fileSize, 0, Kind.MEDIA),
                    DownloadAction.OPEN
                )
                finish()
            }
        })
        errorBox.addView(Button(this).apply {
            text = "বন্ধ করুন"
            setOnClickListener { finish() }
        })
        root.addView(errorBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        // সিক করার সময় ফ্রেমের ছোট প্রিভিউ (seek-sheet থেকে)
        previewImage = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_XY
        }
        previewTime = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(2))
        }
        previewBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(dp(2), dp(2), dp(2), dp(2))
            visibility = View.GONE
            addView(previewImage, LinearLayout.LayoutParams(dp(160), dp(90)))
            addView(previewTime, LinearLayout.LayoutParams(dp(160), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(
            previewBox,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )

        setContentView(root)
        startPlayer()
        hookSeekPreview()
        loadSeekSheet()
    }

    private fun loadSeekSheet() {
        if (messageId == 0L) return
        Thread {
            val sheet = try { SeekSheet.from(SidecarStore.load(messageId)) } catch (e: Exception) { null }
            runOnUiThread {
                seekSheet = sheet
                if (sheet != null) {
                    val w = dp(160)
                    previewImage.layoutParams = LinearLayout.LayoutParams(w, w * sheet.th / sheet.tw)
                }
            }
        }.start()
    }

    private fun hookSeekPreview() {
        val tb = playerView.findViewById<androidx.media3.ui.DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress) ?: return
        tb.addListener(object : androidx.media3.ui.TimeBar.OnScrubListener {
            override fun onScrubStart(timeBar: androidx.media3.ui.TimeBar, position: Long) = showPreview(tb, position)
            override fun onScrubMove(timeBar: androidx.media3.ui.TimeBar, position: Long) = showPreview(tb, position)
            override fun onScrubStop(timeBar: androidx.media3.ui.TimeBar, position: Long, canceled: Boolean) {
                previewBox.visibility = View.GONE
            }
        })
    }

    private fun showPreview(tb: View, position: Long) {
        val sheet = seekSheet ?: return
        val dur = player?.duration ?: return
        if (dur <= 0L || dur == C.TIME_UNSET) return
        val tile = sheet.tileAt(position) ?: return
        previewImage.setImageBitmap(tile)
        previewTime.text = fmtDuration(position)
        previewBox.visibility = View.VISIBLE
        val parent = previewBox.parent as? View ?: return
        val loc = IntArray(2)
        val rl = IntArray(2)
        tb.getLocationOnScreen(loc)
        parent.getLocationOnScreen(rl)
        val w = dp(160) + dp(4)
        val h = dp(160) * sheet.th / sheet.tw + dp(30)
        val frac = (position.toFloat() / dur).coerceIn(0f, 1f)
        var x = (loc[0] - rl[0]) + frac * tb.width - w / 2f
        x = x.coerceIn(dp(8).toFloat(), (parent.width - w - dp(8)).toFloat().coerceAtLeast(dp(8).toFloat()))
        previewBox.x = x
        previewBox.y = (loc[1] - rl[1] - h - dp(8)).toFloat()
    }

    private fun startPlayer() {
        // দ্রুত শুরুর জন্য ছোট বাফারেই প্লে শুরু; বাফার ফুরোলে ২ সেকেন্ড জমিয়ে আবার চলে
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 800, 2_000)
            .build()
        val p = ExoPlayer.Builder(this).setLoadControl(loadControl).build()
        player = p
        playerView.player = p

        val factory = DataSource.Factory { TdDataSource() }
        val source = ProgressiveMediaSource.Factory(
            factory,
            DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        ).createMediaSource(MediaItem.fromUri(Uri.parse("td://file/$fileId")))

        val saved = prefs.getLong("pos_$fileId", 0L)
        p.setMediaSource(source, if (saved > 0L) saved else C.TIME_UNSET)
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                failed = true
                playerView.visibility = View.GONE
                topBar.visibility = View.GONE
                errorBox.visibility = View.VISIBLE
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) prefs.edit().remove("pos_$fileId").apply()
            }
        })
        p.prepare()
        p.playWhenReady = true
    }

    private fun hideBars() {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val p = player ?: return
        if (Build.VERSION.SDK_INT >= 26 && p.isPlaying && !failed) {
            val vs = p.videoSize
            val r = if (vs.width > 0 && vs.height > 0) vs.width.toFloat() / vs.height else 16f / 9f
            val ratio = Rational((r.coerceIn(0.5f, 2.3f) * 1000).toInt(), 1000)
            try {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build())
            } catch (e: Exception) {
                // PiP সাপোর্ট না করলে সাধারণ ভাবে ব্যাকগ্রাউন্ডে যাবে
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        playerView.useController = !isInPictureInPictureMode
        if (isInPictureInPictureMode) topBar.visibility = View.GONE
    }

    override fun onPause() {
        super.onPause()
        val p = player ?: return
        if (p.playbackState != Player.STATE_ENDED && p.currentPosition > 3000L) {
            prefs.edit().putLong("pos_$fileId", p.currentPosition).apply()
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        if (fileId != 0) TdManager.stopStreaming(fileId)
        super.onDestroy()
    }
}
