package com.unofficial.unlimcloud

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

private val PHOTO_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")

/** অ্যাপের ভেতরের ইমেজ ভিউয়ারে খোলা যায় এমন ছবি কি না (এক্সটেনশন দেখে) */
fun CloudFile.isPhoto(): Boolean = name.substringAfterLast('.', "").lowercase() in PHOTO_EXT

/** ভিউয়ারে সোয়াইপ করার ছবির তালিকা (মেমরিতে) */
object PhotoQueue {
    var items: List<CloudFile> = emptyList()
}

fun launchPhotoViewer(ctx: Context, f: CloudFile, queue: List<CloudFile> = listOf(f)) {
    PhotoQueue.items = if (queue.any { it.messageId == f.messageId }) queue else listOf(f)
    ctx.startActivity(Intent(ctx, PhotoViewerActivity::class.java).putExtra("messageId", f.messageId))
}

class PhotoViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        val list = PhotoQueue.items
        if (list.isEmpty()) {
            finish()
            return
        }
        val start = intent.getLongExtra("messageId", 0L)
        setContent {
            AppRoot {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    PhotoViewer(list, start) { finish() }
                }
            }
        }
    }
}

private val BarColor = Color(0xFF1B1B1B)
private val PillColor = Color(0xE61E1E1E)

private fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoViewer(initial: List<CloudFile>, startId: Long, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val items = remember { mutableStateListOf<CloudFile>().apply { addAll(initial) } }
    val startIdx = remember { initial.indexOfFirst { it.messageId == startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = startIdx) { items.size }
    val index by LocalIndex.map.collectAsState()
    val paths by TdManager.viewPaths.collectAsState()
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var rots by remember { mutableStateOf(mapOf<Long, Int>()) }
    var moreMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }

    val cur = items.getOrNull(pager.currentPage)
    val curPath = cur?.let { paths[it.messageId] }?.takeIf { it.isNotEmpty() }
    val fav = cur != null && index[cur.messageId]?.reaction == 1
    val takenMs = cur?.let { capturedMs(it.messageId, it.name, it.date) } ?: 0L

    LaunchedEffect(pager.currentPage) { zoomed = false }
    LaunchedEffect(items.size) { if (items.isEmpty()) onClose() }

    fun withPath(block: (String) -> Unit) {
        if (curPath == null) toast(ctx, tr("Loading the original… please wait", "মূল ছবি লোড হচ্ছে… একটু অপেক্ষা করুন"))
        else block(curPath)
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedVisibility(chrome) {
            Row(
                Modifier.fillMaxWidth().background(BarColor).statusBarsPadding().height(64.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    LucideIcon(Lucide.ArrowLeft, tr("Back", "পিছনে"), tint = Color.White, iconSize = 26.dp)
                }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(
                        SimpleDateFormat("MMMM d, yyyy", Lang.locale).format(Date(takenMs)),
                        color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1
                    )
                    Text(SimpleDateFormat("HH:mm", Lang.locale).format(Date(takenMs)), color = Color(0xFFB4B4B4), fontSize = 14.sp)
                }
                IconButton(onClick = {
                    cur?.let { c -> rots = rots + (c.messageId to ((rots[c.messageId] ?: 0) + 90)) }
                }) {
                    LucideIcon(Lucide.RotateSquare, tr("Rotate", "ঘোরান"), tint = Color.White, iconSize = 26.dp)
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = !zoomed,
                key = { items.getOrNull(it)?.messageId ?: it.toLong() }
            ) { page ->
                val f = items.getOrNull(page)
                if (f != null) PhotoPage(f, rots[f.messageId] ?: 0, onTap = { chrome = !chrome }, onZoom = { zoomed = it })
            }

            Box(Modifier.align(Alignment.BottomCenter)) {
            androidx.compose.animation.AnimatedVisibility(visible = chrome) {
                Row(
                    Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)
                        .fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(PillColor).padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    BarItem(Lucide.Share, tr("Share", "শেয়ার")) {
                        withPath { p -> cur?.let { launchFileAction(ctx, FileAction(p, it.name, true)) } }
                    }
                    BarItem(Lucide.SquarePen, tr("Edit", "এডিট")) {
                        withPath { p ->
                            try {
                                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(p))
                                ctx.startActivity(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_EDIT).setDataAndType(uri, "image/*")
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                        tr("Edit", "এডিট")
                                    ).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                )
                            } catch (e: Exception) {
                                toast(ctx, tr("No app can edit this photo", "এই ছবি এডিট করার মতো অ্যাপ নেই"))
                            }
                        }
                    }
                    BarItem(Lucide.Heart, tr("Favorites", "প্রিয়"), tint = if (fav) Color(0xFFFF4D6D) else Color.White, filled = fav) {
                        cur?.let { LocalIndex.setReaction(it.messageId, if (fav) 0 else 1) }
                    }
                    BarItem(Lucide.Trash, tr("Delete", "মুছুন")) { confirmDelete = true }
                    Box {
                        BarItem(Lucide.MoreCircle, tr("More", "আরও")) { moreMenu = true }
                        GlassMenu(moreMenu, { moreMenu = false }) {
                            GlassMenuItem(
                                text = { Text(tr("Save to Downloads", "Downloads-এ সংরক্ষণ")) },
                                onClick = {
                                    moreMenu = false
                                    cur?.let {
                                        TdManager.download(it, DownloadAction.SAVE)
                                        toast(ctx, tr("Saving to Downloads…", "Downloads-এ সংরক্ষণ হচ্ছে…"))
                                    }
                                }
                            )
                            GlassMenuItem(
                                text = { Text(tr("Open with…", "অন্য অ্যাপে খুলুন")) },
                                onClick = {
                                    moreMenu = false
                                    withPath { p -> cur?.let { launchFileAction(ctx, FileAction(p, it.name, false)) } }
                                }
                            )
                            GlassMenuItem(
                                text = { Text(tr("Details", "বিস্তারিত")) },
                                onClick = { moreMenu = false; showDetails = true }
                            )
                        }
                    }
                }
            }
            }
        }
    }

    if (confirmDelete && cur != null) {
        GlassAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("Delete photo?", "ছবি মুছবেন?")) },
            text = {
                Text(
                    "\"${cur.name}\"" + tr(
                        " will also be deleted from Telegram Saved Messages.",
                        " Telegram-এর Saved Messages থেকেও মুছে যাবে।"
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    TdManager.deleteMany(listOf(cur))
                    LocalIndex.remove(setOf(cur.messageId))
                    items.remove(cur)
                }) { Text(tr("Delete", "মুছুন")) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }

    if (showDetails && cur != null) {
        val fmt = SimpleDateFormat("d MMM yyyy, HH:mm", Lang.locale)
        GlassAlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text(cur.name, maxLines = 2) },
            text = {
                Column {
                    Text(tr("Size: ", "সাইজ: ") + formatSize(cur.size))
                    Text(tr("Taken: ", "তোলা: ") + fmt.format(Date(takenMs)))
                    Text(tr("Uploaded: ", "আপলোড: ") + fmt.format(Date(cur.date * 1000L)))
                    if (cur.folder.isNotEmpty()) Text(tr("Folder: ", "ফোল্ডার: ") + cur.folder)
                }
            },
            confirmButton = { TextButton(onClick = { showDetails = false }) { Text(tr("Close", "বন্ধ")) } }
        )
    }
}

@Composable
private fun BarItem(
    icon: Array<String>,
    label: String,
    tint: Color = Color.White,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LucideIcon(icon, label, tint = tint, iconSize = 24.dp, fillAlpha = if (filled) 1f else 0f)
        Text(label, color = Color.White, fontSize = 12.sp, maxLines = 1)
    }
}

/** একটি ছবির পাতা: আগে থাম্বনেইল, নামা শেষ হলে মূল ছবি। পিঞ্চ-জুম, ডাবল-ট্যাপ, প্যান। */
@Composable
private fun PhotoPage(f: CloudFile, rot: Int, onTap: () -> Unit, onZoom: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val paths by TdManager.viewPaths.collectAsState()
    val path = paths[f.messageId]

    // মূল ছবি: WiFi থাকলে (বা সেটিংসে বন্ধ থাকলে) নিজে নামে; নইলে "মূল ছবি লোড করুন" চাপলে
    var wantOriginal by remember(f.messageId) { mutableStateOf(false) }
    val wifiOnly by MediaPrepSettings.wifiOnlyOriginal.collectAsState()
    val ptick by PhotoStore.tick.collectAsState()
    val hasEntry = PhotoStore.entry(f.messageId) != null
    val needTap = path.isNullOrEmpty() && !wantOriginal && wifiOnly && hasEntry && !PhotoStore.isOnWifi()
    LaunchedEffect(f.messageId, wantOriginal) {
        val p = TdManager.viewPaths.value[f.messageId]
        if (!p.isNullOrEmpty() && File(p).exists()) return@LaunchedEffect
        val auto = wantOriginal || !MediaPrepSettings.wifiOnlyOriginal.value ||
            PhotoStore.isOnWifi() || PhotoStore.entry(f.messageId) == null
        if (auto) {
            TdManager.viewPaths.update { it - f.messageId }
            TdManager.download(f, DownloadAction.VIEW)
        }
    }
    LaunchedEffect(f.thumbFileId) { TdManager.requestThumb(f.thumbFileId) }

    // স্তর: মেসেজের ছোট প্রিভিউ -> থাম্বনেইল -> মূল ছবি
    val mini = remember(f.mini) { f.mini?.let { ThumbCache.decodeMini(it) } }
    val thumbs by TdManager.thumbs.collectAsState()
    val tp = thumbs[f.thumbFileId]
    val thumb by produceState<ImageBitmap?>(if (tp == null) null else ThumbCache.peek(tp), tp) {
        value = if (tp == null) null else (ThumbCache.peek(tp) ?: ThumbCache.load(tp))
    }
    val encThumb = if (f.enc) VaultThumbCache.peek(f.messageId) else null
    // low-res (ফোনের ক্যাশ থেকে) ও ঝাপসা ছবি
    val low by produceState<ImageBitmap?>(PhotoStore.peekLow(f.messageId, 1600), f.messageId, ptick) {
        value = value ?: PhotoStore.lowBitmap(f.messageId, 1600)
    }
    val blurImg = if (hasEntry) PhotoStore.blurBitmap(f.messageId) else null

    // (ছবি, ডিকোড শেষ?)
    val decoded by produceState<Pair<ImageBitmap?, Boolean>>(null to false, path) {
        value = if (path.isNullOrEmpty()) null to false else withContext(Dispatchers.IO) {
            val bmp = try {
                Img.decodeSampled(path, 3072)?.let { Img.rotate(it, Img.exifRotation(path)) }?.asImageBitmap()
            } catch (e: Throwable) {
                null
            }
            bmp to true
        }
    }
    val full = decoded.first
    val shown = full ?: low ?: thumb ?: encThumb ?: blurImg ?: mini
    val failedLoad = path != null && path.isEmpty()
    val failedDecode = decoded.second && full == null

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val zoomedNow by remember { derivedStateOf { scale > 1f } }
    LaunchedEffect(zoomedNow) { onZoom(zoomedNow) }

    fun clamp(o: Offset, s: Float): Offset {
        val mx = box.width * (s - 1f) / 2f
        val my = box.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { p ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val s = 2.5f
                            val c = Offset(box.width / 2f, box.height / 2f)
                            scale = s
                            offset = clamp((c - p) * (s - 1f), s)
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        if (ev.changes.size > 1 || scale > 1f) {
                            val z = ev.calculateZoom()
                            val pan = ev.calculatePan()
                            val cen = ev.calculateCentroid()
                            val ns = (scale * z).coerceIn(1f, 6f)
                            if (cen != Offset.Unspecified) {
                                val d = cen - Offset(box.width / 2f, box.height / 2f)
                                val k = ns / scale
                                offset = clamp(d * (1f - k) + offset * k + pan, ns)
                            }
                            scale = ns
                            if (scale <= 1f) offset = Offset.Zero
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (shown != null) {
            val rz by animateFloatAsState(rot.toFloat(), label = "rot")
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
            ) {
                Image(
                    bitmap = shown,
                    contentDescription = f.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .layout { m, c ->
                            val swap = ((rot % 180) + 180) % 180 != 0
                            val cc = if (swap) Constraints.fixed(c.maxHeight, c.maxWidth) else c
                            val p = m.measure(cc)
                            layout(c.maxWidth, c.maxHeight) {
                                p.placeRelative((c.maxWidth - p.width) / 2, (c.maxHeight - p.height) / 2)
                            }
                        }
                        .graphicsLayer { rotationZ = rz }
                        .fillMaxSize()
                )
            }
        }
        if (full == null && !failedLoad && !failedDecode && !needTap) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White, strokeWidth = 2.dp)
        }
        if (needTap) {
            Text(
                tr("Low quality  •  Load original (${formatSize(f.size)})", "কম কোয়ালিটি  •  মূল ছবি লোড করুন (${formatSize(f.size)})"),
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 104.dp)
                    .clip(RoundedCornerShape(20.dp)).background(Color(0xCC1E1E1E))
                    .clickable { wantOriginal = true }.padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
        if (failedLoad) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("Could not load the photo", "ছবি লোড করা যায়নি"), color = Color.White)
                TextButton(onClick = {
                    TdManager.viewPaths.update { it - f.messageId }
                    TdManager.download(f, DownloadAction.VIEW)
                }) { Text(tr("Retry", "আবার চেষ্টা")) }
            }
        }
        if (failedDecode && path != null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("This format can't be shown here", "এই ফরম্যাট এখানে দেখানো যাচ্ছে না"), color = Color.White)
                TextButton(onClick = { launchFileAction(ctx, FileAction(path, f.name, false)) }) {
                    Text(tr("Open with another app", "অন্য অ্যাপে খুলুন"))
                }
            }
        }
    }
}
