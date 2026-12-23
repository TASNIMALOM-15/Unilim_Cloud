package com.unofficial.unlimcloud

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * চ্যানেলের ভিডিও মেসেজের জায়গাতেই চলে (ইনলাইন)।
 * স্ক্রল করে সরে গেলে বা চ্যাট থেকে ব্যাক করলে একই প্লেয়ার মিনিপ্লেয়ারে চলতে থাকে।
 */
object InlinePlayer {
    var current by mutableStateOf<Msg?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var aspect by mutableStateOf(16f / 9f)
        private set
    /** ইনলাইন ভিউ পর্দায় যথেষ্ট দেখা যাচ্ছে কিনা; না গেলে মিনিপ্লেয়ার দেখায় */
    var inlineShown by mutableStateOf(false)
        internal set

    var player: ExoPlayer? = null
        private set

    @OptIn(UnstableApi::class)
    fun play(ctx: Context, m: Msg, startMs: Long = 0L) {
        if (m.fileId == 0) return
        if (current?.id == m.id && player != null) { player?.play(); return }
        stop()
        if (m.w > 0 && m.h > 0) aspect = m.w.toFloat() / m.h
        PlayerSettings.init(ctx.applicationContext)
        current = m
        inlineShown = true   // ট্যাপের মুহূর্তে মেসেজ পর্দাতেই আছে
        // অল্প বাফার (০.৫ সেকেন্ড) হলেই প্লে শুরু
        val load = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 500, 1_500)
            .build()
        player = ExoPlayer.Builder(ctx.applicationContext).setLoadControl(load).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setHandleAudioBecomingNoisy(true)
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0)
                        aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            })
            setMediaSource(
                ProgressiveMediaSource.Factory(
                    DataSource.Factory { TdDataSource() },
                    DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
                ).createMediaSource(MediaItem.fromUri(Uri.parse("td://file/${m.fileId}")))
            )
            setPlaybackSpeed(PlayerSettings.defaultSpeed.value)
            if (startMs > 0L) seekTo(startMs)
            prepare()
            playWhenReady = true
        }
    }

    fun toggle() { player?.let { if (it.isPlaying) it.pause() else it.play() } }
    fun pause() { player?.pause() }

    fun stop() {
        val p = player ?: return
        val fid = current?.fileId ?: 0
        player = null
        current = null
        playing = false
        inlineShown = false
        p.release()
        if (fid != 0) TdManager.stopStreaming(fid)
    }

    /** ফুল প্লেয়ার থেকে ফেরার পর মিনিপ্লেয়ারে আবার চালানোর তথ্য */
    var pendingReturn: Msg? = null
    var returnPos = 0L

    /** ফুল স্ক্রিন প্লেয়ারে একই জায়গা থেকে খোলে; ব্যাক করলে মিনিপ্লেয়ারে ফেরে */
    fun expand(ctx: Context) {
        val m = current ?: return
        val pos = player?.currentPosition ?: 0L
        launchPlayer(ctx, CloudFile(0L, m.fileId, m.fileName, m.size, m.date, Kind.MEDIA), startMs = pos)
        pendingReturn = m
        returnPos = pos
    }

    /** অ্যাপে ফেরার সময় ডাকা হয় */
    fun resumeFromFull(ctx: Context) {
        val m = pendingReturn ?: return
        pendingReturn = null
        play(ctx, m, returnPos)
        inlineShown = false   // মিনিপ্লেয়ারে দেখাবে (মেসেজ পর্দায় থাকলে নিজেই ইনলাইনে যাবে)
    }
}

/** মেসেজের ভেতরের ইনলাইন প্লেয়ার (কন্ট্রোলসহ) */
@OptIn(UnstableApi::class)
@Composable
internal fun InlineVideo(m: Msg, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val p = InlinePlayer.player ?: return
    val shown = InlinePlayer.inlineShown
    DisposableEffect(m.id) { onDispose { if (InlinePlayer.current?.id == m.id) InlinePlayer.inlineShown = false } }
    AndroidView(
        factory = { c ->
            PlayerView(c).apply {
                useController = true
                controllerShowTimeoutMs = 2500
                setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)   // ট্যাপের সাথে সাথে লোডিং চিহ্ন
                setShowNextButton(false)
                setShowPreviousButton(false)
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                setFullscreenButtonClickListener { InlinePlayer.expand(ctx) }
            }
        },
        update = { v -> v.player = if (shown) p else null },
        onRelease = { v -> v.player = null },
        modifier = modifier.fillMaxSize().onGloballyPositioned { c ->
            val b = c.boundsInWindow()
            val vis = c.size.height > 0 && b.height >= c.size.height * 0.4f
            if (InlinePlayer.current?.id == m.id && InlinePlayer.inlineShown != vis) InlinePlayer.inlineShown = vis
        }
    )
}

/** অ্যাপের নিচে ভাসমান মিনিপ্লেয়ার (ইনলাইন ভিউ পর্দায় না থাকলে) */
@OptIn(UnstableApi::class)
@Composable
fun MiniPlayerOverlay(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val ob = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) InlinePlayer.pause()
            if (e == Lifecycle.Event.ON_RESUME) InlinePlayer.resumeFromFull(ctx)
        }
        owner.lifecycle.addObserver(ob)
        onDispose { owner.lifecycle.removeObserver(ob) }
    }
    val m = InlinePlayer.current ?: return
    val p = InlinePlayer.player ?: return
    if (InlinePlayer.inlineShown) return
    val ar = InlinePlayer.aspect.coerceIn(0.56f, 1.9f)
    val w = if (ar >= 1f) 210.dp else 130.dp
    Box(
        modifier.width(w).aspectRatio(ar).shadow(10.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp)).background(Color.Black)
            .clickable { InlinePlayer.toggle() }
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { v -> v.player = p },
            onRelease = { v -> v.player = null },
            modifier = Modifier.fillMaxSize()
        )
        // ক্লিক টাচ AndroidView-এ আটকে না যায় তাই উপরে স্বচ্ছ স্তর
        Box(Modifier.fillMaxSize().clickable { InlinePlayer.toggle() })
        if (!InlinePlayer.playing) LucideIcon(Lucide.Play, iconSize = 34.dp, tint = Color.White, modifier = Modifier.align(Alignment.Center))
        MiniSeekBar(p, m, Modifier.align(Alignment.BottomCenter))
        MiniBtn(Lucide.X, Modifier.align(Alignment.TopEnd)) { InlinePlayer.stop() }
        MiniBtn(Lucide.Maximize, Modifier.align(Alignment.TopStart)) { InlinePlayer.expand(ctx) }
    }
}

@Composable
private fun MiniBtn(icon: Array<String>, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.padding(5.dp).size(26.dp).clip(CircleShape).background(Color(0x99000000)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { LucideIcon(icon, iconSize = 15.dp, tint = Color.White) }
}

/** মিনিপ্লেয়ারের নিচে চিকন নীল প্রগ্রেস বার; নিচের মোটা অংশ ধরে ডানে-বামে টানলে সিক হয় */
@Composable
private fun MiniSeekBar(p: ExoPlayer, m: Msg, modifier: Modifier) {
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(p) {
        while (true) {
            val d = p.duration
            dur = if (d > 0L && d != C.TIME_UNSET) d else m.duration * 1000L
            pos = p.currentPosition
            delay(200)
        }
    }
    val frac = drag ?: if (dur > 0L) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    Box(
        modifier.fillMaxWidth().height(26.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(p) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> drag = (o.x / widthPx).coerceIn(0f, 1f) },
                    onDragEnd = {
                        val f = drag
                        if (f != null && dur > 0L) { p.seekTo((f * dur).toLong()); pos = (f * dur).toLong() }
                        drag = null
                    },
                    onDragCancel = { drag = null },
                    onHorizontalDrag = { ch, _ -> ch.consume(); drag = (ch.position.x / widthPx).coerceIn(0f, 1f) }
                )
            }
    ) {
        // টানার সময় সময় দেখায়
        val d = drag
        if (d != null && dur > 0L) Text(
            fmtDuration((d * dur).toLong()) + " / " + fmtDuration(dur), fontSize = 11.sp, color = Color.White,
            modifier = Modifier.align(Alignment.Center).background(Color(0xAA000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
        )
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(if (d != null) 4.dp else 2.5.dp).background(Color(0x55FFFFFF)))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(frac).height(if (d != null) 4.dp else 2.5.dp).background(Color(0xFF2F80FF)))
    }
}
