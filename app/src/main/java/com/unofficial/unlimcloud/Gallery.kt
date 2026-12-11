package com.unofficial.unlimcloud

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

private val CAMERA_NAME = Regex("(20\\d{6})[_-](\\d{6})")

/** ফাইলের নাম থেকে তোলার সময় (যেমন 20261210_165035); না পেলে যোগ করার সময় */
private fun captured(m: Meta): Long = capturedMs(m.id, m.name, m.date)

/** তোলার সময়: আপলোডে জমা তারিখ (EXIF/ফাইল) -> নামের তারিখ -> যোগ করার সময় */
internal fun capturedMs(id: Long, name: String, dateSec: Int): Long {
    PhotoStore.entry(id)?.taken?.takeIf { it > 0 }?.let { return it }
    PhotoStore.fromName(name).takeIf { it > 0 }?.let { return it }
    return dateSec * 1000L
}

private fun dayLabel(ms: Long): String {
    fun day(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
    val now = System.currentTimeMillis()
    return when (day(ms)) {
        day(now) -> tr("Today", "আজ")
        day(now - 86_400_000L) -> tr("Yesterday", "গতকাল")
        else -> SimpleDateFormat("d MMM yyyy", Lang.locale).format(Date(ms))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(
    real: Map<Long, CloudFile>,
    onBack: () -> Unit,
    onOpen: (Meta, List<Meta>) -> Unit,
    onLong: (Meta) -> Unit
) {
    val index by LocalIndex.map.collectAsState()
    val ptick by PhotoStore.tick.collectAsState()
    androidx.compose.runtime.LaunchedEffect(Unit) { PhotoStore.kick() }
    var albums by remember { mutableStateOf(false) }
    var album by remember { mutableStateOf<String?>(null) }
    var byCapture by remember { mutableStateOf(true) }
    var compact by remember { mutableStateOf(true) }
    var filter by remember { mutableStateOf(0) }          // 0 সব, 1 ছবি, 2 ভিডিও
    var menu by remember { mutableStateOf<String?>(null) } // null, "main", "view", "filter"
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    val all = remember(index) { LocalIndex.inCat(Cat.PHOTOS) + LocalIndex.inCat(Cat.VIDEOS) }
    val groups = remember(all) {
        val open = all.filter { !it.locked }
        LinkedHashMap<String, List<Meta>>().apply {
            put(tr("Favorites", "প্রিয়"), open.filter { it.reaction == 1 })
            put(tr("Locked", "লক"), all.filter { it.locked })
            open.filter { it.album.isNotEmpty() }.groupBy { it.album }.toSortedMap().forEach { put(it.key, it.value) }
        }.filterValues { it.isNotEmpty() }
    }
    val shown = remember(all, groups, album, byCapture, filter, query, ptick) {
        (album?.let { groups[it] ?: emptyList() } ?: all.filter { !it.locked })
            .filter { filter == 0 || it.cat == (if (filter == 1) Cat.PHOTOS else Cat.VIDEOS) }
            .filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
            .sortedByDescending { if (byCapture) captured(it) else it.date * 1000L }
    }
    val grid = rememberLazyGridState()
    val showAlbums = albums && album == null
    val title = when {
        album != null -> album!!
        showAlbums -> tr("Albums", "অ্যালবাম")
        else -> shown.getOrNull(grid.firstVisibleItemIndex)?.let { dayLabel(if (byCapture) captured(it) else it.date * 1000L) } ?: tr("Photos", "ছবি")
    }

    BackHandler {
        when {
            menu != null -> menu = null
            searching -> { searching = false; query = "" }
            album != null -> album = null
            albums -> albums = false
            else -> onBack()
        }
    }

    val nodes = remember { newBlurNodes() }
    val dark = LocalIsDark.current
    val accent = MaterialTheme.colorScheme.primary

    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        // গ্রিড + হেডার: নিচের বার ও মেনুর ব্লারের উৎস
        Box(Modifier.fillMaxSize().blurSource(nodes).background(MaterialTheme.colorScheme.background)) {
            BlurHeader(header = {
                if (searching) PillSearchBar(query, { query = it }, tr("Search", "খুঁজুন"), onClose = { searching = false; query = "" }) else Row(
                    Modifier.fillMaxWidth().height(72.dp).padding(start = 18.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (searching) OutlinedTextField(
                        query, { query = it }, singleLine = true, modifier = Modifier.weight(1f),
                        placeholder = { Text(tr("Search", "খুঁজুন")) }, shape = CircleShape
                    ) else Text(title, Modifier.weight(1f), fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    GlassIconButton(onClick = { menu = "main" }) { LucideIcon(Lucide.MoreVertical) }
                }
            }) {
                val pad = PaddingValues(top = LocalTopInset.current, bottom = 88.dp)
                if (showAlbums) LazyVerticalGrid(
                    GridCells.Fixed(2), Modifier.fillMaxSize(), contentPadding = pad,
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(groups.keys.toList()) { name ->
                        Column(Modifier.padding(horizontal = 6.dp).clickable { album = name }) {
                            val list = groups[name]!!
                            // লক করা ছবির প্রচ্ছদ দেখানো হয় না
                            if (list.first().locked) Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) { LucideIcon(Lucide.Lock) }
                            else Thumb(list.first().toCloud(real), Modifier.fillMaxWidth().aspectRatio(1f), corner = 16.dp)
                            Text("$name  ${list.size}", Modifier.padding(6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else LazyVerticalGrid(
                    GridCells.Fixed(if (compact) 4 else 3), Modifier.fillMaxSize(), state = grid, contentPadding = pad,
                    horizontalArrangement = Arrangement.spacedBy(1.5.dp), verticalArrangement = Arrangement.spacedBy(1.5.dp)
                ) {
                    items(shown, key = { it.id }) { m ->
                        Box(Modifier.aspectRatio(1f).combinedClickable(onClick = { onOpen(m, shown) }, onLongClick = { onLong(m) })) {
                            Thumb(m.toCloud(real), Modifier.fillMaxSize(), corner = 0.dp)
                            if (m.cat == Cat.VIDEOS) Box(
                                Modifier.align(Alignment.BottomStart).padding(6.dp).size(20.dp)
                                    .clip(CircleShape).background(Color(0x80000000)),
                                contentAlignment = Alignment.Center
                            ) { LucideIcon(Lucide.Play, tint = Color.White, iconSize = 10.dp) }
                        }
                    }
                }
            }
        }

        // নিচে: Photo/Albums ক্যাপসুল ও গোল সার্চ বাটন
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.size(width = 200.dp, height = 56.dp).glassPane(nodes, CircleShape) { origin }.padding(4.dp)) {
                listOf(false to tr("Photo", "ছবি"), true to tr("Albums", "অ্যালবাম")).forEach { (isAlbums, label) ->
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                            .background(if (albums == isAlbums) (if (dark) Color(0x24FFFFFF) else Color(0x17000000)) else Color.Transparent)
                            .clickable { albums = isAlbums; album = null },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                    ) {
                        LucideIcon(if (isAlbums) Lucide.Folder else Lucide.Image, iconSize = 22.dp)
                        Text(label, fontSize = 11.sp, lineHeight = 14.sp)
                    }
                }
            }
            Box(
                Modifier.size(56.dp).glassPane(nodes, CircleShape) { origin }
                    .clickable { searching = !searching; query = ""; albums = false },
                contentAlignment = Alignment.Center
            ) { LucideIcon(Lucide.Search, iconSize = 24.dp) }
        }

        // ৩-ডট মেনু (একই উইন্ডোতে, তাই পেছনটা ঝাপসা হয়)
        if (menu != null) {
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) { menu = null })
            Column(
                Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 10.dp, end = 62.dp)
                    .width(240.dp).glassPane(nodes, RoundedCornerShape(26.dp)) { origin }.padding(vertical = 8.dp)
            ) {
                @Composable
                fun item(text: String, sub: String? = null, checked: Boolean = false, arrow: Boolean = false, onClick: () -> Unit) {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(text, fontSize = 16.sp, color = if (checked) accent else LocalContentColor.current)
                            if (sub != null) Text(sub, fontSize = 13.sp, color = LocalContentColor.current.copy(alpha = 0.5f))
                        }
                        if (checked) LucideIcon(Lucide.Check, tint = accent, iconSize = 20.dp)
                        if (arrow) LucideIcon(SIcon.Chevron, iconSize = 20.dp)
                    }
                }
                val views = listOf(true to tr("Compact", "ঘন"), false to tr("Comfortable", "বড়"))
                val filters = listOf(tr("All items", "সব"), tr("Photos", "ছবি"), tr("Videos", "ভিডিও"))
                when (menu) {
                    "view" -> views.forEach { (v, l) -> item(l, checked = compact == v) { compact = v; menu = null } }
                    "filter" -> filters.forEachIndexed { i, l -> item(l, checked = filter == i) { filter = i; menu = null } }
                    else -> {
                        item(tr("Sort by capture date", "তোলার তারিখ অনুযায়ী"), checked = byCapture) { byCapture = true; menu = null }
                        item(tr("Sort by date added", "যোগের তারিখ অনুযায়ী"), checked = !byCapture) { byCapture = false; menu = null }
                        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                        item(tr("View", "ভিউ"), sub = views.first { it.first == compact }.second, arrow = true) { menu = "view" }
                        item(tr("Filter", "ফিল্টার"), sub = filters[filter], arrow = true) { menu = "filter" }
                    }
                }
            }
        }
    }
}
