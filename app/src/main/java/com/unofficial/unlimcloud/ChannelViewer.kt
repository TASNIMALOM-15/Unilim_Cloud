package com.unofficial.unlimcloud

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** চ্যানেলের ছবির ফুলস্ক্রিন ভিউয়ার: সোয়াইপ, পিঞ্চ/ডাবল-ট্যাপ জুম, গ্যালারিতে সেভ। */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChannelPhotoViewer(items: List<Msg>, startId: Long, onClose: () -> Unit) {
    if (items.isEmpty()) { onClose(); return }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val start = remember { items.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
        val pager = rememberPagerState(initialPage = start) { items.size }
        var zoomed by remember { mutableStateOf(false) }
        var chrome by remember { mutableStateOf(true) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pager, modifier = Modifier.fillMaxSize(), userScrollEnabled = !zoomed,
                key = { items.getOrNull(it)?.id ?: it.toLong() }
            ) { page ->
                val m = items.getOrNull(page)
                if (m != null) ZoomPage(m, active = pager.currentPage == page, onTap = { chrome = !chrome }, onZoom = { zoomed = it })
            }
            if (chrome) Row(
                Modifier.fillMaxWidth().align(Alignment.TopCenter).background(Color(0x66000000)).statusBarsPadding().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onClose) { LucideIcon(Lucide.X, tint = Color.White) }
                Text("${pager.currentPage + 1} / ${items.size}", color = Color.White, fontSize = 15.sp)
                IconButton(onClick = { items.getOrNull(pager.currentPage)?.let { ChannelsRepo.saveGallery(listOf(it)) } }) {
                    LucideIcon(Lucide.Download, tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ZoomPage(m: Msg, active: Boolean, onTap: () -> Unit, onZoom: (Boolean) -> Unit) {
    LaunchedEffect(m.fileId) {
        ChannelsRepo.requestSmall(m.thumbFileId)
        ChannelsRepo.requestFull(m.fileId)
    }
    val paths by ChannelsRepo.paths.collectAsState()
    val full = paths[m.fileId]
    val thumb = paths[m.thumbFileId]
    val img by produceState<ImageBitmap?>(ThumbCache.peek(full), full) { value = if (full == null) null else ThumbCache.load(full, 2400) }
    val th by produceState<ImageBitmap?>(ThumbCache.peek(thumb), thumb) { value = if (thumb == null) null else ThumbCache.load(thumb, 600) }
    val mini = remember(m.id) { m.mini?.let { ThumbCache.decodeMini(it) } }
    var scale by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(active) { if (!active) { scale = 1f; off = Offset.Zero } }
    LaunchedEffect(scale, active) { if (active) onZoom(scale > 1.02f) }
    val shown = img ?: th ?: mini
    Box(
        Modifier.fillMaxSize().onSizeChanged { box = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { if (scale > 1.02f) { scale = 1f; off = Offset.Zero } else scale = 2.5f }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        // একটি আঙুলে ছোট ছবিতে সোয়াইপ পেজারের জন্য ছেড়ে দেওয়া হয়
                        if (ev.changes.size >= 2 || scale > 1.02f) {
                            scale = (scale * ev.calculateZoom()).coerceIn(1f, 6f)
                            val mx = box.width * (scale - 1f) / 2f
                            val my = box.height * (scale - 1f) / 2f
                            off = if (scale <= 1.02f) Offset.Zero
                            else Offset((off.x + ev.calculatePan().x).coerceIn(-mx, mx), (off.y + ev.calculatePan().y).coerceIn(-my, my))
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = shown
        if (bmp != null) Image(
            bmp, null,
            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = off.x; translationY = off.y },
            contentScale = ContentScale.Fit
        )
    }
}
