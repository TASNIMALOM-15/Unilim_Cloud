package com.unofficial.unlimcloud

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Calendar

/** ক্যাটাগরির ভেতরের সেকশন। grouped = true হলে নামের তালিকা (প্লেলিস্ট/অ্যালবাম...), চাপলে ভেতরের ফাইল */
private class Sec(val key: String, val en: String, val bn: String, val grouped: Boolean = false) {
    val label: String get() = tr(en, bn)
}

private val ALL = Sec("all", "All", "সব")
private val LIKED = Sec("like", "Liked", "পছন্দের")

private fun sectionsFor(c: Cat): List<Sec> = when (c) {
    Cat.VIDEOS -> listOf(ALL, Sec("pl", "Playlists", "প্লেলিস্ট", true), LIKED, Sec("dislike", "Disliked", "অপছন্দের"))
    Cat.MUSIC -> listOf(
        Sec("all", "Tracks", "ট্র্যাক"), Sec("album", "Albums", "অ্যালবাম", true),
        Sec("artist", "Artists", "শিল্পী", true), Sec("pl", "Playlists", "প্লেলিস্ট", true),
        Sec("like", "Favorites", "প্রিয়")
    )
    Cat.PHOTOS -> listOf(ALL, Sec("album", "Albums", "অ্যালবাম", true), Sec("mem", "Memories", "স্মৃতি", true), Sec("lock", "Lock", "লক"))
    Cat.APPS -> listOf(ALL, Sec("apk", "APK", "APK"), Sec("xapk", "XAPK", "XAPK"))
    Cat.DOCS -> listOf(
        ALL, Sec("pdf", "PDF", "PDF"), Sec("word", "Word", "Word"), Sec("sheet", "Sheets", "Sheets"),
        Sec("slide", "Slides", "Slides"), Sec("text", "Text", "টেক্সট")
    )
    else -> listOf(ALL)
}

private fun ext(m: Meta) = m.name.substringAfterLast('.', "").lowercase()

private fun flat(sec: Sec, cat: Cat, base: List<Meta>): List<Meta> {
    val l = when (sec.key) {
        "like" -> base.filter { it.reaction == 1 }
        "dislike" -> base.filter { it.reaction == -1 }
        "lock" -> base.filter { it.locked }
        "apk" -> base.filter { ext(it) == "apk" }
        "xapk" -> base.filter { ext(it) in setOf("xapk", "apks", "apkm") }
        "pdf" -> base.filter { ext(it) == "pdf" }
        "word" -> base.filter { ext(it) in setOf("doc", "docx", "odt", "rtf") }
        "sheet" -> base.filter { ext(it) in setOf("xls", "xlsx", "csv") }
        "slide" -> base.filter { ext(it) in setOf("ppt", "pptx") }
        "text" -> base.filter { ext(it) in setOf("txt", "md", "epub") }
        else -> base
    }
    // ছবির Lock সেকশনের বাইরে লক করা ছবি দেখানো হয় না
    return (if (cat == Cat.PHOTOS && sec.key != "lock") l.filter { !it.locked } else l).sortedByDescending { it.date }
}

private fun groups(sec: Sec, cat: Cat, base: List<Meta>): Map<String, List<Meta>> {
    val vis = if (cat == Cat.PHOTOS) base.filter { !it.locked } else base
    return when (sec.key) {
        "pl" -> LocalIndex.playlistNames().associateWith { n -> LocalIndex.playlist(n).filter { it.cat == cat } }
        "album" -> vis.filter { it.album.isNotEmpty() }.groupBy { it.album }
        "artist" -> vis.groupBy { n -> n.name.substringBeforeLast('.').let { if (" - " in it) it.substringBefore(" - ").trim() else "" }.ifEmpty { "Unknown" } }
        "mem" -> vis.groupBy {
            val c = Calendar.getInstance().apply { timeInMillis = it.date * 1000L }
            "${MONTHS[c.get(Calendar.MONTH)]} ${c.get(Calendar.YEAR)}"
        }
        else -> emptyMap()
    }.filterValues { it.isNotEmpty() || sec.key == "pl" }.toSortedMap()
}

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryScreen(cat: Cat, onBack: () -> Unit) {
    val index by LocalIndex.map.collectAsState()
    val items by EncVault.items.collectAsState()
    val real = remember(items) { items.associateBy { it.messageId } }
    val ctx = LocalContext.current
    val secs = remember(cat) { sectionsFor(cat) }
    var secKey by remember(cat) { mutableStateOf(secs[0].key) }
    var sub by remember(cat, secKey) { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<Meta?>(null) }
    var plFor by remember { mutableStateOf<Meta?>(null) }
    var albumFor by remember { mutableStateOf<Meta?>(null) }
    val sec = secs.first { it.key == secKey }

    val base = remember(index, cat) { LocalIndex.inCat(cat) }
    val grp = remember(index, sec, cat) { if (sec.grouped) groups(sec, cat, base) else emptyMap() }
    val list = remember(index, sec, cat, sub) {
        if (sec.grouped) (sub?.let { grp[it] } ?: emptyList()).sortedByDescending { it.date } else flat(sec, cat, base)
    }
    BackHandler(enabled = sub != null) { sub = null }

    fun open(m: Meta, from: List<Meta> = list) {
        val f = real[m.id]
        if (f == null) { TdManager.message.value = tr("Unlock Drive first", "আগে Drive আনলক করুন"); return }
        LocalIndex.markViewed(m.id)
        if (f.isVideo()) launchPlayer(ctx, f, from.mapNotNull { real[it.id] }.filter { it.isVideo() })
        else if (f.isPhoto()) launchPhotoViewer(ctx, f, from.mapNotNull { real[it.id] }.filter { it.isPhoto() })
        else TdManager.download(f, DownloadAction.OPEN)
    }

    if (cat == Cat.PHOTOS) GalleryScreen(real, onBack, onOpen = { m, l -> open(m, l) }, onLong = { menu = it })
    else BlurHeader(
        header = {
            Column {
            GlassTopBar(
                title = { Text(sub ?: catLabel(cat)) },
                navigationIcon = {
                    GlassIconButton(onClick = { if (sub != null) sub = null else onBack() }) { LucideIcon(Lucide.ArrowLeft, tr("Back", "পিছনে")) }
                }
            )
            }
        },
        pinned = {
            Column {
            if (secs.size > 1) LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(secs, key = { it.key }) { s ->
                    PillChip(selected = s.key == secKey, onClick = { secKey = s.key }, label = { Text(s.label) })
                }
            }
}
        }
    ) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = LocalTopInset.current, bottom = LocalNavInset.current)) {
                if (sec.grouped && sub == null) {
                    items(grp.keys.toList(), key = { it }) { g ->
                        Row(
                            Modifier.fillMaxWidth().clickable { sub = g }.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LucideIcon(Lucide.Folder, g)
                            Spacer(Modifier.width(16.dp))
                            Text(g, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                            Text("${grp[g]?.size ?: 0}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    items(list, key = { it.id }) { m ->
                        Row(
                            Modifier.fillMaxWidth().clickable { open(m) }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Thumb(m.toCloud(real), Modifier.size(52.dp), corner = 8.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    (if (m.reaction == 1) "♥ " else if (m.reaction == -1) "✕ " else "") + "${formatSize(m.size)} • ${formatDate(m.date)}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { menu = m }) { Text("⋮") }
                        }
                    }
                }
            }
        }
    }

    menu?.let { m ->
        GlassAlertDialog(
            onDismissRequest = { menu = null },
            title = { Text(m.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (cat == Cat.VIDEOS || cat == Cat.MUSIC || cat == Cat.PHOTOS) {
                        ActionButton(if (m.reaction == 1) tr("Remove like", "লাইক সরান") else tr("Like", "লাইক")) {
                            LocalIndex.setReaction(m.id, if (m.reaction == 1) 0 else 1); menu = null
                        }
                    }
                    if (cat == Cat.VIDEOS) ActionButton(if (m.reaction == -1) tr("Remove dislike", "ডিসলাইক সরান") else tr("Dislike", "ডিসলাইক")) {
                        LocalIndex.setReaction(m.id, if (m.reaction == -1) 0 else -1); menu = null
                    }
                    if (cat == Cat.VIDEOS || cat == Cat.MUSIC) ActionButton(tr("Playlist…", "প্লেলিস্ট…")) { plFor = m; menu = null }
                    if (cat == Cat.MUSIC || cat == Cat.PHOTOS) ActionButton(tr("Album…", "অ্যালবাম…")) { albumFor = m; menu = null }
                    if (cat == Cat.PHOTOS) ActionButton(if (m.locked) tr("Unlock", "আনলক") else tr("Lock", "লক করুন")) {
                        LocalIndex.setLocked(m.id, !m.locked); menu = null
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menu = null }) { Text(tr("Close", "বন্ধ")) } }
        )
    }

    plFor?.let { m ->
        var t by remember(m.id) { mutableStateOf("") }
        GlassAlertDialog(
            onDismissRequest = { plFor = null },
            title = { Text(tr("Playlist", "প্লেলিস্ট")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val cur = index[m.id]?.playlists ?: emptySet()
                    LocalIndex.playlistNames().forEach { n ->
                        ActionButton((if (n in cur) "✓ " else "") + n) { LocalIndex.togglePlaylist(m.id, n); plFor = null }
                    }
                    OutlinedTextField(t, { t = it }, singleLine = true, label = { Text(tr("New playlist", "নতুন প্লেলিস্ট")) })
                }
            },
            confirmButton = {
                TextButton(onClick = { if (t.isNotBlank()) LocalIndex.togglePlaylist(m.id, t.trim()); plFor = null }) { Text(tr("OK", "ঠিক আছে")) }
            },
            dismissButton = { TextButton(onClick = { plFor = null }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }

    albumFor?.let { m ->
        var t by remember(m.id) { mutableStateOf(m.album) }
        GlassAlertDialog(
            onDismissRequest = { albumFor = null },
            title = { Text(tr("Album", "অ্যালবাম")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    LocalIndex.albums().forEach { n -> ActionButton(n) { t = n } }
                    OutlinedTextField(t, { t = it }, singleLine = true, label = { Text(tr("Album name (empty = none)", "অ্যালবামের নাম (খালি = নেই)")) })
                }
            },
            confirmButton = { TextButton(onClick = { LocalIndex.setAlbum(m.id, t.trim()); albumFor = null }) { Text(tr("Save", "সেভ")) } },
            dismissButton = { TextButton(onClick = { albumFor = null }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }
}
