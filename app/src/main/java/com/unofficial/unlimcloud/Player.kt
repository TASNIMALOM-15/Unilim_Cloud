package com.unofficial.unlimcloud

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import androidx.activity.OnBackPressedCallback
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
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

/** প্লেয়ারের Next/Previous-এর জন্য বর্তমান লিস্টের ভিডিও (মেমরিতে) */
object PlayQueue {
    var items: List<CloudFile> = emptyList()
}

fun launchPlayer(ctx: Context, f: CloudFile, queue: List<CloudFile> = listOf(f), startMs: Long = 0L) {
    PlayQueue.items = queue
    InlinePlayer.stop()   // ফুল স্ক্রিন প্লেয়ার খুললে ইনলাইন/মিনি প্লেয়ার বন্ধ
    InlinePlayer.pendingReturn = null
    ctx.startActivity(
        Intent(ctx, PlayerActivity::class.java)
            .putExtra("fileId", f.fileId)
            .putExtra("messageId", f.messageId)
            .putExtra("name", f.name)
            .putExtra("size", f.size)
            .putExtra("enc", f.enc)
            .putExtra("startMs", startMs)
    )
}

/**
 * TDLib ফাইলকে ExoPlayer-এর কাছে "স্ট্রিম" হিসেবে দেয়।
 * ডাউনলোড শেষ হওয়ার অপেক্ষা না করে, যতটুকু অংশ এসেছে ততটুকু পড়ে চালানো শুরু হয়।
 * সিক করলে নতুন অফসেট থেকে ডাউনলোড শুরু হয়।
 */
const val STREAM_WINDOW = 12L * 1024 * 1024

@UnstableApi
class TdDataSource : BaseDataSource(true) {
    private var uri: Uri? = null
    private var fileId = 0
    private var raf: RandomAccessFile? = null
    private var position = 0L
    private var bytesRemaining = 0L
    private var availableEnd = 0L
    private var winEnd = 0L
    private var fileSize = 0L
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
        fileSize = size
        winEnd = position + STREAM_WINDOW
        TdManager.streamFrom(fileId, position, STREAM_WINDOW)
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
            if (position + STREAM_WINDOW / 2 > winEnd && winEnd < fileSize) {
                winEnd = position + STREAM_WINDOW
                TdManager.streamFrom(fileId, position, STREAM_WINDOW)
            }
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
            Thread.sleep(15)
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
    private var enc = false
    private var inPip = false
    private var failed = false
    private var safeMode = false
    private lateinit var errorDetail: TextView
    private var seekSheet: SeekSheet? = null
    private lateinit var previewBox: LinearLayout
    private lateinit var previewImage: android.widget.ImageView
    private lateinit var previewTime: TextView

    private lateinit var gestureHud: TextView
    private lateinit var gestures: GestureDetector
    private val hudHide = Runnable { gestureHud.visibility = View.GONE }
    private var gMode = 0            // 0 নেই, 1 ব্রাইটনেস, 2 ভলিউম, 3 উপেক্ষা
    private var gValue = 0f
    private var tapAccumMs = 0L
    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var aspectBtn: android.widget.ImageView
    private var aspect = 0
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var seekStart = 0L
    private var locked = false
    private lateinit var lockOverlay: android.widget.ImageView
    private val lockHide = Runnable { lockOverlay.visibility = View.GONE }
    private var rotation = 0
    private var enhancer: LoudnessEnhancer? = null
    private var boostPct = 0
    private var speed = 1f
    private var mirror = false
    private lateinit var continueView: TextView
    @Volatile private var subDelayMs = 0
    private val extSubs = ArrayList<MediaItem.SubtitleConfiguration>()
    private val extFiles = ArrayList<File>()
    private var pendingSubLabel: String? = null
    private var pickingFile = false
    private val subPicker = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        pickingFile = false
        if (uri != null) addExternalSub(uri)
    }
    private val audioDelay = AudioDelayProcessor()
    private var audioDelayMs = 0
    private var playMode = 3
    private lateinit var nightView: View
    private var queue: List<CloudFile> = emptyList()
    private var curIndex = 0
    private lateinit var titleView: TextView
    private lateinit var speedBtn: TextView
    private var seekTarget = 0L
    private var tapAccumAt = 0L

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** গ্যালারির ৩-ডট মেনুর মতো গ্লাস: ২৬dp গোলাকার স্বচ্ছ টিন্ট, শুধু বক্সের পেছনে ব্লার (API 31+) */
    private fun android.app.AlertDialog.glass(): android.app.AlertDialog {
        val w = window ?: return this
        val night = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val blur = android.os.Build.VERSION.SDK_INT >= 31 && w.windowManager.isCrossWindowBlurEnabled
        val alpha = if (blur) 0x99 else 0xF2
        w.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(26).toFloat(); setColor((alpha shl 24) or (if (night) 0x3A3A3D else 0xF4F4F6))
        })
        if (android.os.Build.VERSION.SDK_INT >= 31) w.setBackgroundBlurRadius(dp(22))
        w.setLayout(minOf(resources.displayMetrics.widthPixels - dp(56), dp(420)), android.view.WindowManager.LayoutParams.WRAP_CONTENT)
        w.setDimAmount(0.15f)
        return this
    }

    private fun iconBtn(icon: Array<String>, onClick: () -> Unit): android.widget.ImageView =
        android.widget.ImageView(this).apply {
            setImageDrawable(LucideDrawable(icon, Color.WHITE))
            val pad = (dp(PLAYER_HIT_DP) - dp(PLAYER_ICON_DP)) / 2
            setPadding(pad, pad, pad, pad)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(PLAYER_HIT_DP), dp(PLAYER_HIT_DP))
            setOnClickListener { onClick() }
        }

    private fun lucide(icon: Array<String>, color: Int, sizeDp: Int): Drawable =
        LucideDrawable(icon, color).apply { val px = dp(sizeDp); setBounds(0, 0, px, px) }

    /** ডায়ালগের তালিকার প্রতিটি লাইনের আগে Lucide আইকন */
    private fun iconItems(labels: List<String>, icons: List<Array<String>?>): android.widget.ListAdapter =
        object : android.widget.ArrayAdapter<String>(this, android.R.layout.select_dialog_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                val ic = icons.getOrNull(position)
                v.setCompoundDrawablesRelative(if (ic != null) lucide(ic, v.currentTextColor, 20) else null, null, null, null)
                v.compoundDrawablePadding = dp(14)
                return v
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TdManager.init(applicationContext)
        prefs = getSharedPreferences("unlim_player", Context.MODE_PRIVATE)
        fileId = intent.getIntExtra("fileId", 0)
        messageId = intent.getLongExtra("messageId", 0L)
        fileName = intent.getStringExtra("name") ?: "video"
        fileSize = intent.getLongExtra("size", 0L)
        enc = intent.getBooleanExtra("enc", false)
        if (fileId == 0 || (enc && EncVault.keys == null)) {
            finish()
            return
        }

        queue = PlayQueue.items.filter { it.enc == enc }
        if (queue.none { it.messageId == messageId }) {
            queue = listOf(CloudFile(messageId, fileId, fileName, fileSize, 0, Kind.MEDIA, enc = enc))
        }
        curIndex = queue.indexOfFirst { it.messageId == messageId }.coerceAtLeast(0)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerView = (layoutInflater.inflate(R.layout.pp_player_view, null) as PlayerView).apply {
            useController = true
            controllerShowTimeoutMs = 3000
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setBackgroundColor(Color.BLACK)
        }
        root.addView(playerView, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        // PerfectPlayer-এর মতো উপরের বার
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        fun top(res: Int, start: Int, onClick: () -> Unit) {
            val v = android.widget.ImageView(this).apply {
                setImageResource(res)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener { onClick() }
            }
            topBar.addView(v, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(start) })
        }
        top(R.drawable.pp_arrow_left, 0) { finish() }
        titleView = TextView(this).apply {
            text = fileName
            textSize = 16f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        topBar.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16); marginEnd = dp(8) })
        topBar.addView(TextView(this).apply {
            text = "HW"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setOnClickListener {
                if (!safeMode) {
                    safeMode = true
                    restartInSafeMode(player?.currentPosition ?: 0L)
                    text = "SW"
                }
            }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        top(R.drawable.pp_audio_track, 8) { showAudioDialog() }
        top(R.drawable.pp_subtitle_track, 8) { showSubtitleDialog() }
        top(R.drawable.pp_playlist, 8) { showPlaylistDialog() }
        top(R.drawable.pp_more, 8) { showMoreDialog() }
        root.addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // মাঝের ও নিচের কন্ট্রোল (res/layout/pp_controls.xml)
        fun bind(id: Int, onClick: () -> Unit) {
            playerView.findViewById<View>(id).setOnClickListener { playerView.showController(); onClick() }
        }
        bind(R.id.pp_play) { androidx.media3.common.util.Util.handlePlayPauseButtonAction(player) }
        bind(R.id.pp_prev) { player?.seekToPrevious() }
        bind(R.id.pp_next) { player?.seekToNext() }
        bind(R.id.pp_bar_prev) { player?.seekToPrevious() }
        bind(R.id.pp_bar_next) { player?.seekToNext() }
        bind(R.id.pp_lock) { lockScreen() }
        bind(R.id.pp_scale) { cycleAspect() }
        bind(R.id.pp_pip) { enterPip() }
        bind(R.id.pp_loop) { showPlayModeDialog() }
        bind(R.id.pp_speed) { showSpeedDialog() }
        bind(R.id.pp_rotate) { cycleRotation() }
        bind(R.id.pp_bookmark) { showBookmarks() }
        bind(R.id.pp_shot) { takeShot() }
        bind(R.id.pp_chevron) { placeSkips(!prefs.getBoolean("skipRight", false)) }
        placeSkips(prefs.getBoolean("skipRight", false))
        aspectBtn = playerView.findViewById(R.id.pp_scale)
        speedBtn = playerView.findViewById(R.id.pp_speed)
        playerView.findViewById<androidx.media3.ui.PlayerControlView>(androidx.media3.ui.R.id.exo_controller)?.isAnimationEnabled = false
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            if (!inPip && !failed && !locked) topBar.visibility = vis else topBar.visibility = View.GONE
        })

        errorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        errorBox.addView(TextView(this).apply {
            text = tr("This video could not be played in the app.", "এই ভিডিও অ্যাপের ভেতরে চালানো গেল না।")
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        })
        errorDetail = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFBBBBBB.toInt())
            setPadding(0, dp(12), 0, dp(12))
            setTextIsSelectable(true)
        }
        errorBox.addView(errorDetail)
        errorBox.addView(Button(this).apply {
            text = tr("Open in another app", "অন্য অ্যাপে খুলুন")
            setOnClickListener {
                TdManager.download(
                    CloudFile(messageId, fileId, fileName, fileSize, 0, Kind.MEDIA, enc = enc),
                    DownloadAction.OPEN
                )
                finish()
            }
        })
        errorBox.addView(Button(this).apply {
            text = tr("Close", "বন্ধ করুন")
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
            addView(previewImage, LinearLayout.LayoutParams(dp(200), dp(113)))
            addView(previewTime, LinearLayout.LayoutParams(dp(200), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(
            previewBox,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )

        gestureHud = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
            setBackgroundColor(0xAA000000.toInt())
            setPadding(dp(16), dp(8), dp(16), dp(8))
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(
            gestureHud,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
        PlayerSettings.init(applicationContext)
        lockOverlay = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.pp_lock)
            setBackgroundColor(0xAA000000.toInt())
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
            setOnClickListener { unlockScreen() }
        }
        root.addView(
            lockOverlay,
            FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER_VERTICAL or Gravity.START).apply { leftMargin = dp(24) }
        )
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (locked) flashLock() else finish()
            }
        })
        continueView = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xE6222222.toInt())
                cornerRadius = dp(22).toFloat()
            }
            visibility = View.GONE
        }
        root.addView(
            continueView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START)
                .apply { leftMargin = dp(24); bottomMargin = dp(110) }
        )
        nightView = View(this)
        playerView.overlayFrameLayout?.addView(nightView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        applyNight()
        playMode = PlayerSettings.playMode.value
        rotation = PlayerSettings.defaultRotation.value
        speed = PlayerSettings.defaultSpeed.value
        speedBtn.text = if (speed == 1f) "" else speedLabel(speed)
        applyRotation()
        aspect = PlayerSettings.defaultAspect.value
        setupGestures()
        applyAspect()
        applySubStyle()
        playerView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyTransform() }

        setContentView(root)
        val startAt = intent.getLongExtra("startMs", 0L)
        startPlayer(if (startAt > 0L) startAt else C.TIME_UNSET)
        hookSeekPreview()
        loadSeekSheet()
    }

    private fun toggleController() {
        if (playerView.isControllerFullyVisible) playerView.hideController() else playerView.showController()
    }

    private fun showHud(text: String) = showHud(null, text)

    private fun showHud(icon: Array<String>?, text: String) {
        gestureHud.text = text
        gestureHud.setCompoundDrawablesRelative(icon?.let { lucide(it, Color.WHITE, 22) }, null, null, null)
        gestureHud.compoundDrawablePadding = if (text.isEmpty()) 0 else dp(8)
        gestureHud.visibility = View.VISIBLE
        gestureHud.removeCallbacks(hudHide)
        gestureHud.postDelayed(hudHide, 700)
    }

    private fun applyNight() {
        val on = PlayerSettings.nightMode.value
        val a = when (PlayerSettings.nightIntensity.value) { 1 -> 0x40; 3 -> 0xA6; else -> 0x73 }
        nightView.setBackgroundColor(Color.argb(a, 0, 0, 0))
        nightView.visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun playModeName(m: Int): String = when (m) {
        0 -> tr("Play in order", "ক্রমানুযায়ী চালান")
        1 -> tr("Shuffle play", "শাফল প্লে")
        2 -> tr("Repeat current", "বর্তমানটি রিপিট")
        else -> tr("Stop when current ends", "বর্তমানটি শেষে থামুন")
    }

    private fun applyPlayMode() {
        val p = player ?: return
        p.shuffleModeEnabled = playMode == 1
        p.repeatMode = when (playMode) {
            1 -> Player.REPEAT_MODE_ALL
            2 -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        p.pauseAtEndOfMediaItems = playMode == 3
    }

    private fun showPlayModeDialog() {
        val names = Array(4) { playModeName(it) }
        android.app.AlertDialog.Builder(this)
            .setTitle(tr("When a video ends", "ভিডিও শেষ হলে"))
            .setSingleChoiceItems(names, playMode) { d, i ->
                playMode = i
                applyPlayMode()
                showHud(playModeName(i))
                d.dismiss()
            }
            .show().glass()
    }

    /** আগে/পরের বাটন জোড়া বাঁ বা ডান পাশে সরায় */
    private fun placeSkips(right: Boolean) {
        prefs.edit().putBoolean("skipRight", right).apply()
        val bar = playerView.findViewById<LinearLayout>(R.id.pp_bar)
        val skips = listOf(R.id.pp_bar_prev, R.id.pp_bar_next).map { bar.findViewById<View>(it) }
        val chev = bar.findViewById<android.widget.ImageView>(R.id.pp_chevron)
        skips.forEach { bar.removeView(it) }
        bar.removeView(chev)
        chev.setImageResource(if (right) R.drawable.pp_chev_left else R.drawable.pp_chev_right)
        if (right) {
            bar.addView(chev, 0)
            skips.forEach { bar.addView(it) }
        } else {
            skips.forEachIndexed { i, v -> bar.addView(v, i) }
            bar.addView(chev)
        }
    }

    private var longPressing = false
    private var abA = -1L
    private var abB = -1L
    private var abKey = ""
    private val abLoop = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (abKey != bookmarkKey()) { abA = -1L; abB = -1L; return }
            if (abB < 0L) return
            if (p.currentPosition >= abB || p.playbackState == Player.STATE_ENDED) p.seekTo(abA)
            playerView.postDelayed(this, 100)
        }
    }

    /** প্রথম চাপে A, দ্বিতীয় চাপে B, তৃতীয় চাপে বন্ধ */
    private fun cycleRepeatAb() {
        val pos = player?.currentPosition ?: return
        playerView.removeCallbacks(abLoop)
        if (abKey != bookmarkKey()) { abA = -1L; abB = -1L; abKey = bookmarkKey() }
        when {
            abA < 0L -> { abA = pos; showHud("A: " + clock(pos)) }
            abB < 0L && pos > abA -> { abB = pos; showHud("A-B ✓"); playerView.post(abLoop) }
            else -> { abA = -1L; abB = -1L; showHud("A-B ✕") }
        }
    }

    private fun stepFrame(dir: Int) {
        val p = player ?: return
        p.pause()
        val fps = p.videoFormat?.frameRate?.takeIf { it > 0f } ?: 30f
        p.seekTo((p.currentPosition + dir * kotlin.math.ceil(1000f / fps).toLong()).coerceAtLeast(0L))
    }

    private fun clock(ms: Long) = android.text.format.DateUtils.formatElapsedTime(ms / 1000)

    private fun bookmarkKey() = "bm_${fileName}_$fileSize"

    private fun showBookmarks() {
        val key = bookmarkKey()
        val list = prefs.getStringSet(key, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.sorted()
        val items = arrayOf("+ " + tr("Add bookmark", "বুকমার্ক যোগ করুন")) + list.map { clock(it) }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(tr("Bookmarks (hold to delete)", "বুকমার্ক (মুছতে চেপে ধরুন)"))
            .setItems(items) { _, i ->
                if (i == 0) {
                    val pos = player?.currentPosition ?: 0L
                    prefs.edit().putStringSet(key, (list + pos).map { it.toString() }.toSet()).apply()
                    showHud(clock(pos))
                } else player?.seekTo(list[i - 1])
            }.create()
        dialog.show()
        dialog.listView.setOnItemLongClickListener { _, _, i, _ ->
            if (i > 0) {
                prefs.edit().putStringSet(key, (list - list[i - 1]).map { it.toString() }.toSet()).apply()
                dialog.dismiss()
                showBookmarks()
            }
            true
        }
        dialog.glass()
    }

    private fun takeShot() {
        val view = playerView.videoSurfaceView as? android.view.SurfaceView
        val size = player?.videoSize
        val fail = tr("Screenshot failed", "স্ক্রিনশট নেওয়া গেল না")
        val tv = mirrorView
        if (tv != null && size != null && size.width > 0 && size.height > 0) {
            val shot = tv.getBitmap(size.width, size.height)
            showHud(if (shot != null && saveShot(shot)) tr("Screenshot saved", "স্ক্রিনশট সেভ হয়েছে") else fail)
            return
        }
        if (view == null || size == null || size.width <= 0 || size.height <= 0) { showHud(fail); return }
        val bmp = android.graphics.Bitmap.createBitmap(size.width, size.height, android.graphics.Bitmap.Config.ARGB_8888)
        android.view.PixelCopy.request(view, bmp, { result ->
            val ok = result == android.view.PixelCopy.SUCCESS && saveShot(bmp)
            showHud(if (ok) tr("Screenshot saved", "স্ক্রিনশট সেভ হয়েছে") else fail)
        }, android.os.Handler(android.os.Looper.getMainLooper()))
    }

    private fun saveShot(bmp: android.graphics.Bitmap): Boolean = try {
        val name = "shot_${System.currentTimeMillis()}.jpg"
        val out = if (android.os.Build.VERSION.SDK_INT >= 29) {
            val cv = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/UnlimCloud")
            }
            contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                ?.let { contentResolver.openOutputStream(it) }
        } else {
            File(getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), name).outputStream()
        }
        out?.use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) } ?: false
    } catch (e: Exception) {
        false
    }

    /** PerfectPlayer-এর মতো "More" প্যানেল: ল্যান্ডস্কেপে ডানে, পোর্ট্রেটে নিচে, গ্রিড আকারে */
    private fun showMoreDialog() {
        val wide = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val d = android.app.Dialog(this)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(16))
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xF01C1B1F.toInt()); cornerRadius = dp(16).toFloat() }
        }
        fun label(t: String, sp: Float) = TextView(this).apply { text = t; textSize = sp; setTextColor(Color.WHITE) }
        box.addView(label("More", 22f).apply { setPadding(dp(8), 0, 0, dp(12)) })
        val grid = android.widget.GridLayout(this).apply { columnCount = 4 }
        val cell = ((if (wide) dp(360) else resources.displayMetrics.widthPixels) - dp(32)) / 4
        fun item(res: Int, name: String, on: Boolean = false, onClick: () -> Unit) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener { d.dismiss(); onClick() }
            }
            val icon: View = if (res == 0) label("A-B", 15f).apply { gravity = Gravity.CENTER } else android.widget.ImageView(this).apply {
                setImageResource(res)
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
            icon.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(if (on) 0xFF3E5C9A.toInt() else 0x22FFFFFF)
            }
            col.addView(icon, LinearLayout.LayoutParams(dp(48), dp(48)))
            col.addView(label(name, 12f).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
            grid.addView(col, ViewGroup.LayoutParams(cell, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        item(R.drawable.pp_audio_track, "Audio") { showAudioDialog() }
        item(R.drawable.pp_subtitle_track, "Subtitle") { showSubtitleDialog() }
        item(R.drawable.pp_playlist, "Playlist") { showPlaylistDialog() }
        item(0, "A-B repeat", abA >= 0L) { cycleRepeatAb() }
        item(R.drawable.pp_chev_left, "Previous frame") { stepFrame(-1) }
        item(R.drawable.pp_chev_right, "Next frame") { stepFrame(1) }
        item(R.drawable.pp_shuffle, "Shuffle", playMode == 1) {
            playMode = if (playMode == 1) 3 else 1
            applyPlayMode()
            showHud(playModeName(playMode))
        }
        item(R.drawable.pp_loop_all, "Play mode") { showPlayModeDialog() }
        item(R.drawable.pp_flip, "Mirror", mirror) { mirror = !mirror; updateSurface() }
        item(R.drawable.pp_dark, "Night", PlayerSettings.nightMode.value) {
            PlayerSettings.setNightMode(!PlayerSettings.nightMode.value)
            applyNight()
            if (PlayerSettings.nightMode.value) showMoreDialog()
        }
        item(R.drawable.pp_vivid, "Vivid", vivid) { vivid = !vivid; updateSurface() }
        item(R.drawable.pp_sleep, "Sleep timer", sleeping) { showSleepDialog() }
        box.addView(grid)
        if (PlayerSettings.nightMode.value) {
            box.addView(label("Night strength", 12f).apply { setPadding(dp(8), dp(8), 0, 0) })
            box.addView(android.widget.SeekBar(this).apply {
                max = 2
                progress = PlayerSettings.nightIntensity.value - 1
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: android.widget.SeekBar, v: Int, user: Boolean) {
                        if (user) { PlayerSettings.setNightIntensity(v + 1); applyNight() }
                    }
                    override fun onStartTrackingTouch(bar: android.widget.SeekBar) {}
                    override fun onStopTrackingTouch(bar: android.widget.SeekBar) {}
                })
            })
        }
        d.setContentView(android.widget.ScrollView(this).apply { addView(box) })
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(if (wide) Gravity.END else Gravity.BOTTOM)
        }
        d.show()
        d.window?.setLayout(if (wide) dp(360) else ViewGroup.LayoutParams.MATCH_PARENT, if (wide) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private var vivid = false
    private var mirrorView: android.view.TextureView? = null

    /** মিরর ও ভিভিড SurfaceView-তে হয় না, তাই তখন TextureView ব্যবহার হয় */
    private fun updateSurface() {
        val p = player ?: return
        val surface = playerView.videoSurfaceView as? android.view.SurfaceView ?: return
        if (mirror || vivid) {
            val tv = mirrorView ?: android.view.TextureView(this).also {
                playerView.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_content_frame).addView(it, 1, FrameLayout.LayoutParams(-1, -1))
                mirrorView = it
            }
            p.setVideoTextureView(tv)
            surface.visibility = View.INVISIBLE
            tv.setLayerPaint(if (vivid) android.graphics.Paint().apply {
                colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(1.5f) })
            } else null)
            tv.post { applyTransform() }
        } else mirrorView?.let {
            (it.parent as ViewGroup).removeView(it)
            mirrorView = null
            surface.visibility = View.VISIBLE
            p.setVideoSurfaceView(surface)
            applyTransform()
        }
    }

    private var sleeping = false
    private val sleepStop = Runnable { sleeping = false; player?.pause() }

    private fun showSleepDialog() {
        val mins = listOf(0, 15, 30, 45, 60, 90)
        val names = mins.map { if (it == 0) tr("Off", "বন্ধ") else "$it min" }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle(tr("Sleep timer", "স্লিপ টাইমার"))
            .setItems(names) { _, i ->
                playerView.removeCallbacks(sleepStop)
                sleeping = mins[i] > 0
                if (sleeping) playerView.postDelayed(sleepStop, mins[i] * 60_000L)
                showHud(names[i])
            }
            .show().glass()
    }

    private fun codecName(mime: String?): String = when (mime) {
        null -> "?"
        "audio/mp4a-latm" -> "AAC"
        "audio/ac3" -> "AC-3"
        "audio/eac3" -> "E-AC-3"
        "audio/eac3-joc" -> "E-AC-3 JOC (Atmos)"
        "audio/true-hd" -> "TrueHD"
        "audio/vnd.dts" -> "DTS"
        "audio/vnd.dts.hd" -> "DTS-HD"
        "audio/opus" -> "Opus"
        "audio/mpeg" -> "MP3"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/raw" -> "PCM"
        else -> mime.substringAfter('/').uppercase()
    }

    private fun channelsName(n: Int): String = when (n) {
        1 -> tr("Mono", "মনো")
        2 -> tr("Stereo", "স্টেরিও")
        6 -> "5.1"
        8 -> "7.1"
        androidx.media3.common.Format.NO_VALUE -> "?"
        else -> "${n}ch"
    }

    private fun langName(f: androidx.media3.common.Format): String {
        val l = f.language
        if (l.isNullOrEmpty() || l == "und") return ""
        return try { java.util.Locale.forLanguageTag(l).getDisplayLanguage(Lang.locale) } catch (e: Exception) { l }
    }

    private fun audioLabel(n: Int, f: androidx.media3.common.Format): String {
        val parts = ArrayList<String>()
        val lang = langName(f)
        parts.add(if (lang.isNotEmpty()) lang else tr("Track $n", "ট্র্যাক $n"))
        if (!f.label.isNullOrEmpty() && f.label != lang) parts.add(f.label!!)
        parts.add(codecName(f.sampleMimeType))
        if (f.channelCount > 0) parts.add(channelsName(f.channelCount))
        if (f.sampleRate > 0) parts.add("${f.sampleRate / 1000.0} kHz")
        val br = if (f.bitrate > 0) f.bitrate else f.averageBitrate
        if (br > 0) parts.add("${br / 1000} kbps")
        return "$n. " + parts.joinToString(" • ")
    }

    private fun showAudioDialog() {
        val p = player ?: return
        val entries = ArrayList<Pair<androidx.media3.common.Tracks.Group, Int>>()
        p.currentTracks.groups.forEach { g ->
            if (g.type == C.TRACK_TYPE_AUDIO) for (i in 0 until g.length) if (g.isTrackSupported(i)) entries.add(g to i)
        }
        if (entries.isEmpty()) {
            showHud(tr("No audio track", "অডিও ট্র্যাক নেই"))
            return
        }
        val muted = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)
        val labels = ArrayList<String>()
        entries.forEachIndexed { n, e -> labels.add(audioLabel(n + 1, e.first.getTrackFormat(e.second))) }
        labels.add(tr("Off", "বন্ধ"))
        val checked = if (muted) entries.size else entries.indexOfFirst { it.first.isTrackSelected(it.second) }.coerceAtLeast(0)
        android.app.AlertDialog.Builder(this)
            .setTitle(tr("Audio track", "অডিও ট্র্যাক"))
            .setSingleChoiceItems(labels.toTypedArray(), checked) { d, w ->
                val b = p.trackSelectionParameters.buildUpon()
                if (w >= entries.size) {
                    b.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                } else {
                    val e = entries[w]
                    b.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                    b.setOverrideForType(androidx.media3.common.TrackSelectionOverride(e.first.mediaTrackGroup, e.second))
                }
                p.trackSelectionParameters = b.build()
                showHud(Lucide.Headphones, labels[w].substringAfter(". ").substringBefore(" •"))
                d.dismiss()
            }
            .setNeutralButton(tr("Info", "তথ্য")) { _, _ ->
                if (checked < entries.size) showAudioInfo(checked + 1, entries[checked].first.getTrackFormat(entries[checked].second))
            }
            .setPositiveButton(tr("Delay", "ডিলে")) { _, _ -> showDelayDialog() }
            .show().glass()
    }

    private fun showAudioInfo(n: Int, f: androidx.media3.common.Format) {
        val br = if (f.bitrate > 0) f.bitrate else f.averageBitrate
        val sb = StringBuilder()
        sb.append(tr("Track", "ট্র্যাক")).append(": ").append(n).append('\n')
        val lang = langName(f)
        if (lang.isNotEmpty()) sb.append(tr("Language", "ভাষা")).append(": ").append(lang).append(" (").append(f.language).append(")\n")
        if (!f.label.isNullOrEmpty()) sb.append(tr("Title", "শিরোনাম")).append(": ").append(f.label).append('\n')
        sb.append(tr("Codec", "কোডেক")).append(": ").append(codecName(f.sampleMimeType)).append('\n')
        if (!f.codecs.isNullOrEmpty()) sb.append("Codec string: ").append(f.codecs).append('\n')
        if (f.channelCount > 0) sb.append(tr("Channels", "চ্যানেল")).append(": ").append(channelsName(f.channelCount)).append('\n')
        if (f.sampleRate > 0) sb.append(tr("Sample rate", "স্যাম্পল রেট")).append(": ").append(f.sampleRate).append(" Hz\n")
        if (br > 0) sb.append(tr("Bitrate", "বিটরেট")).append(": ").append(br / 1000).append(" kbps\n")
        if (!f.id.isNullOrEmpty()) sb.append("ID: ").append(f.id).append('\n')
        sb.append(tr("Audio delay", "অডিও ডিলে")).append(": ").append(audioDelayMs).append(" ms")
        android.app.AlertDialog.Builder(this)
            .setTitle("ℹ " + tr("Audio track info", "অডিও ট্র্যাকের তথ্য"))
            .setMessage(sb.toString())
            .setPositiveButton("OK", null)
            .show().glass()
    }

    private val continueHide = Runnable { hideContinue() }

    private fun hideContinue() {
        continueView.removeCallbacks(continueHide)
        if (continueView.visibility != View.VISIBLE) return
        continueView.animate().alpha(0f).setDuration(250).withEndAction { continueView.visibility = View.GONE }.start()
    }

    /** আগে দেখা থাকলে "Continue watching" বাটন কিছুক্ষণ ভেসে ওঠে; ভিডিও শুরু থেকেই চলে */
    private fun offerContinue() {
        continueView.removeCallbacks(continueHide)
        continueView.animate().cancel()
        continueView.visibility = View.GONE
        if (!PlayerSettings.continueBtn.value || locked) return
        val saved = prefs.getLong("pos_$fileId", 0L)
        if (saved <= 3000L) return
        continueView.text = tr("Continue watching", "দেখা চালিয়ে যান") + "  " + fmtDuration(saved)
        continueView.setCompoundDrawablesRelative(lucide(Lucide.Play, Color.WHITE, 18), null, null, null)
        continueView.compoundDrawablePadding = dp(8)
        continueView.setOnClickListener {
            player?.seekTo(saved)
            hideContinue()
        }
        continueView.alpha = 0f
        continueView.visibility = View.VISIBLE
        continueView.animate().alpha(1f).setDuration(250).start()
        continueView.postDelayed(continueHide, PlayerSettings.continueSecs.value * 1000L)
    }

    private fun showPlaylistDialog() {
        val p = player ?: return
        if (queue.size <= 1) {
            showHud(tr("No other videos in this list", "এই লিস্টে আর কোনো ভিডিও নেই"))
            return
        }
        val cur = p.currentMediaItemIndex.coerceIn(0, queue.size - 1)
        val labels = Array(queue.size) { i ->
            val f = queue[i]
            "${i + 1}. " + f.name + "  •  " + formatSize(f.size)
        }
        val dlg = android.app.AlertDialog.Builder(this)
            .setTitle(tr("Playlist", "প্লেলিস্ট") + " (${queue.size})")
            .setSingleChoiceItems(labels, cur) { d, i ->
                if (i != cur) {
                    p.seekTo(i, C.TIME_UNSET)
                    p.playWhenReady = true
                }
                d.dismiss()
            }
            .setNegativeButton(tr("Close", "বন্ধ"), null)
            .create()
        dlg.show(); dlg.glass()
        dlg.listView?.setSelection((cur - 2).coerceAtLeast(0))
    }

    private fun showDelayAdjust(title: String, start: Int, onChange: (Int) -> Unit) {
        val step = PlayerSettings.delayStepMs.value
        var cur = start
        val value = TextView(this).apply {
            textSize = 24f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(8))
        }
        fun refresh() {
            value.text = (if (cur > 0) "+" else "") + "$cur ms"
        }
        fun set(v: Int) {
            cur = v.coerceIn(-5000, 5000)
            onChange(cur)
            refresh()
        }
        fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(btn("−$step") { set(cur - step) })
            addView(btn("+$step") { set(cur + step) })
            addView(btn(tr("Reset", "রিসেট")) { set(0) })
        }
        val hint = TextView(this).apply {
            text = tr("+ : later,  − : earlier", "+ : দেরিতে,  − : আগে")
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(value)
            addView(row)
            addView(hint)
        }
        refresh()
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(col)
            .setPositiveButton("OK", null)
            .show().glass()
    }

    private fun showDelayDialog() =
        showDelayAdjust(tr("Audio delay", "অডিও ডিলে"), audioDelayMs) {
            audioDelayMs = it
            audioDelay.setDelayMs(it)
        }

    private fun showSubDelayDialog() =
        showDelayAdjust(tr("Subtitle delay", "সাবটাইটেল ডিলে"), subDelayMs) { subDelayMs = it }

    // ---------- সাবটাইটেল

    private fun subCodec(mime: String?): String = when (mime) {
        null -> "?"
        "application/x-subrip" -> "SRT"
        "text/x-ssa" -> "ASS/SSA"
        "text/vtt", "application/x-mp4-vtt" -> "WebVTT"
        "application/pgs" -> "PGS"
        "application/dvbsubs" -> "DVB"
        "application/vobsub" -> "VobSub"
        "application/ttml+xml" -> "TTML"
        "application/x-quicktime-tx3g", "text/3gpp-tt" -> "3GPP"
        "application/cea-608", "application/cea-708" -> "CC"
        else -> mime.substringAfter('/').uppercase()
    }

    private fun textLabel(n: Int, f: androidx.media3.common.Format): String {
        val parts = ArrayList<String>()
        val lang = langName(f)
        parts.add(if (lang.isNotEmpty()) lang else tr("Track $n", "ট্র্যাক $n"))
        if (!f.label.isNullOrEmpty() && f.label != lang) parts.add(f.label!!)
        parts.add(subCodec(f.sampleMimeType))
        if (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) parts.add(tr("forced", "ফোর্সড"))
        return "$n. " + parts.joinToString(" • ")
    }

    private fun makeSource(qf: CloudFile): androidx.media3.exoplayer.source.MediaSource {
        val factory = if (enc) DataSource.Factory { VaultDataSource() } else DataSource.Factory { TdDataSource() }
        return ProgressiveMediaSource.Factory(
            factory,
            DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        ).createMediaSource(MediaItem.fromUri(Uri.parse("td://file/${qf.fileId}")))
    }

    private fun showSubtitleDialog() {
        val p = player ?: return
        val entries = ArrayList<Pair<androidx.media3.common.Tracks.Group, Int>>()
        p.currentTracks.groups.forEach { g ->
            if (g.type == C.TRACK_TYPE_TEXT) for (i in 0 until g.length) if (g.isTrackSupported(i)) entries.add(g to i)
        }
        val b = android.app.AlertDialog.Builder(this).setTitle(tr("Subtitles", "সাবটাইটেল"))
        if (entries.isEmpty()) {
            b.setMessage(tr("No embedded subtitles in this video. You can add a subtitle file.", "এই ভিডিওতে ভেতরের সাবটাইটেল নেই। সাবটাইটেল ফাইল যোগ করতে পারো।"))
        } else {
            val muted = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            val labels = ArrayList<String>()
            entries.forEachIndexed { n, e -> labels.add(textLabel(n + 1, e.first.getTrackFormat(e.second))) }
            labels.add(tr("Off", "বন্ধ"))
            val sel = entries.indexOfFirst { it.first.isTrackSelected(it.second) }
            val checked = if (muted || sel < 0) entries.size else sel
            b.setSingleChoiceItems(labels.toTypedArray(), checked) { d, w ->
                selectText(entries, w)
                showHud(Lucide.MessageSquare, labels[w].substringAfter(". ").substringBefore(" •"))
                d.dismiss()
            }
        }
        b.setPositiveButton(tr("Delay", "ডিলে")) { _, _ -> showSubDelayDialog() }
        b.setNeutralButton(tr("File", "ফাইল")) { _, _ ->
            pickingFile = true
            subPicker.launch(arrayOf("*/*"))
        }
        b.setNegativeButton(tr("Encoding", "এনকোডিং") + ": " + PlayerSettings.subEncoding.value) { _, _ -> showEncodingDialog() }
        b.show().glass()
    }

    private fun selectText(entries: List<Pair<androidx.media3.common.Tracks.Group, Int>>, w: Int) {
        val p = player ?: return
        val tb = p.trackSelectionParameters.buildUpon()
        if (w >= entries.size) {
            tb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val e = entries[w]
            tb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            tb.setOverrideForType(androidx.media3.common.TrackSelectionOverride(e.first.mediaTrackGroup, e.second))
        }
        p.trackSelectionParameters = tb.build()
    }

    private fun showEncodingDialog() {
        val list = SUB_ENCODINGS.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle(tr("Subtitle file encoding", "সাবটাইটেল ফাইলের এনকোডিং"))
            .setSingleChoiceItems(list, list.indexOf(PlayerSettings.subEncoding.value)) { d, i ->
                PlayerSettings.setSubEncoding(list[i])
                showHud(Lucide.MessageSquare, list[i])
                d.dismiss()
            }
            .show().glass()
    }

    private fun addExternalSub(uri: Uri) {
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@Thread
                if (bytes.size > 8_000_000) throw IOException("too large")
                var name = "subtitle.srt"
                try {
                    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) name = c.getString(0) ?: name
                    }
                } catch (e: Exception) { }
                val cs = try { java.nio.charset.Charset.forName(PlayerSettings.subEncoding.value) } catch (e: Exception) { Charsets.UTF_8 }
                val text = when {
                    bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                        String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
                    bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                        String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
                    bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                        String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
                    else -> String(bytes, cs)
                }
                val ext = name.substringAfterLast('.', "srt").lowercase()
                val mime = when (ext) {
                    "vtt" -> "text/vtt"
                    "ass", "ssa" -> "text/x-ssa"
                    "ttml", "xml", "dfxp" -> "application/ttml+xml"
                    else -> "application/x-subrip"
                }
                val tag = name.substringBeforeLast('.').substringAfterLast('.')
                val lang = if (tag.length in 2..3 && tag.all { it.isLetter() }) tag.lowercase() else null
                val file = File(cacheDir, "ext_sub_${System.nanoTime()}.$ext")
                file.writeText(text, Charsets.UTF_8)
                extFiles.add(file)
                val cfg = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                    .setMimeType(mime)
                    .setLanguage(lang)
                    .setLabel(name)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
                runOnUiThread {
                    extSubs.add(cfg)
                    pendingSubLabel = name
                    rebuildCurrentSource()
                    showHud(Lucide.MessageSquare, tr("Subtitle added", "সাবটাইটেল যোগ হয়েছে"))
                }
            } catch (e: Exception) {
                runOnUiThread { showHud(Lucide.TriangleAlert, tr("Could not load subtitle", "সাবটাইটেল লোড হয়নি")) }
            }
        }.start()
    }

    private fun rebuildCurrentSource() {
        val p = player ?: return
        val idx = p.currentMediaItemIndex
        val f = queue.getOrNull(idx) ?: return
        val pos = p.currentPosition
        val play = p.playWhenReady
        val dsf = androidx.media3.datasource.DefaultDataSource.Factory(this)
        val subs = extSubs.map {
            androidx.media3.exoplayer.source.SingleSampleMediaSource.Factory(dsf).createMediaSource(it, C.TIME_UNSET)
        }
        val merged = androidx.media3.exoplayer.source.MergingMediaSource(makeSource(f), *subs.toTypedArray())
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        p.addMediaSource(idx + 1, merged)
        p.removeMediaItem(idx)
        p.seekTo(idx, pos)
        p.playWhenReady = play
    }

    private fun applySubStyle() {
        val sv = playerView.subtitleView ?: return
        sv.setApplyEmbeddedStyles(false)
        sv.setApplyEmbeddedFontSizes(false)
        sv.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, PlayerSettings.subSize.value)
        sv.setBottomPaddingFraction(PlayerSettings.subPos.value)
        val fam = when (PlayerSettings.subFont.value) {
            1 -> "sans-serif"
            2 -> "serif"
            3 -> "monospace"
            4 -> "casual"
            else -> null
        }
        val bold = PlayerSettings.subBold.value
        val italic = PlayerSettings.subItalic.value
        val st = when {
            bold && italic -> android.graphics.Typeface.BOLD_ITALIC
            bold -> android.graphics.Typeface.BOLD
            italic -> android.graphics.Typeface.ITALIC
            else -> android.graphics.Typeface.NORMAL
        }
        val bg = PlayerSettings.subBg.value
        sv.setStyle(
            androidx.media3.ui.CaptionStyleCompat(
                PlayerSettings.subColor.value,
                bg,
                Color.TRANSPARENT,
                if ((bg ushr 24) == 0) androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE else androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_NONE,
                Color.BLACK,
                android.graphics.Typeface.create(fam, st)
            )
        )
    }

    private fun updateHdr() {
        if (Build.VERSION.SDK_INT < 26) return
        val ci = player?.videoFormat?.colorInfo
        val isHdr = ci != null && (ci.colorTransfer == C.COLOR_TRANSFER_ST2084 || ci.colorTransfer == C.COLOR_TRANSFER_HLG)
        val on = isHdr && PlayerSettings.hdrMode.value
        window.colorMode = if (on) android.content.pm.ActivityInfo.COLOR_MODE_HDR else android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT
        if (on) showHud(Lucide.Sun, "HDR")
    }

    private fun setSpeed(v: Float) {
        speed = v
        player?.setPlaybackSpeed(v)
        speedBtn.text = if (v == 1f) "" else speedLabel(v)
        if (PlayerSettings.rememberSpeed.value) PlayerSettings.setDefaultSpeed(v)
        showHud(Lucide.Zap, speedLabel(v))
    }

    private fun showSpeedDialog() {
        val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)
        val labels = speeds.map { speedLabel(it) }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle(tr("Playback speed", "প্লেব্যাক স্পিড"))
            .setSingleChoiceItems(labels, speeds.indexOfFirst { it == speed }) { d, i ->
                setSpeed(speeds[i])
                d.dismiss()
            }
            .show().glass()
    }

    private fun rotationName(): String = when (rotation) {
        1 -> tr("Landscape", "ল্যান্ডস্কেপ")
        2 -> tr("Portrait", "পোর্ট্রেট")
        else -> tr("Auto rotate", "অটো রোটেট")
    }

    private fun applyRotation() {
        requestedOrientation = when (rotation) {
            1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }

    private fun cycleRotation() {
        rotation = (rotation + 1) % 3
        applyRotation()
        showHud(Lucide.RotateCw, rotationName())
    }

    private fun lockScreen() {
        locked = true
        playerView.hideController()
        playerView.useController = false
        topBar.visibility = View.GONE
        gMode = 3
        showHud(Lucide.Lock, tr("Locked", "লক করা হয়েছে"))
    }

    private fun unlockScreen() {
        locked = false
        lockOverlay.removeCallbacks(lockHide)
        lockOverlay.visibility = View.GONE
        playerView.useController = !inPip
        playerView.showController()
    }

    private fun flashLock() {
        lockOverlay.visibility = View.VISIBLE
        lockOverlay.removeCallbacks(lockHide)
        lockOverlay.postDelayed(lockHide, 2500)
    }

    private fun setBoost(pct: Int) {
        boostPct = pct
        try {
            if (enhancer == null) {
                val id = player?.audioSessionId ?: 0
                if (pct <= 0 || id == 0) return
                enhancer = LoudnessEnhancer(id)
            }
            val e = enhancer ?: return
            e.setTargetGain((2000.0 * Math.log10(1.0 + pct / 100.0)).toInt())
            e.enabled = pct > 0
        } catch (ex: Exception) {
            enhancer = null
        }
    }

    private fun releaseEnhancer() {
        try { enhancer?.release() } catch (ex: Exception) { }
        enhancer = null
    }

    private fun aspectName(): String = when (aspect) {
        0 -> tr("Fit", "ফিট")
        1 -> tr("Crop", "ক্রপ")
        2 -> tr("Stretch", "স্ট্রেচ")
        else -> tr("Original", "অরিজিনাল")
    }

    private fun applyAspect() {
        playerView.resizeMode = when (aspect) {
            1 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            2 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        aspectBtn.setImageResource(when (aspect) {
            1 -> R.drawable.pp_crop_landscape
            2 -> R.drawable.pp_aspect_ratio
            3 -> R.drawable.pp_width_wide
            else -> R.drawable.pp_fit_screen
        })
        applyTransform()
    }

    private fun cycleAspect() {
        aspect = (aspect + 1) % 4
        zoom = 1f; panX = 0f; panY = 0f
        applyAspect()
        showHud(aspectName())
    }

    private fun stepZoom(d: Float) {
        zoom = (zoom + d).coerceIn(1f, 5f)
        if (zoom <= 1f) { panX = 0f; panY = 0f }
        applyTransform()
        showHud(Lucide.ZoomIn, "${(zoom * 100).toInt()}%")
    }

    /** জুম + অরিজিনাল (1:1) + প্যান — ভিডিও সারফেসে প্রয়োগ */
    private fun applyTransform() {
        val sv = mirrorView ?: playerView.videoSurfaceView ?: return
        val pw = playerView.width.toFloat()
        val ph = playerView.height.toFloat()
        var base = 1f
        if (aspect == 3) {
            val vs = player?.videoSize
            if (vs != null && vs.width > 0 && vs.height > 0 && pw > 0f && ph > 0f) {
                base = 1f / minOf(pw / vs.width, ph / vs.height)
            }
        }
        val total = base * zoom
        val maxX = ((sv.width * total - pw) / 2f).coerceAtLeast(0f)
        val maxY = ((sv.height * total - ph) / 2f).coerceAtLeast(0f)
        panX = panX.coerceIn(-maxX, maxX)
        panY = panY.coerceIn(-maxY, maxY)
        sv.scaleX = if (mirror) -total else total
        sv.scaleY = total
        sv.translationX = panX
        sv.translationY = panY
    }

    private fun setupGestures() {
        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean = PlayerSettings.pinchZoom.value
            override fun onScale(d: ScaleGestureDetector): Boolean {
                zoom = (zoom * d.scaleFactor).coerceIn(1f, 5f)
                if (zoom <= 1f) { panX = 0f; panY = 0f }
                applyTransform()
                showHud(Lucide.ZoomIn, "${(zoom * 100).toInt()}%")
                return true
            }
        })
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                gMode = 0
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                val p = player ?: return
                val v = PlayerSettings.longSpeed.value
                if (v > 0f && p.isPlaying && !locked && gMode == 0 && !scaleDetector.isInProgress) {
                    longPressing = true
                    p.setPlaybackSpeed(v)
                    showHud(speedLabel(v))
                }
            }
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (!(PlayerSettings.doubleTapSeek.value || PlayerSettings.centerPlayPause.value)) toggleController()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (PlayerSettings.doubleTapSeek.value || PlayerSettings.centerPlayPause.value) toggleController()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val seekOn = PlayerSettings.doubleTapSeek.value
                val centerOn = PlayerSettings.centerPlayPause.value
                if (!seekOn && !centerOn) return false
                val p = player ?: return true
                val w3 = playerView.width / 3f
                if (centerOn && e.x > w3 && e.x < w3 * 2f) {
                    val play = !p.playWhenReady
                    p.playWhenReady = play
                    showHud(if (play) Lucide.Play else Lucide.Pause, "")
                    return true
                }
                if (!seekOn) return true
                val forward = e.x > playerView.width / 2f
                val step = PlayerSettings.seekSeconds.value * 1000L
                val now = android.os.SystemClock.uptimeMillis()
                tapAccumMs = if (now - tapAccumAt < 1000L && (tapAccumMs > 0) == forward) tapAccumMs + (if (forward) step else -step)
                else if (forward) step else -step
                tapAccumAt = now
                var target = p.currentPosition + (if (forward) step else -step)
                val dur = p.duration
                target = if (dur != C.TIME_UNSET && dur > 0) target.coerceIn(0L, dur) else target.coerceAtLeast(0L)
                p.seekTo(target)
                val secs = Math.abs(tapAccumMs) / 1000
                showHud(if (forward) Lucide.FastForward else Lucide.Rewind, if (forward) "+${secs}s" else "-${secs}s")
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (e1 == null) return false
                if (e2.pointerCount > 1 || scaleDetector.isInProgress) return true
                if (gMode == 0) {
                    val vertical = Math.abs(e2.y - e1.y) > Math.abs(e2.x - e1.x) * 1.5f
                    val horizontal = Math.abs(e2.x - e1.x) > Math.abs(e2.y - e1.y) * 1.5f
                    val edge = e1.y < dp(32) || e1.y > playerView.height - dp(32)
                    val sideEdge = e1.x < dp(24) || e1.x > playerView.width - dp(24)
                    val left = e1.x < playerView.width / 2f
                    gMode = when {
                        zoom > 1.01f -> 5
                        horizontal && !sideEdge && PlayerSettings.horizontalSeek.value && player != null -> 4
                        !vertical || edge -> 3
                        left && PlayerSettings.brightnessSwipe.value -> 1
                        !left && PlayerSettings.volumeSwipe.value -> 2
                        else -> 3
                    }
                    if (gMode == 1) {
                        val cur = window.attributes.screenBrightness
                        gValue = if (cur >= 0f) cur else try {
                            android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
                        } catch (e: Exception) { 0.5f }
                    } else if (gMode == 2) {
                        val max0 = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        gValue = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                        if (boostPct > 0 && gValue >= max0) {
                            gValue = max0 + max0 * 0.5f * boostPct / PlayerSettings.boostMaxPct.value
                        }
                    } else if (gMode == 4) {
                        seekStart = player?.currentPosition ?: 0L
                    }
                }
                if (gMode == 5) {
                    panX -= dx
                    panY -= dy
                    applyTransform()
                    return true
                }
                if (gMode == 4) {
                    val p = player ?: return true
                    val dur = p.duration
                    val span = if (dur != C.TIME_UNSET && dur > 0) minOf(dur, 180_000L) else 180_000L
                    var t = seekStart + ((e2.x - e1.x) / playerView.width.coerceAtLeast(1) * span).toLong()
                    t = if (dur != C.TIME_UNSET && dur > 0) t.coerceIn(0L, dur) else t.coerceAtLeast(0L)
                    seekTarget = t
                    val diff = (t - seekStart) / 1000
                    showHud("${fmtDuration(t)}  (${if (diff >= 0) "+" else ""}${diff}s)")
                    return true
                }
                val h = playerView.height.toFloat().coerceAtLeast(1f)
                if (gMode == 1) {
                    gValue = (gValue + dy / h * 1.3f).coerceIn(0.01f, 1f)
                    val lp = window.attributes
                    lp.screenBrightness = gValue
                    window.attributes = lp
                    showHud(Lucide.Sun, "${(gValue * 100).toInt()}%")
                } else if (gMode == 2) {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val hp = !PlayerSettings.boostHeadphones.value && audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                        .any { it.type in intArrayOf(3, 4, 7, 8, 22, 26) }
                    val extra = if (PlayerSettings.boostEnabled.value && !hp) max * 0.5f else 0f
                    gValue = (gValue + dy / h * max * 1.3f).coerceIn(0f, max + extra)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(gValue.coerceAtMost(max.toFloat())), 0)
                    val boost = if (extra > 0f && gValue > max) ((gValue - max) / extra * PlayerSettings.boostMaxPct.value).toInt() else 0
                    if (boost != boostPct) setBoost(boost)
                    showHud(if (boost > 0) Lucide.TriangleAlert else Lucide.Volume2, if (boost > 0) "${100 + boost}%" else "${(gValue / max * 100).toInt()}%")
                }
                return true
            }
        })
        playerView.setOnTouchListener { _, ev ->
            if (locked) {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) flashLock()
                return@setOnTouchListener true
            }
            if (PlayerSettings.pinchZoom.value) scaleDetector.onTouchEvent(ev)
            gestures.onTouchEvent(ev)
            if (longPressing && (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL)) {
                longPressing = false
                player?.setPlaybackSpeed(speed)
            }
            if (ev.actionMasked == MotionEvent.ACTION_UP) {
                if (gMode == 4) player?.seekTo(seekTarget)
                gMode = 0
            } else if (ev.actionMasked == MotionEvent.ACTION_CANCEL) gMode = 0
            true
        }
    }

    private fun loadSeekSheet() {
        if (messageId == 0L) return
        Thread {
            val sheet = try { SeekSheet.from(SidecarStore.load(messageId, enc)) } catch (e: Exception) { null }
            runOnUiThread {
                seekSheet = sheet
                if (sheet != null) {
                    val w = dp(200)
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
        val w = dp(200) + dp(4)
        val h = dp(200) * sheet.th / sheet.tw + dp(30)
        val frac = (position.toFloat() / dur).coerceIn(0f, 1f)
        var x = (loc[0] - rl[0]) + frac * tb.width - w / 2f
        x = x.coerceIn(dp(8).toFloat(), (parent.width - w - dp(8)).toFloat().coerceAtLeast(dp(8).toFloat()))
        previewBox.x = x
        previewBox.y = (loc[1] - rl[1] - h - dp(8)).toFloat()
    }

    private fun startPlayer(resumeMs: Long = C.TIME_UNSET) {
        // দ্রুত শুরুর জন্য ছোট বাফারেই প্লে শুরু; বাফার ফুরোলে ২ সেকেন্ড জমিয়ে আবার চলে
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 500, 1_500)
            .build()
        val qs = PlayerSettings.quickSeekSec.value * 1000L
        val renderers: androidx.media3.exoplayer.RenderersFactory = if (safeMode) {
            // সামঞ্জস্য মোড: কাস্টম অডিও/সাবটাইটেল ডিলে ছাড়া সাধারণ ExoPlayer
            androidx.media3.exoplayer.DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        } else {
        val custom = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildTextRenderers(
                context: Context,
                output: androidx.media3.exoplayer.text.TextOutput,
                outputLooper: android.os.Looper,
                extensionRendererMode: Int,
                out: ArrayList<androidx.media3.exoplayer.Renderer>
            ) {
                val before = out.size
                super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
                for (i in before until out.size) {
                    if (out[i].trackType == C.TRACK_TYPE_TEXT) {
                        out[i] = DelayedRenderer(out[i]) { subDelayMs * 1000L }
                    }
                }
            }

            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): androidx.media3.exoplayer.audio.AudioSink? =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(audioDelay))
                    .build()
        }
        custom.setEnableDecoderFallback(true)
        custom
        }
        val p = ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
            .setSeekBackIncrementMs(qs)
            .setSeekForwardIncrementMs(qs)
            .build()
        player = p
        playerView.player = p
        updateSurface()
        playerView.controllerShowTimeoutMs = PlayerSettings.hideSecs.value * 1000
        p.setHandleAudioBecomingNoisy(PlayerSettings.headsetPause.value)
        p.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            PlayerSettings.audioFocus.value
        )
        p.addListener(object : Player.Listener {
            override fun onEvents(pl: Player, events: Player.Events) {
                playerView.findViewById<android.widget.ImageView>(R.id.pp_play).setImageResource(
                    if (androidx.media3.common.util.Util.shouldShowPlayButton(pl)) R.drawable.pp_play else R.drawable.pp_pause
                )
            }
        })

        val sources = queue.map { makeSource(it) }
        val lang = PlayerSettings.audioLang.value
        if (lang.isNotEmpty()) {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(lang).build()
        }
        val sl = PlayerSettings.subLangs.value.split(',').filter { it.isNotEmpty() }
        if (sl.isNotEmpty()) {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setPreferredTextLanguages(*sl.toTypedArray()).build()
        }
        applyPlayMode()
        playerView.setShowNextButton(true)
        playerView.setShowPreviousButton(true)

        val saved = prefs.getLong("pos_$fileId", 0L)
        p.setMediaSources(sources, curIndex, resumeMs)
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                android.util.Log.e("UnlimPlayer", "playback error (safe=$safeMode)", error)
                if (!safeMode) {
                    // প্রথমবার ব্যর্থ হলে একবার সাধারণ (সামঞ্জস্য) মোডে আবার চেষ্টা
                    val pos = player?.currentPosition ?: 0L
                    safeMode = true
                    playerView.post { restartInSafeMode(pos) }
                    return
                }
                failed = true
                errorDetail.text = describeError(error)
                playerView.visibility = View.GONE
                topBar.visibility = View.GONE
                errorBox.visibility = View.VISIBLE
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = player?.currentMediaItemIndex ?: return
                val f = queue.getOrNull(idx) ?: return
                if (f.fileId == fileId) return
                extSubs.clear()
                pendingSubLabel = null
                val old = fileId
                curIndex = idx
                fileId = f.fileId
                messageId = f.messageId
                fileName = f.name
                fileSize = f.size
                titleView.text = fileName
                TdManager.stopStreaming(old)
                seekSheet = null
                previewBox.visibility = View.GONE
                loadSeekSheet()
                offerContinue()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    prefs.edit().remove("pos_$fileId").apply()
                }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                updateHdr()
                val want = pendingSubLabel
                if (want != null) {
                    for (g in tracks.groups) {
                        if (g.type != C.TRACK_TYPE_TEXT) continue
                        for (i in 0 until g.length) {
                            if (g.getTrackFormat(i).label == want) {
                                pendingSubLabel = null
                                player?.let { pl ->
                                    pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon()
                                        .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, i))
                                        .build()
                                }
                                return
                            }
                        }
                    }
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                releaseEnhancer()
                if (boostPct > 0) setBoost(boostPct)
            }

            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                applyTransform()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) prefs.edit().remove("pos_$fileId").apply()
            }
        })
        p.setPlaybackSpeed(speed)
        p.prepare()
        p.playWhenReady = true
        if (resumeMs == C.TIME_UNSET) offerContinue()
    }

    private fun restartInSafeMode(posMs: Long) {
        val old = player ?: return
        playerView.player = null
        old.release()
        player = null
        startPlayer(if (posMs > 0L) posMs else C.TIME_UNSET)
        showHud(Lucide.TriangleAlert, tr("Compatibility mode", "সামঞ্জস্য মোড"))
    }

    private fun describeError(e: PlaybackException): String {
        val sb = StringBuilder()
        sb.append(e.errorCodeName).append(" (").append(e.errorCode).append(")")
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth < 4) {
            sb.append("\n").append(c.javaClass.simpleName)
            val m = c.message
            if (!m.isNullOrEmpty()) sb.append(": ").append(m)
            c = c.cause
            depth++
        }
        return sb.toString()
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
        if (pickingFile) return
        val p = player ?: return
        if (p.isPlaying && PlayerSettings.autoPip.value) enterPip()
    }

    private fun enterPip() {
        val p = player ?: return
        if (Build.VERSION.SDK_INT >= 26 && !failed) {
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

    override fun onStart() {
        super.onStart()
        if (Security.locked) finish()   // নিচের MainActivity লক স্ক্রিন দেখাবে
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) Security.leftApp()
        playerView.useController = !isInPictureInPictureMode
        if (isInPictureInPictureMode) topBar.visibility = View.GONE
    }

    override fun onPause() {
        super.onPause()
        val p = player ?: return
        // মিনিপ্লেয়ার থেকে খোলা হলে ব্যাক করার পর সেখান থেকেই আবার চলবে
        if (InlinePlayer.pendingReturn?.fileId == fileId) InlinePlayer.returnPos = p.currentPosition
        val nearEnd = p.duration > 0L && p.duration != C.TIME_UNSET && p.currentPosition >= p.duration - 1500L
        if (p.playbackState != Player.STATE_ENDED && !nearEnd && p.currentPosition > 3000L) {
            prefs.edit().putLong("pos_$fileId", p.currentPosition).apply()
        }
    }

    override fun onStop() {
        super.onStop()
        setBoost(0)
        player?.pause()
    }

    override fun onDestroy() {
        continueView.removeCallbacks(continueHide)
        for (f in extFiles) try { f.delete() } catch (e: Exception) { }
        releaseEnhancer()
        player?.release()
        player = null
        if (fileId != 0) TdManager.stopStreaming(fileId)
        super.onDestroy()
    }
}


/** টেক্সট (সাবটাইটেল) রেন্ডারারের পজিশন সরিয়ে সাবটাইটেল ডিলে দেয় */
@UnstableApi
class DelayedRenderer(
    private val inner: androidx.media3.exoplayer.Renderer,
    private val delayUs: () -> Long
) : androidx.media3.exoplayer.Renderer by inner {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        inner.render(positionUs - delayUs(), elapsedRealtimeUs)
    }
}
