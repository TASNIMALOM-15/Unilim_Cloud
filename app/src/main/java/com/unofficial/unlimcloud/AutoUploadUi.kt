package com.unofficial.unlimcloud

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Size
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ফোনের মিডিয়ার থাম্বনেইল (MediaStore থেকে, ছোট ক্যাশসহ) */
private object PhoneThumbs {
    private val cache = object : LruCache<Long, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 16).toInt()) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount / 1024
    }

    fun load(ctx: Context, f: AFile): Bitmap? {
        cache.get(f.id)?.let { return it }
        if (f.mtype != 1 && f.mtype != 3) return null
        val b: Bitmap? = try {
            if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(AutoUpload.uriOf(f.id), Size(160, 160), null)
            else {
                @Suppress("DEPRECATION")
                if (f.mtype == 1) android.provider.MediaStore.Images.Thumbnails.getThumbnail(ctx.contentResolver, f.id, android.provider.MediaStore.Images.Thumbnails.MINI_KIND, null)
                else android.provider.MediaStore.Video.Thumbnails.getThumbnail(ctx.contentResolver, f.id, android.provider.MediaStore.Video.Thumbnails.MINI_KIND, null)
            }
        } catch (_: Throwable) { null }
        if (b != null) cache.put(f.id, b)
        return b
    }
}

/** অ্যাক্সেস (সব-ফাইল/স্টোরেজ) আছে কিনা — সেটিংস থেকে ফিরলে নিজে আপডেট হয় */
@Composable
private fun rememberAccess(): androidx.compose.runtime.State<Boolean> {
    val ctx = LocalContext.current
    val st = remember { mutableStateOf(AutoUpload.hasAccess(ctx)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                st.value = AutoUpload.hasAccess(ctx)
                AutoUpload.refresh(force = false)
            }
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    return st
}

private fun askAccess(ctx: Context, legacy: (Array<String>) -> Unit) {
    if (Build.VERSION.SDK_INT >= 30) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
        } catch (e: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    } else legacy(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
}

private fun fmtSize(b: Long): String = when {
    b >= 1L shl 30 -> String.format("%.1f GB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format("%.1f MB", b / 1048576.0)
    else -> String.format("%.0f KB", b / 1024.0)
}

// ====================================================================== হোমের ব্যানার

@Composable
fun NonUploadedBanner(onOpenNon: () -> Unit, onOpenUploaded: () -> Unit) {
    val on by AutoUpload.bannerOn.collectAsState()
    val pending by AutoUpload.pendingCount.collectAsState()
    val done by AutoUpload.uploadedCount.collectAsState()
    val access by rememberAccess()
    if (!on || !access || (pending == 0 && done == 0)) return
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (pending > 0) GlassCard(onClick = onOpenNon) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LucideIcon(Lucide.Upload, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("Non Uploaded Files", "Non Uploaded Files"), style = MaterialTheme.typography.titleMedium)
                    Text(
                        tr("Tap to review and upload", "ট্যাপ করে দেখুন ও আপলোড করুন"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text("$pending", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (done > 0) TextButton(onClick = onOpenUploaded) {
            Text(tr("$done uploaded files can be deleted from phone", "$done টি আপলোড-হওয়া ফাইল ফোন থেকে মোছা যাবে"))
        }
    }
}

// ====================================================================== ফাইল-ধরন চিপ (কমপ্যাক্ট)

@Composable
internal fun FileTypeChips() {
    val cats by AutoUpload.cats.collectAsState()
    val green = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Cat.entries.forEach { c ->
            val on = c.ordinal in cats
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (on) green.copy(alpha = 0.22f) else solidChipColor())
                    .clickable { AutoUpload.setCat(c, !on) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    (if (on) "✓ " else "") + c.label, style = MaterialTheme.typography.labelMedium,
                    color = if (on) green else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ====================================================================== রিভিউ স্ক্রিন (ফোল্ডার অনুযায়ী)

private class Ov(val rel: String, val v: Boolean)

/** mode 1 = Non Uploaded (সব আগে থেকে সিলেক্টেড → Upload), mode 2 = Uploaded (কিছুই সিলেক্টেড নয় → Delete) */
@Composable
fun AutoUploadReview(mode: Int, onExit: () -> Unit) {
    val cats by AutoUpload.cats.collectAsState()
    androidx.compose.runtime.key(cats) { ReviewBody(mode, onExit) }
}

@Composable
private fun ReviewBody(mode: Int, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val upload = mode == 1
    val state = if (upload) 0 else 1
    val folderSel = remember { mutableStateMapOf<String, Boolean>() }          // ফোল্ডারের ডিফল্ট
    val overrides = remember { mutableStateMapOf<Long, Ov>() }                 // আলাদা ফাইলের বদল
    var stats by remember { mutableStateOf<List<AutoUpload.FolderStat>>(emptyList()) }
    var openRel by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val tgtDefault by AutoUpload.target.collectAsState()
    var tgt by remember { mutableStateOf(tgtDefault) }

    fun folderOn(rel: String) = folderSel[rel] ?: upload
    fun selected(id: Long, rel: String) = overrides[id]?.v ?: folderOn(rel)
    val total = stats.sumOf { it.count }
    val selCount = stats.sumOf { f ->
        val ov = overrides.values.filter { it.rel == f.rel }
        if (folderOn(f.rel)) f.count - ov.count { !it.v } else ov.count { it.v }
    }

    LaunchedEffect(Unit) { stats = withContext(Dispatchers.IO) { AutoUpload.folderStats(state) } }
    BackHandler { if (openRel != null) openRel = null else onExit() }

    val title = if (upload) tr("Non Uploaded Files", "Non Uploaded Files") else tr("Uploaded — safe to delete", "আপলোড হয়েছে — মুছলে সমস্যা নেই")
    BlurHeader(header = { SettingsTopBar(openRel?.trimEnd('/') ?: title, { if (openRel != null) openRel = null else onExit() }) }) {
        Column(Modifier.fillMaxSize().padding(top = LocalTopInset.current)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Selected $selCount / $total", "সিলেক্টেড $selCount / $total"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { overrides.clear(); stats.forEach { folderSel[it.rel] = true } }) { Text(tr("Select all", "সব সিলেক্ট")) }
                TextButton(onClick = { overrides.clear(); stats.forEach { folderSel[it.rel] = false } }) { Text(tr("None", "কিছু না")) }
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                FileTypeChips()
                if (upload) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    GlassButton(onClick = { tgt = AutoUpload.TARGET_VAULT }, primary = tgt == AutoUpload.TARGET_VAULT) { Text(tr("Encrypted vault", "এনক্রিপ্টেড ভল্ট")) }
                    GlassButton(onClick = { tgt = AutoUpload.TARGET_DRIVE }, primary = tgt == AutoUpload.TARGET_DRIVE) { Text("Drive") }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val rel0 = openRel
                if (rel0 == null) {
                    if (stats.isEmpty()) Text(
                        if (upload) tr("Everything is uploaded", "সবকিছু আপলোড হয়ে গেছে") else tr("Nothing to show", "দেখানোর কিছু নেই"),
                        Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(stats, key = { _, f -> f.rel }) { _, f ->
                            val ov = overrides.values.filter { it.rel == f.rel }
                            val n = if (folderOn(f.rel)) f.count - ov.count { !it.v } else ov.count { it.v }
                            Row(
                                Modifier.fillMaxWidth().clickable { openRel = f.rel }.padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                LucideIcon(Lucide.Folder, iconSize = 28.dp, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.rel.trimEnd('/').ifEmpty { "/" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        tr("${f.count} files · ${fmtSize(f.bytes)} · selected $n", "${f.count} ফাইল · ${fmtSize(f.bytes)} · সিলেক্টেড $n"),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Checkbox(checked = n > 0, onCheckedChange = { v ->
                                    overrides.keys.filter { overrides[it]?.rel == f.rel }.forEach { overrides.remove(it) }
                                    folderSel[f.rel] = v
                                })
                            }
                        }
                    }
                } else {
                    FolderFiles(rel0, state, ::selected, overrides)
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = LocalNavInset.current + 8.dp)) {
                GlassButton(
                    onClick = {
                        if (upload) {
                            scope.launch {
                                val ids = withContext(Dispatchers.IO) {
                                    stats.flatMap { f -> AutoUpload.allIds(0, f.rel).filter { selected(it, f.rel) } }
                                }
                                if (AutoUpload.uploadIds(ctx, ids, tgt)) onExit()
                            }
                        } else confirmDelete = true
                    },
                    primary = true, enabled = selCount > 0 && !working, modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (upload) tr("Upload ($selCount)", "আপলোড ($selCount)")
                        else if (working) tr("Deleting…", "মুছছে…") else tr("Delete from phone ($selCount)", "ফোন থেকে মুছুন ($selCount)")
                    )
                }
            }
        }
    }

    if (confirmDelete) GlassAlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Delete $selCount files from phone?", "ফোন থেকে $selCount টি ফাইল মুছবেন?")) },
        text = { Text(tr("These are already uploaded. The cloud copies stay. This cannot be undone.", "এগুলো আগেই আপলোড হয়েছে। ক্লাউডের কপি থাকবে। এটি ফেরানো যাবে না।")) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                working = true
                scope.launch {
                    val n = withContext(Dispatchers.IO) {
                        val ids = stats.flatMap { f -> AutoUpload.allIds(1, f.rel).filter { selected(it, f.rel) } }
                        AutoUpload.deleteFromPhone(ctx, ids)
                    }
                    TdManager.message.value = tr("$n file(s) deleted", "$n টি ফাইল মোছা হয়েছে")
                    working = false
                    onExit()
                }
            }) { Text(tr("Delete", "মুছুন"), color = ErrorRed) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Cancel", "বাতিল")) } }
    )
}

/** একটি ফোল্ডারের ফাইলের তালিকা (পেজ করে লোড) */
@Composable
private fun FolderFiles(rel: String, state: Int, selected: (Long, String) -> Boolean, overrides: androidx.compose.runtime.snapshots.SnapshotStateMap<Long, Ov>) {
    val ctx = LocalContext.current
    val items = remember(rel) { mutableStateListOf<AFile>() }
    var loading by remember(rel) { mutableStateOf(false) }
    var ended by remember(rel) { mutableStateOf(false) }
    val listState = rememberLazyListState()

    suspend fun loadMore() {
        if (loading || ended) return
        loading = true
        val before = items.lastOrNull()?.id ?: Long.MAX_VALUE
        val p = withContext(Dispatchers.IO) { AutoUpload.page(state, before, 100, rel) }
        items.addAll(p)
        if (p.size < 100) ended = true
        loading = false
    }
    LaunchedEffect(rel) { loadMore() }
    LaunchedEffect(listState, rel) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (last >= items.size - 15) loadMore()
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        itemsIndexed(items, key = { _, f -> f.id }) { _, f ->
            val bmp by produceState<Bitmap?>(null, f.id) { value = withContext(Dispatchers.IO) { PhoneThumbs.load(ctx, f) } }
            Row(
                Modifier.fillMaxWidth().clickable { overrides[f.id] = Ov(rel, !selected(f.id, rel)) }.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(solidChipColor())) {
                    bmp?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Text(fmtSize(f.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Checkbox(checked = selected(f.id, rel), onCheckedChange = { overrides[f.id] = Ov(rel, it) })
            }
        }
    }
}

// ====================================================================== সেটিংস পেজ

@Composable
internal fun AutoUploadSettingsCard() {
    val ctx = LocalContext.current
    val access by rememberAccess()
    val auto by AutoUpload.autoOn.collectAsState()
    val banner by AutoUpload.bannerOn.collectAsState()
    val target by AutoUpload.target.collectAsState()
    val unmetered by AutoUpload.unmeteredOnly.collectAsState()
    val all by AutoUpload.bannerAll.collectAsState()
    val folders by AutoUpload.folders.collectAsState()

    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { AutoUpload.refresh(force = false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { u -> AutoUpload.relFromTree(u)?.let { AutoUpload.addFolder(it) } }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!access) GlassCard {
            Text(tr("Allow file access so new photos and videos can be detected and uploaded.", "নতুন ছবি/ভিডিও শনাক্ত ও আপলোডের জন্য ফাইল অ্যাক্সেস দিন।"), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            GlassButton(onClick = { askAccess(ctx) { legacy.launch(it) } }, primary = true) { Text(tr("Grant access", "অনুমতি দিন")) }
        }
        SettingsGroup {
            switchRow(
                SIcon.Transfer, tr("Auto upload", "অটো আপলোড"),
                tr("New photos/videos in the folders below upload by themselves, even when the app is closed", "নিচের ফোল্ডারে নতুন ছবি/ভিডিও এলে অ্যাপ বন্ধ থাকলেও নিজে আপলোড হবে"),
                auto
            ) { AutoUpload.setAuto(ctx, it) }
            switchRow(
                SIcon.Clock, tr("Wi-Fi only", "শুধু Wi-Fi"),
                tr("Don't use mobile data for auto upload", "অটো আপলোডে মোবাইল ডাটা ব্যবহার হবে না"),
                unmetered
            ) { AutoUpload.setUnmetered(it) }
        }
        GlassCard {
            SectionHeader(tr("Upload to", "কোথায় আপলোড হবে"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(onClick = { AutoUpload.setTarget(AutoUpload.TARGET_VAULT) }, primary = target == AutoUpload.TARGET_VAULT) { Text(tr("Encrypted vault", "এনক্রিপ্টেড ভল্ট")) }
                GlassButton(onClick = { AutoUpload.setTarget(AutoUpload.TARGET_DRIVE) }, primary = target == AutoUpload.TARGET_DRIVE) { Text("Drive") }
            }
            Text(
                tr(
                    "The vault needs to be unlocked. If it is locked, files wait and upload after you unlock it (or right away if you turned off the lock).",
                    "ভল্ট আনলক থাকতে হয়। লক থাকলে ফাইল অপেক্ষায় থাকে, আনলক করলে (বা লক বন্ধ থাকলে সাথে সাথে) আপলোড হয়।"
                ),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)
            )
        }
        GlassCard {
            SectionHeader(tr("File types", "ফাইলের ধরন"))
            FileTypeChips()
            Text(
                tr("Turned-off types are hidden from the banner and never auto-uploaded.", "বন্ধ করা ধরনের ফাইল ব্যানারে দেখাবে না, অটো আপলোডও হবে না।"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        GlassCard {
            SectionHeader(tr("Watched folders", "যে ফোল্ডার দেখা হবে"))
            folders.forEach { f ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    LucideIcon(Lucide.Folder, iconSize = 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(f.trimEnd('/'), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { AutoUpload.removeFolder(f) }) { Text(tr("Remove", "সরান")) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                GlassButton(onClick = { AutoUpload.addFolder("DCIM/Camera/") }) { Text("Camera") }
                GlassButton(onClick = { AutoUpload.addFolder("Download/") }) { Text("Downloads") }
                GlassButton(onClick = { picker.launch(null) }) { Text(tr("Other…", "অন্য…")) }
            }
        }
        SettingsGroup {
            switchRow(
                SIcon.Eye, tr("\"Non Uploaded Files\" banner", "\"Non Uploaded Files\" ব্যানার"),
                tr("Shows on Home when files aren't uploaded yet", "আপলোড না হওয়া ফাইল থাকলে হোমে দেখায়"),
                banner
            ) { AutoUpload.setBanner(it) }
            switchRow(
                SIcon.Grid, tr("Banner covers all folders", "ব্যানারে সব ফোল্ডার"),
                tr("Count every photo/video on the phone, not just watched folders", "শুধু ওয়াচ-করা নয়, ফোনের সব ছবি/ভিডিও গণনা"),
                all
            ) { AutoUpload.setBannerAll(it) }
        }
    }
}
