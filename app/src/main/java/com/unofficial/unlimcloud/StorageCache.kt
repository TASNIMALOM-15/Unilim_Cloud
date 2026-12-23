@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.unofficial.unlimcloud

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.sync.withPermit
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.drinkless.tdlib.TdApi
import java.io.File
import kotlin.math.roundToInt

/** ঘোষিত সময়/সাইজ অনুযায়ী ক্যাশ নিজে থেকে পরিষ্কার (Telegram-এর Auto-remove ও Maximum cache size) */
internal object CacheManager {
    val SIZE_STEPS_MB = intArrayOf(500, 1024, 5 * 1024, 16 * 1024, 32 * 1024, -1)
    val SIZE_LABELS = arrayOf("500 MB", "1 GB", "5 GB", "16 GB", "32 GB", "No limit")
    val DAY_STEPS = intArrayOf(0, 1, 7, 30)
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("unlim_cache", Context.MODE_PRIVATE)
    fun days(c: Context, kind: String) = p(c).getInt("ttl_$kind", 0)
    fun setDays(c: Context, kind: String, d: Int) { p(c).edit().putInt("ttl_$kind", d).apply(); enforce(c) }
    fun sizeStep(c: Context) = p(c).getInt("max_step", 5).coerceIn(0, 5)
    fun setSizeStep(c: Context, s: Int) { p(c).edit().putInt("max_step", s).apply(); enforce(c) }

    fun enforce(c: Context) {
        val ctx = c.applicationContext
        Thread {
            try {
                val chats = ChannelsRepo.chatList.value
                for ((kind, kinds) in listOf(
                    "private" to setOf(ChatKind.PRIVATE, ChatKind.SAVED),
                    "group" to setOf(ChatKind.GROUP),
                    "channel" to setOf(ChatKind.CHANNEL)
                )) {
                    val d = days(ctx, kind)
                    val ids = chats.filter { it.kind in kinds }.map { it.id }
                    if (d > 0 && ids.isNotEmpty()) optimize(-1L, d * 86400, ids.toLongArray())
                }
                val mb = SIZE_STEPS_MB[sizeStep(ctx)]
                if (mb > 0) optimize(mb * 1024L * 1024L, -1, LongArray(0))
            } catch (_: Throwable) {}
        }.start()
    }

    private fun optimize(size: Long, ttl: Int, chatIds: LongArray) {
        TdManager.callBlocking(TdApi.OptimizeStorage().apply {
            this.size = size; this.ttl = ttl; count = -1; immunityDelay = -1
            fileTypes = emptyArray(); this.chatIds = chatIds; excludeChatIds = LongArray(0)
            returnDeletedFileStatistics = false; chatLimit = 0
        }, 300_000L)
    }
}

private class StorCatInfo(val key: String, val en: String, val bn: String, val color: Color)

private val CATS = listOf(
    StorCatInfo("video", "Videos", "ভিডিও", Color(0xFF4DA3FF)),
    StorCatInfo("photo", "Photos", "ছবি", Color(0xFF3F6FF0)),
    StorCatInfo("doc", "Documents", "ডকুমেন্ট", Color(0xFF3CC13C)),
    StorCatInfo("audio", "Music", "মিউজিক", Color(0xFFB36AE2)),
    StorCatInfo("voice", "Voice messages", "ভয়েস মেসেজ", Color(0xFFE5C100)),
    StorCatInfo("sticker", "Stickers & Emoji", "স্টিকার ও ইমোজি", Color(0xFFFF9A3C)),
    StorCatInfo("profile", "Profile Photos", "প্রোফাইল ছবি", Color(0xFF2CC9C0)),
    StorCatInfo("other", "Other", "অন্যান্য", Color(0xFF8A99A8)),
    StorCatInfo("app", "App cache", "অ্যাপ ক্যাশ", Color(0xFF5CC8F2))
)

private class StorCat(var size: Long = 0L, val types: MutableList<TdApi.FileType> = ArrayList())
private class StorChat(val id: Long, val size: Long, val title: String)
private class StorFile(val file: File, val size: Long, val time: Long, val video: Boolean, val fileId: Int = 0, val name: String = file.name, val partial: Boolean = false)

private fun catOf(ft: TdApi.FileType): String = when (ft.javaClass.simpleName) {
    "FileTypePhoto", "FileTypePhotoStory" -> "photo"
    "FileTypeProfilePhoto" -> "profile"
    "FileTypeVideo", "FileTypeVideoNote", "FileTypeAnimation", "FileTypeVideoStory" -> "video"
    "FileTypeDocument" -> "doc"
    "FileTypeAudio" -> "audio"
    "FileTypeVoiceNote" -> "voice"
    "FileTypeSticker" -> "sticker"
    else -> "other"
}

private fun dirSize(f: File): Long = if (f.isFile) f.length() else (f.listFiles()?.sumOf { dirSize(it) } ?: 0L)

private val SKIP_DIRS = setOf("thumbnails", "profile_photos", "stickers", "wallpapers", "temp", "secret", "secret_thumbnails", "passport")
private val MEDIA_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "mp4", "mkv", "mov", "webm", "3gp", "m4v", "avi", "ts", "mpg", "mpeg")

/** tdfiles এর সব ফাইল (সাব-ফোল্ডারসহ); media=true হলে ছবি/ভিডিও, নইলে বাকি সব (apk, zip, pdf, অডিও…) */
private fun scanFiles(root: File, media: Boolean): List<StorFile> {
    val out = ArrayList<StorFile>()
    fun walk(d: File, depth: Int) {
        d.listFiles()?.forEach { f ->
            if (f.isDirectory) { if (depth < 4 && f.name !in SKIP_DIRS) walk(f, depth + 1) }
            else if (f.length() > 0) {
                val ext = f.name.substringAfterLast('.', "").lowercase()
                val isMedia = ext in MEDIA_EXT || f.parentFile?.name.let { it == "photos" || it == "videos" || it == "animations" }
                if (isMedia == media) out.add(StorFile(f, f.length(), f.lastModified(), ext in setOf("mp4", "mkv", "mov", "webm", "3gp", "m4v", "avi", "ts", "mpg", "mpeg")))
            }
        }
    }
    walk(root, 0)
    return out.sortedByDescending { it.time }.take(800)
}

private val VIDEO_EXT = setOf("mp4", "mkv", "mov", "webm", "3gp", "m4v", "avi")
private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")
private val thumbGate = kotlinx.coroutines.sync.Semaphore(3)
private val thumbCache = android.util.LruCache<String, android.graphics.Bitmap>(120)

private suspend fun loadThumb(f: StorFile): android.graphics.Bitmap? {
    val key = f.file.absolutePath
    thumbCache.get(key)?.let { return it }
    val ext = f.name.substringAfterLast('.', "").lowercase()
    val isVid = f.video || ext in VIDEO_EXT
    if (!isVid && ext !in IMAGE_EXT) return null
    return thumbGate.withPermit {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val b = try {
                if (isVid) {
                    val r = android.media.MediaMetadataRetriever()
                    try {
                        r.setDataSource(key)
                        val fr = r.getFrameAtTime(1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.getFrameAtTime(0L)
                        fr?.let { Img.fitMax(it, 240) }
                    } finally { try { r.release() } catch (_: Throwable) {} }
                } else Img.decodeSampled(key, 240)
            } catch (_: Throwable) { null }
            if (b != null) thumbCache.put(key, b)
            b
        }
    }
}

private fun msgFile(m: TdApi.Message): Triple<TdApi.File, String, Boolean>? = when (val c = m.content) {
    is TdApi.MessagePhoto -> c.photo.sizes.lastOrNull()?.photo?.let { Triple(it, "photo_${m.id}.jpg", false) }
    is TdApi.MessageVideo -> Triple(c.video.video, c.video.fileName.ifBlank { "video_${m.id}.mp4" }, true)
    is TdApi.MessageAnimation -> Triple(c.animation.animation, c.animation.fileName.ifBlank { "gif_${m.id}.mp4" }, true)
    is TdApi.MessageDocument -> Triple(c.document.document, c.document.fileName.ifBlank { "file_${m.id}" }, false)
    is TdApi.MessageAudio -> Triple(c.audio.audio, c.audio.fileName.ifBlank { "audio_${m.id}.mp3" }, false)
    is TdApi.MessageVoiceNote -> Triple(c.voiceNote.voice, "voice_${m.id}.ogg", false)
    else -> null
}

/** একটি চ্যাটের ক্যাশে থাকা (ডাউনলোড-সম্পন্ন) মিডিয়া — ইন্টারনেট ছাড়াই খোলা যায় */
private fun loadChatCache(chatId: Long): List<StorFile> {
    val out = LinkedHashMap<Int, StorFile>()
    val filters: List<() -> TdApi.SearchMessagesFilter> = listOf(
        { TdApi.SearchMessagesFilterPhoto() }, { TdApi.SearchMessagesFilterVideo() }, { TdApi.SearchMessagesFilterAnimation() },
        { TdApi.SearchMessagesFilterDocument() }, { TdApi.SearchMessagesFilterAudio() }, { TdApi.SearchMessagesFilterVoiceNote() }
    )
    for (mk in filters) {
        var from = 0L
        var pages = 0
        while (pages < 25) {
            val r = TdManager.callBlocking(TdApi.SearchChatMessages().apply {
                this.chatId = chatId; query = ""; fromMessageId = from; offset = 0; limit = 100; filter = mk()
            }, 30_000L) as? TdApi.FoundChatMessages ?: break
            r.messages.forEach { m ->
                val (f, name, vid) = msgFile(m) ?: return@forEach
                val p = f.local.path
                if (p.isNotBlank() && File(p).exists() && (f.local.isDownloadingCompleted || f.local.downloadedSize > 0L)) {
                    val done = f.local.isDownloadingCompleted
                    out[f.id] = StorFile(File(p), if (done) File(p).length() else f.local.downloadedSize, m.date * 1000L, vid, f.id, name, !done)
                }
            }
            if (r.messages.isEmpty() || r.nextFromMessageId == 0L) break
            from = r.nextFromMessageId
            pages++
        }
    }
    return out.values.sortedByDescending { it.time }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CacheTile(f: StorFile, selected: Boolean, accent: Color) {
    val ext = f.name.substringAfterLast('.', "").lowercase()
    val isVid = f.video || ext in VIDEO_EXT
    val isImg = ext in IMAGE_EXT
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, f.file.absolutePath) {
        value = if (f.partial) null else loadThumb(f)?.asImageBitmap()
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) androidx.compose.foundation.Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(6.dp)) {
            LucideIcon(if (isVid) Lucide.Play else if (isImg) Lucide.Image else Lucide.File, iconSize = 28.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!isVid && !isImg) {
                Text(if (ext.isNotEmpty()) ext.uppercase() else "FILE", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(f.name, fontSize = 10.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).padding(4.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 5.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isVid) { LucideIcon(Lucide.Play, iconSize = 10.dp, tint = Color.White); Spacer(Modifier.width(3.dp)) }
            Text(if (f.partial) tr("Partial ", "আংশিক ") + formatSize(f.size) else formatSize(f.size), fontSize = 10.sp, color = Color.White)
        }
        if (selected) Box(Modifier.fillMaxSize().background(accent.copy(alpha = 0.35f)))
        Box(
            Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp).clip(CircleShape)
                .then(if (selected) Modifier.background(accent) else Modifier.border(2.dp, Color.White.copy(alpha = 0.8f), CircleShape)),
            contentAlignment = Alignment.Center
        ) { if (selected) LucideIcon(Lucide.Check, iconSize = 14.dp, tint = Color.White) }
    }
}

private fun sizeParts(b: Long): Pair<String, String> {
    val s = formatSize(b).trim()
    val i = s.lastIndexOf(' ')
    return if (i > 0) s.substring(0, i) to s.substring(i + 1) else s to ""
}

@Composable
private fun RoundCheck(checked: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(28.dp).clip(CircleShape).then(if (checked) Modifier.background(color) else Modifier.border(2.dp, color.copy(alpha = 0.6f), CircleShape)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { if (checked) LucideIcon(Lucide.Check, iconSize = 16.dp, tint = Color.White) }
}

@Composable
internal fun StorageCacheCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    val transfers by TdManager.transfers.collectAsState()
    var loading by remember { mutableStateOf(true) }
    var stats by remember { mutableStateOf<Map<String, StorCat>>(emptyMap()) }
    var chatStats by remember { mutableStateOf<List<StorChat>>(emptyList()) }
    var tick by remember { mutableStateOf(0) }
    var sel by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selChats by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var selFiles by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tab by remember { mutableStateOf(0) }
    var confirm by remember { mutableStateOf(0) }   // 1 = বিভাগ, 2 = চ্যাট, 3 = ফাইল
    var clearing by remember { mutableStateOf(false) }
    var dayPick by remember { mutableStateOf("") }
    var step by remember { mutableStateOf(CacheManager.sizeStep(ctx)) }
    var ttlTick by remember { mutableStateOf(0) }
    var files by remember { mutableStateOf<List<StorFile>>(emptyList()) }
    var openChat by remember { mutableStateOf<StorChat?>(null) }
    var chatFiles by remember { mutableStateOf<List<StorFile>>(emptyList()) }
    var chatBusy by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf(60) }
    val tdRoot = remember { File(ctx.filesDir, "tdfiles") }

    LaunchedEffect(tick) {
        loading = true
        val res = kotlin.runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val m = LinkedHashMap<String, StorCat>()
                val cs = ArrayList<StorChat>()
                val r = TdManager.callBlocking(TdApi.GetStorageStatistics().apply { chatLimit = 40 }, 60_000L)
                if (r is TdApi.StorageStatistics) {
                    r.byChat.forEach { chat ->
                        chat.byFileType.forEach { t ->
                            val st = m.getOrPut(catOf(t.fileType)) { StorCat() }
                            st.size += t.size; st.types.add(t.fileType)
                        }
                        if (chat.chatId != 0L && chat.size > 0) {
                            val title = ChannelsRepo.chatList.value.firstOrNull { it.id == chat.chatId }?.title
                                ?: (TdManager.callBlocking(TdApi.GetChat().apply { chatId = chat.chatId }, 5_000L) as? TdApi.Chat)?.title
                                ?: "Chat"
                            cs.add(StorChat(chat.chatId, chat.size, title))
                        }
                    }
                }
                val app = dirSize(ctx.cacheDir)
                if (app > 0) m["app"] = StorCat(size = app)
                Triple(m, cs.sortedByDescending { it.size }, 0)
            }
        }.getOrNull()
        stats = res?.first ?: emptyMap()
        chatStats = res?.second ?: emptyList()
        sel = stats.filter { it.value.size > 0 }.keys
        selChats = emptySet(); selFiles = emptySet()
        loading = false
    }
    LaunchedEffect(openChat?.id, tick) {
        val c = openChat
        if (c == null) { chatFiles = emptyList(); return@LaunchedEffect }
        chatBusy = true
        chatFiles = kotlin.runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadChatCache(c.id) } }.getOrDefault(emptyList())
        chatBusy = false
    }
    LaunchedEffect(tab, tick) {
        if (tab != 0) files = kotlin.runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                scanFiles(tdRoot, tab == 1)
            }
        }.getOrDefault(emptyList())
    }

    val shown = CATS.filter { (stats[it.key]?.size ?: 0L) > 0L }
    val total = shown.sumOf { stats[it.key]?.size ?: 0L }
    val selSize = shown.filter { it.key in sel }.sumOf { stats[it.key]?.size ?: 0L }
    val busy = transfers.isNotEmpty()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val subColor = MaterialTheme.colorScheme.onSurfaceVariant

    if (loading) {
        Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(32.dp)) }
        return
    }

    // ---------------- ডোনাট চার্ট
    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(240.dp)) {
                val stroke = 62.dp.toPx()
                val inset = stroke / 2f
                val sz = Size(size.width - stroke, size.height - stroke)
                if (total <= 0L) {
                    drawArc(subColor.copy(alpha = 0.2f), 0f, 360f, false, Offset(inset, inset), sz, style = Stroke(stroke))
                } else {
                    var start = -90f
                    val gap = if (shown.size > 1) 2.5f else 0f
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.WHITE; textSize = 14.sp.toPx(); isFakeBoldText = true; textAlign = android.graphics.Paint.Align.CENTER
                    }
                    shown.forEach { c ->
                        val frac = (stats[c.key]?.size ?: 0L).toFloat() / total
                        val sweep = frac * 360f
                        drawArc(c.color, start + gap / 2f, (sweep - gap).coerceAtLeast(0.5f), false, Offset(inset, inset), sz, style = Stroke(stroke))
                        if (frac >= 0.07f) {
                            val mid = Math.toRadians((start + sweep / 2f).toDouble())
                            val r = size.width / 2f - inset
                            val x = size.width / 2f + (r * Math.cos(mid)).toFloat()
                            val y = size.height / 2f + (r * Math.sin(mid)).toFloat() + paint.textSize / 3f
                            drawContext.canvas.nativeCanvas.drawText("${(frac * 100).roundToInt()}%", x, y, paint)
                        }
                        start += sweep
                    }
                }
            }
            val (num, unit) = sizeParts(total)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(num, fontSize = 44.sp, fontWeight = FontWeight.Bold, color = onSurface)
                Text(unit, fontSize = 16.sp, color = subColor)
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tr("Storage Usage", "স্টোরেজ ব্যবহার"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = onSurface)
        val devTotal = remember { try { android.os.StatFs(android.os.Environment.getDataDirectory().path).totalBytes } catch (_: Throwable) { 0L } }
        val frac = if (devTotal > 0) total.toFloat() / devTotal else 0f
        val pct = if (frac in 0.0001f..0.005f) "<1" else (frac * 100).roundToInt().toString()
        Text(tr("Unlim Cloud uses $pct% of your device storage.", "Unlim Cloud আপনার ডিভাইস স্টোরেজের $pct% ব্যবহার করছে।"), fontSize = 14.sp, color = subColor, modifier = Modifier.padding(top = 4.dp))
        Box(Modifier.fillMaxWidth(0.62f).padding(top = 10.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(subColor.copy(alpha = 0.2f))) {
            Box(Modifier.fillMaxWidth(frac.coerceIn(0.02f, 1f)).height(5.dp).background(accent))
        }
    }

    // ---------------- বিভাগ তালিকা + Clear Cache
    GlassCard {
        if (shown.isEmpty()) Text(tr("Nothing cached.", "কিছুই জমা নেই।"), Modifier.padding(8.dp), color = subColor)
        shown.forEachIndexed { i, c ->
            val st = stats[c.key] ?: return@forEachIndexed
            val pctC = st.size.toFloat() / total * 100f
            Row(
                Modifier.fillMaxWidth().clickable { sel = if (c.key in sel) sel - c.key else sel + c.key }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoundCheck(c.key in sel, c.color) { sel = if (c.key in sel) sel - c.key else sel + c.key }
                Spacer(Modifier.width(16.dp))
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(c.en, c.bn), fontSize = 17.sp, color = onSurface)
                    Text("  " + (if (pctC < 1f) "<1" else pctC.roundToInt().toString()) + "%", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = onSurface)
                }
                Text(formatSize(st.size), fontSize = 16.sp, color = accent)
            }
            if (i < shown.size - 1) Box(Modifier.fillMaxWidth().padding(start = 44.dp).height(0.5.dp).background(subColor.copy(alpha = 0.25f)))
        }
        Spacer(Modifier.height(8.dp))
        GlassButton(
            onClick = { confirm = 1 },
            enabled = selSize > 0 && !busy && !clearing,
            primary = true,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (clearing) tr("Clearing…", "মুছছে…") else tr("Clear Cache", "ক্যাশ মুছুন") + if (selSize > 0) "  ${formatSize(selSize)}" else "", fontWeight = FontWeight.SemiBold) }
        if (busy) Text(tr("Wait until running transfers finish.", "চলমান ট্রান্সফার শেষ হওয়া পর্যন্ত অপেক্ষা করুন।"), fontSize = 12.sp, color = subColor, modifier = Modifier.padding(top = 6.dp))
    }
    Text(
        tr("All media will stay in the Telegram cloud and can be re-downloaded if you need it again.", "সব মিডিয়া টেলিগ্রাম ক্লাউডেই থাকবে, দরকার হলে আবার নামানো যাবে।"),
        fontSize = 14.sp, color = subColor, modifier = Modifier.padding(horizontal = 6.dp)
    )

    // ---------------- Auto-remove cached media
    GlassCard {
        Text(tr("Auto-remove cached media", "ক্যাশ মিডিয়া অটো-রিমুভ"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = accent, modifier = Modifier.padding(bottom = 6.dp))
        val rows = listOf(
            Triple("private", tr("Private Chats", "প্রাইভেট চ্যাট"), Pair(Lucide.UserPlus, Color(0xFF3F6FF0))),
            Triple("group", tr("Group Chats", "গ্রুপ চ্যাট"), Pair(Lucide.Users, Color(0xFF3CC13C))),
            Triple("channel", tr("Channels", "চ্যানেল"), Pair(Lucide.Megaphone, Color(0xFFFF9A3C)))
        )
        rows.forEach { (key, label, ic) ->
            val d = remember(ttlTick) { CacheManager.days(ctx, key) }
            Row(Modifier.fillMaxWidth().clickable { dayPick = key }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(ic.second), contentAlignment = Alignment.Center) { LucideIcon(ic.first, iconSize = 18.dp, tint = Color.White) }
                Spacer(Modifier.width(16.dp))
                Text(label, Modifier.weight(1f), fontSize = 17.sp, color = onSurface)
                Text(when (d) { 0 -> tr("Never", "কখনো না"); 1 -> tr("1 day", "১ দিন"); 7 -> tr("1 week", "১ সপ্তাহ"); else -> tr("1 month", "১ মাস") }, fontSize = 16.sp, color = accent)
            }
        }
    }
    Text(
        tr("Photos, videos and other files from cloud chats that you have not accessed during this period will be removed from this device to save disk space.",
            "এই সময়ে যে ছবি, ভিডিও ও ফাইল খোলেননি সেগুলো জায়গা বাঁচাতে এই ডিভাইস থেকে সরানো হবে।"),
        fontSize = 14.sp, color = subColor, modifier = Modifier.padding(horizontal = 6.dp)
    )

    // ---------------- Maximum cache size
    GlassCard {
        Text(tr("Maximum cache size", "সর্বোচ্চ ক্যাশ সাইজ"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = accent)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            CacheManager.SIZE_LABELS.forEachIndexed { i, l -> Text(l, fontSize = 11.sp, color = if (i == step) accent else subColor) }
        }
        Slider(
            value = step.toFloat(), onValueChange = { step = it.roundToInt() },
            onValueChangeFinished = { CacheManager.setSizeStep(ctx, step) },
            valueRange = 0f..5f, steps = 4
        )
    }
    Text(
        tr("If your cache size exceeds this limit, the oldest media will be removed from the device.", "ক্যাশ এই সীমা ছাড়ালে সবচেয়ে পুরনো মিডিয়া ডিভাইস থেকে সরানো হবে।"),
        fontSize = 14.sp, color = subColor, modifier = Modifier.padding(horizontal = 6.dp)
    )

    // ---------------- Chats / Media / Files ট্যাব
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(subColor.copy(alpha = 0.12f)).padding(4.dp)) {
        listOf(tr("Chats", "চ্যাট"), tr("Media", "মিডিয়া"), tr("Files", "ফাইল")).forEachIndexed { i, l ->
            Box(
                Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(20.dp))
                    .background(if (tab == i) accent.copy(alpha = 0.22f) else Color.Transparent).clickable { tab = i; openChat = null; selFiles = emptySet(); limit = 60 },
                contentAlignment = Alignment.Center
            ) { Text(l, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (tab == i) accent else subColor) }
        }
    }
    val oc = openChat
    val curFiles = if (oc != null) chatFiles else files
    val openFile: (StorFile) -> Unit = { f -> TdManager.pendingAction.value = FileAction(f.file.absolutePath, f.name, false) }
    val grid: @Composable (List<StorFile>) -> Unit = { list ->
        if (list.isEmpty()) Text(tr("No cached files.", "ক্যাশ ফাইল নেই।"), color = subColor, modifier = Modifier.padding(8.dp))
        val gState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        val cfg = androidx.compose.ui.platform.LocalConfiguration.current
        val rows = (list.size + 2) / 3
        val tileDp = ((cfg.screenWidthDp - 72) / 3f).coerceAtLeast(60f)
        val gridH = minOf((rows * (tileDp + 4f)).dp, (cfg.screenHeightDp * 0.7f).dp)
        var speed by remember { mutableStateOf(0f) }
        var lastPos by remember { mutableStateOf(Offset.Zero) }
        var anchor by remember { mutableStateOf(-1) }
        var baseSel by remember { mutableStateOf<Set<String>>(emptySet()) }
        var addMode by remember { mutableStateOf(true) }
        val curList by androidx.compose.runtime.rememberUpdatedState(list)
        fun hit(p: Offset): Int? = gState.layoutInfo.visibleItemsInfo.firstOrNull {
            p.x >= it.offset.x && p.x < it.offset.x + it.size.width && p.y >= it.offset.y && p.y < it.offset.y + it.size.height
        }?.index
        fun applyRange(p: Offset) {
            val cur = hit(p) ?: return
            if (anchor < 0) return
            val lo = minOf(anchor, cur); val hi = maxOf(anchor, cur)
            val keys = (lo..hi).mapNotNull { curList.getOrNull(it)?.file?.absolutePath }.toSet()
            selFiles = if (addMode) baseSel + keys else baseSel - keys
        }
        LaunchedEffect(speed) {
            while (speed != 0f) {
                gState.scrollBy(speed)
                applyRange(lastPos)
                kotlinx.coroutines.delay(16)
            }
        }
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
            state = gState,
            modifier = Modifier.fillMaxWidth().height(gridH)
                .pointerInput(Unit) {
                    detectTapGestures(onLongPress = {}, onTap = { p ->
                        val i = hit(p)
                        val f = i?.let { curList.getOrNull(it) }
                        if (f != null) {
                            val key = f.file.absolutePath
                            if (selFiles.isNotEmpty()) selFiles = if (key in selFiles) selFiles - key else selFiles + key
                            else if (f.partial) android.widget.Toast.makeText(ctx, tr("Download incomplete", "ডাউনলোড অসম্পূর্ণ"), android.widget.Toast.LENGTH_SHORT).show()
                            else openFile(f)
                        }
                    })
                }
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { p ->
                            lastPos = p
                            val i = hit(p)
                            val f = i?.let { curList.getOrNull(it) }
                            if (f != null) {
                                anchor = i
                                baseSel = selFiles
                                addMode = f.file.absolutePath !in selFiles
                                selFiles = if (addMode) baseSel + f.file.absolutePath else baseSel - f.file.absolutePath
                            } else anchor = -1
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            lastPos = change.position
                            val h = gState.layoutInfo.viewportSize.height
                            val edge = 140f
                            speed = when {
                                change.position.y < edge -> -((edge - change.position.y) / 6f).coerceIn(2f, 40f)
                                change.position.y > h - edge -> ((change.position.y - (h - edge)) / 6f).coerceIn(2f, 40f)
                                else -> 0f
                            }
                            applyRange(change.position)
                        },
                        onDragEnd = { speed = 0f; anchor = -1 },
                        onDragCancel = { speed = 0f; anchor = -1 }
                    )
                },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(list.size, key = { list[it].file.absolutePath }) { i ->
                val f = list[i]
                CacheTile(f, f.file.absolutePath in selFiles, accent)
            }
        }
        if (selFiles.isNotEmpty()) {
            val s = list.filter { it.file.absolutePath in selFiles }.sumOf { it.size }
            GlassButton(onClick = { confirm = 3 }, enabled = !busy && !clearing, primary = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(tr("Delete selected", "সিলেক্টেড মুছুন") + " (${selFiles.size})  ${formatSize(s)}", fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = { selFiles = emptySet() }, modifier = Modifier.fillMaxWidth()) { Text(tr("Cancel selection", "সিলেকশন বাতিল")) }
        }
    }
    if (oc != null) {
        GlassCard {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(CircleShape).clickable { openChat = null; selFiles = emptySet(); limit = 60 }, contentAlignment = Alignment.Center) { LucideIcon(Lucide.ArrowLeft, iconSize = 22.dp, tint = onSurface) }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(oc.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = onSurface)
                    Text(tr("Cached media • ${formatSize(oc.size)}", "ক্যাশ মিডিয়া • ${formatSize(oc.size)}"), fontSize = 12.sp, color = subColor)
                }
            }
            if (chatBusy) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
            else grid(chatFiles)
        }
    } else if (tab == 0) {
        GlassCard {
            if (chatStats.isEmpty()) Text(tr("No chats with cached files.", "ক্যাশ থাকা কোনো চ্যাট নেই।"), color = subColor)
            else Text(tr("Tap a chat to see its cached media. Long-press to select the whole chat.", "চ্যাটে ট্যাপ করলে তার ক্যাশ মিডিয়া দেখাবে। পুরো চ্যাট সিলেক্ট করতে চেপে ধরুন।"), fontSize = 12.sp, color = subColor, modifier = Modifier.padding(bottom = 4.dp))
            chatStats.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().combinedClickable(
                        onClick = { if (selChats.isNotEmpty()) selChats = if (c.id in selChats) selChats - c.id else selChats + c.id else { openChat = c; selFiles = emptySet(); limit = 60 } },
                        onLongClick = { selChats = if (c.id in selChats) selChats - c.id else selChats + c.id }
                    ).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(tgAvatarColor(c.title)), contentAlignment = Alignment.Center) {
                        if (c.id in selChats) LucideIcon(Lucide.Check, iconSize = 22.dp, tint = Color.White)
                        else Text(c.title.trim().take(1).uppercase(), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(c.title, Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 16.sp, color = onSurface)
                    Text(formatSize(c.size), fontSize = 15.sp, color = accent)
                }
            }
            if (selChats.isNotEmpty()) {
                val s = chatStats.filter { it.id in selChats }.sumOf { it.size }
                GlassButton(onClick = { confirm = 2 }, enabled = !busy && !clearing, primary = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(tr("Clear whole chat cache", "পুরো চ্যাটের ক্যাশ মুছুন") + "  ${formatSize(s)}", fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = { selChats = emptySet() }, modifier = Modifier.fillMaxWidth()) { Text(tr("Cancel selection", "সিলেকশন বাতিল")) }
            }
        }
    } else {
        GlassCard { grid(files) }
    }

    // ---------------- ডায়ালগ
    if (dayPick.isNotEmpty()) GlassAlertDialog(
        onDismissRequest = { dayPick = "" },
        title = { Text(tr("Auto-remove after", "কতদিন পর সরাবে")) },
        text = {
            Column {
                listOf(0 to tr("Never", "কখনো না"), 1 to tr("1 day", "১ দিন"), 7 to tr("1 week", "১ সপ্তাহ"), 30 to tr("1 month", "১ মাস")).forEach { (d, l) ->
                    Text(l, Modifier.fillMaxWidth().clickable { CacheManager.setDays(ctx, dayPick, d); ttlTick++; dayPick = "" }.padding(vertical = 12.dp), fontSize = 17.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = { dayPick = "" }) { Text(tr("Cancel", "বাতিল")) } }
    )
    if (confirm != 0) {
        val amount = when (confirm) {
            1 -> selSize
            2 -> chatStats.filter { it.id in selChats }.sumOf { it.size }
            else -> curFiles.filter { it.file.absolutePath in selFiles }.sumOf { it.size }
        }
        GlassAlertDialog(
            onDismissRequest = { confirm = 0 },
            title = { Text(tr("Clear ${formatSize(amount)}?", "${formatSize(amount)} মুছবেন?")) },
            confirmButton = {
                TextButton(onClick = {
                    val mode = confirm
                    confirm = 0
                    clearing = true
                    val keys = sel; val chatIds = selChats.toLongArray(); val delList = curFiles.filter { it.file.absolutePath in selFiles }
                    val types = keys.filter { it != "app" }.flatMap { stats[it]?.types ?: emptyList() }
                    val clearApp = "app" in keys
                    Thread {
                        try {
                            fun opt(t: Array<TdApi.FileType>, ids: LongArray) = TdManager.callBlocking(TdApi.OptimizeStorage().apply {
                                size = 0L; ttl = 0; count = 0; immunityDelay = 0
                                this.fileTypes = t; this.chatIds = ids; this.excludeChatIds = LongArray(0)
                                returnDeletedFileStatistics = false; chatLimit = 0
                            }, 300_000L)
                            when (mode) {
                                1 -> {
                                    if (types.isNotEmpty()) opt(types.toTypedArray(), LongArray(0))
                                    if (clearApp) ctx.cacheDir.listFiles()?.forEach { try { it.deleteRecursively() } catch (_: Throwable) {} }
                                }
                                2 -> opt(emptyArray(), chatIds)
                                else -> delList.forEach { f ->
                                    try { if (f.fileId != 0) TdManager.callBlocking(TdApi.DeleteFile().apply { fileId = f.fileId }, 20_000L) else f.file.delete() } catch (_: Throwable) {}
                                }
                            }
                            ChannelsRepo.resetPaths()
                        } catch (_: Throwable) {}
                        android.os.Handler(android.os.Looper.getMainLooper()).post { clearing = false; tick++ }
                    }.start()
                }) { Text(tr("Clear", "মুছুন"), color = ErrorRed) }
            },
            dismissButton = { TextButton(onClick = { confirm = 0 }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }
}
