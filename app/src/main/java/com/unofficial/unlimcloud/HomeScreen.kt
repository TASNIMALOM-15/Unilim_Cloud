package com.unofficial.unlimcloud

import android.os.Environment
import android.os.StatFs
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private fun catIcon(c: Cat): Array<String> = when (c) {
    Cat.PHOTOS -> Lucide.Image
    Cat.VIDEOS -> Lucide.FileVideo
    Cat.MUSIC -> Lucide.FileAudio
    Cat.DOCS -> Lucide.File
    Cat.APPS -> Lucide.Android
    Cat.ZIP -> Lucide.Archive
    Cat.OTHER -> Lucide.Folder
}

/** Home-এ দেখানো নাম (Images / Videos / Audios / Documents / Archives / Apps) */
internal fun catLabel(c: Cat): String = when (c) {
    Cat.PHOTOS -> tr("Images", "ছবি")
    Cat.VIDEOS -> tr("Videos", "ভিডিও")
    Cat.MUSIC -> tr("Audios", "অডিও")
    Cat.DOCS -> tr("Documents", "ডকুমেন্ট")
    Cat.ZIP -> tr("Archives", "আর্কাইভ")
    Cat.APPS -> tr("Apps", "অ্যাপ")
    Cat.OTHER -> c.label
}

private val HOME_CATS = listOf(Cat.PHOTOS, Cat.VIDEOS, Cat.MUSIC, Cat.DOCS, Cat.APPS, Cat.ZIP)

internal fun Meta.toCloud(real: Map<Long, CloudFile>): CloudFile = real[id] ?: CloudFile(
    messageId = id, fileId = 0, name = name, size = size, date = date,
    kind = when (cat) { Cat.PHOTOS, Cat.VIDEOS -> Kind.MEDIA; Cat.MUSIC -> Kind.AUDIO; else -> Kind.DOC },
    enc = true
)

@Composable
fun HomeScreen(onOpenPhone: () -> Unit, onOpenCat: (Cat) -> Unit, onOpenNormalCat: (Cat) -> Unit, onOpenDrive: () -> Unit, onOpenTransfers: () -> Unit, onOpenNonUploaded: () -> Unit = {}, onOpenUploaded: () -> Unit = {}) {
    val ctx = LocalContext.current
    val index by LocalIndex.map.collectAsState()
    val stats by LocalIndex.stats.collectAsState()
    val items by EncVault.items.collectAsState()
    val real = remember(items) { items.associateBy { it.messageId } }
    val recent = remember(index) { LocalIndex.recent(20) }
    val viewed = remember(index) { LocalIndex.recentlyViewed(20) }
    val normalFiles by TdManager.files.collectAsState()
    androidx.compose.runtime.DisposableEffect(Unit) {
        TdManager.setNeedAll(true)
        onDispose { TdManager.setNeedAll(false) }
    }
    val normalStats = remember(normalFiles) {
        normalFiles.filter { it.folder != VAULT_FOLDER }.groupBy { Cat.of(it.name) }
            .mapValues { (_, l) -> CatStat(l.size, l.sumOf { it.size }) }
    }

    fun openMeta(m: Meta) {
        val f = real[m.id]
        if (f == null) { onOpenDrive(); return }   // ভল্ট লক থাকলে Drive-এ নিয়ে যায়
        LocalIndex.markViewed(m.id)
        if (f.isVideo()) launchPlayer(ctx, f) else if (f.isPhoto()) launchPhotoViewer(ctx, f) else TdManager.download(f, DownloadAction.OPEN)
    }

    BlurHeader(
        header = { GlassTopBar(title = { Text("Home") }, actions = { TransferStatusIcon(onClick = onOpenTransfers) }) }
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = LocalTopInset.current, bottom = 16.dp + LocalNavInset.current)) {
            NonUploadedBanner(onOpenNon = onOpenNonUploaded, onOpenUploaded = onOpenUploaded)
            if (index.isEmpty()) {
                GlassCard(Modifier.padding(12.dp), onClick = onOpenDrive) {
                    Text(
                        tr("Unlock Drive to see your files here", "ফাইল দেখতে Drive আনলক করুন"),
                        Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            if (recent.isNotEmpty()) {
                HomeHeader(tr("Recent Files", "সাম্প্রতিক ফাইল"))
                HomeFileRow(recent, real, ::openMeta)
            }

            HomeHeader(tr("Categories (Normal)", "ক্যাটাগরি (সাধারণ)"))
            CatGrid(normalStats, onOpenNormalCat)
            HomeHeader(tr("Categories (Encrypted)", "ক্যাটাগরি (এনক্রিপ্টেড)"))
            CatGrid(stats, onOpenCat)

            HomeHeader(tr("Storage", "স্টোরেজ"))
            val (used, total) = remember { phoneStorage() }
            StorageRow(Lucide.Smartphone, tr("Internal storage", "ইন্টারনাল স্টোরেজ"), used, total, onOpenPhone)
            val driveBytes = stats.values.sumOf { it.bytes }
            RowDivider()
            StorageRow(Lucide.Cloud, tr("Drive (normal)", "Drive (সাধারণ)"), normalStats.values.sumOf { it.bytes }, 0L) { DriveNav.open(DriveNav.NORMAL) }
            RowDivider()
            StorageRow(Lucide.ShieldCheck, tr("Drive (encrypted)", "Drive (এনক্রিপ্টেড)"), driveBytes, 0L, onOpenDrive)

            if (viewed.isNotEmpty()) {
                HomeHeader(tr("Recently viewed", "সম্প্রতি দেখা"))
                HomeFileRow(viewed, real, ::openMeta)
            }
        }
    }
}

@Composable
private fun CatGrid(stats: Map<Cat, CatStat>, onOpen: (Cat) -> Unit) {
    HOME_CATS.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { c ->
                Column(
                    Modifier.weight(1f).height(76.dp).outlined().clickable { onOpen(c) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    LucideIcon(catIcon(c), iconSize = 24.dp)
                    Spacer(Modifier.height(4.dp))
                    Text(catLabel(c), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    val st = stats[c]
                    val has = st != null && st.count > 0
                    Text(
                        if (!has) "0" else "${st!!.count} • ${formatSize(st.bytes)}",
                        style = MaterialTheme.typography.labelSmall, maxLines = 1,
                        color = if (has) androidx.compose.ui.graphics.Color(0xFF34C759) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** সাধারণ ড্রাইভের একটি ক্যাটাগরির ফাইল তালিকা */
@Composable
fun NormalCategoryScreen(cat: Cat, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val files by TdManager.files.collectAsState()
    androidx.compose.runtime.DisposableEffect(Unit) {
        TdManager.setNeedAll(true)
        onDispose { TdManager.setNeedAll(false) }
    }
    androidx.activity.compose.BackHandler { onBack() }
    val list = remember(files, cat) {
        files.filter { it.folder != VAULT_FOLDER && Cat.of(it.name) == cat }.sortedByDescending { it.date }
    }
    BlurHeader(header = {
        GlassTopBar(
            title = { Text(catLabel(cat)) },
            navigationIcon = { IconButton(onClick = onBack) { LucideIcon(Lucide.ArrowLeft, tr("Back", "পেছনে")) } }
        )
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = LocalTopInset.current, bottom = 16.dp + LocalNavInset.current)) {
            if (list.isEmpty()) item {
                Text(tr("No files", "কোনো ফাইল নেই"), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
            }
            items(list, key = { it.messageId }) { f ->
                Column(
                    Modifier.fillMaxWidth().clickable {
                        when {
                            f.isVideo() -> launchPlayer(ctx, f, list.filter { it.isVideo() })
                            f.isPhoto() -> launchPhotoViewer(ctx, f, list.filter { it.isPhoto() })
                            else -> TdManager.download(f, DownloadAction.OPEN)
                        }
                    }.padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Text(formatSize(f.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun HomeHeader(t: String) {
    Text(t, Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall)
}

/** স্ক্রিনশটের মতো: হালকা ভরাট + পাতলা বর্ডার, গোল কোণ */
@Composable
private fun Modifier.outlined(): Modifier {
    val c = MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(12.dp)
    return this.clip(shape).background(c.copy(alpha = 0.06f)).border(1.dp, c.copy(alpha = 0.12f), shape)
}

@Composable
private fun RowDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)))
}

@Composable
private fun HomeFileRow(list: List<Meta>, real: Map<Long, CloudFile>, onOpen: (Meta) -> Unit) {
    LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(list, key = { it.id }) { m ->
            Column(Modifier.width(100.dp).outlined().clickable { onOpen(m) }) {
                Thumb(m.toCloud(real), Modifier.fillMaxWidth().height(84.dp), corner = 0.dp)
                Text(
                    m.name, Modifier.padding(horizontal = 8.dp, vertical = 6.dp).height(34.dp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun StorageRow(icon: Array<String>, title: String, used: Long, total: Long, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LucideIcon(icon, iconSize = 24.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (total > 0) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    Box(Modifier.fillMaxWidth((used.toFloat() / total).coerceIn(0f, 1f)).height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
                }
            }
            Text(
                if (total > 0) "${formatSize(used)} / ${formatSize(total)}" else formatSize(used),
                Modifier.fillMaxWidth().padding(top = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End
            )
        }
    }
}

private fun phoneStorage(): Pair<Long, Long> = try {
    val s = StatFs(Environment.getExternalStorageDirectory().path)
    val total = s.blockCountLong * s.blockSizeLong
    (total - s.availableBlocksLong * s.blockSizeLong) to total
} catch (_: Exception) { 0L to 0L }
