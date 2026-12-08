package com.unofficial.unlimcloud

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private sealed interface DetailState {
    object Loading : DetailState
    object None : DetailState
    class Ready(val data: SidecarData) : DetailState
}

/** ফাইলের বিস্তারিত: ছবি/ভিডিও/অডিও/APK/ZIP/PDF-এর তথ্য ও প্রিভিউ — পুরো ফাইল না নামিয়েই। */
@Composable
fun FileDetailsDialog(f: CloudFile, onDismiss: () -> Unit) {
    var state by remember { mutableStateOf<DetailState>(DetailState.Loading) }
    LaunchedEffect(f.messageId) {
        state = withContext(Dispatchers.IO) {
            val d = SidecarStore.load(f.messageId)
            if (d != null) DetailState.Ready(d) else DetailState.None
        }
    }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (val st = state) {
                    DetailState.Loading -> {
                        Thumb(f, Modifier.fillMaxWidth().height(160.dp), corner = 12.dp)
                        Text("তথ্য আনা হচ্ছে…", style = MaterialTheme.typography.bodySmall)
                        InfoRow("সাইজ", formatSize(f.size))
                    }
                    DetailState.None -> {
                        Thumb(f, Modifier.fillMaxWidth().height(160.dp), corner = 12.dp)
                        InfoRow("সাইজ", formatSize(f.size))
                        InfoRow("তারিখ", formatDate(f.date))
                        Text(
                            "এই ফাইলের প্রিভিউ-তথ্য নেই (পুরনো আপলোড, বা প্রিভিউ বন্ধ ছিল)।",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is DetailState.Ready -> ReadyContent(f, st.data)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("বন্ধ") } }
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(12.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReadyContent(f: CloudFile, d: SidecarData) {
    val m = d.meta
    val image by produceState<ImageBitmap?>(null, d) {
        value = withContext(Dispatchers.IO) {
            (d.bitmap("preview.jpg") ?: d.bitmap("icon.png"))?.asImageBitmap()
        }
    }
    val isApk = d.kind == "apk"
    val img = image
    if (img != null) {
        Image(
            bitmap = img,
            contentDescription = null,
            contentScale = if (isApk) ContentScale.Fit else ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = if (isApk) 96.dp else 220.dp)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        Thumb(f, Modifier.fillMaxWidth().height(160.dp), corner = 12.dp)
    }

    InfoRow("সাইজ", formatSize(f.size))
    InfoRow("তারিখ", formatDate(f.date))
    if (f.folder.isNotEmpty()) InfoRow("ফোল্ডার", f.folder)

    when (d.kind) {
        "photo" -> {
            if (m.has("width")) InfoRow("রেজোলিউশন", "${m.optInt("width")} × ${m.optInt("height")}")
            val ex = m.optJSONObject("exif")
            if (ex != null) {
                ex.optString("date").takeIf { it.isNotEmpty() }?.let { InfoRow("তোলার সময়", it) }
                val cam = listOf(ex.optString("make"), ex.optString("model")).filter { it.isNotEmpty() }.joinToString(" ")
                if (cam.isNotEmpty()) InfoRow("ক্যামেরা", cam)
                ex.optString("aperture").takeIf { it.isNotEmpty() }?.let { InfoRow("অ্যাপারচার", "f/$it") }
                ex.optString("exposure").takeIf { it.isNotEmpty() }?.let { InfoRow("এক্সপোজার", "$it s") }
                ex.optString("iso").takeIf { it.isNotEmpty() }?.let { InfoRow("ISO", it) }
            }
        }
        "video" -> {
            if (m.has("durationMs")) InfoRow("সময়কাল", fmtDuration(m.optLong("durationMs")))
            if (m.optInt("width") > 0) InfoRow("রেজোলিউশন", "${m.optInt("width")} × ${m.optInt("height")}")
            if (m.has("fps")) InfoRow("ফ্রেম রেট", "%.1f fps".format(m.optDouble("fps")))
            if (m.has("bitrate")) InfoRow("বিটরেট", "${m.optLong("bitrate") / 1000} kbps")
            InfoRow("শব্দ", if (m.optBoolean("hasAudio")) "আছে" else "নেই")
            if (m.optBoolean("faststart")) InfoRow("ইনস্ট্যান্ট প্লে", "অপ্টিমাইজড ✓")
            m.optJSONObject("sheet")?.let {
                InfoRow("সিক-প্রিভিউ", "${it.optInt("count")}টি ফ্রেম (প্রতি ${it.optInt("interval")}s)")
            }
        }
        "audio" -> {
            listOf("title" to "শিরোনাম", "artist" to "শিল্পী", "album" to "অ্যালবাম", "genre" to "ধরন", "year" to "সাল")
                .forEach { (k, label) -> m.optString(k).takeIf { it.isNotEmpty() }?.let { InfoRow(label, it) } }
            if (m.has("durationMs")) InfoRow("সময়কাল", fmtDuration(m.optLong("durationMs")))
            if (m.has("bitrate")) InfoRow("বিটরেট", "${m.optLong("bitrate") / 1000} kbps")
        }
        "pdf" -> if (m.has("pages")) InfoRow("পৃষ্ঠা", "${m.optInt("pages")}টি")
        "text" -> m.optString("snippet").takeIf { it.isNotEmpty() }?.let {
            Text(
                it,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 14,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .padding(4.dp)
            )
        }
    }

    m.optJSONObject("apk")?.let { ApkSection(it) }
    if (m.has("entryCount")) ArchiveSection(d, m)

    m.optString("sha256").takeIf { it.isNotEmpty() }?.let {
        InfoRow("SHA-256", it.take(12) + "…" + it.takeLast(6))
    }
}

@Composable
private fun ApkSection(a: JSONObject) {
    InfoRow("অ্যাপের নাম", a.optString("label"))
    InfoRow("প্যাকেজ", a.optString("package"))
    InfoRow("ভার্সন", "${a.optString("versionName")} (${a.optLong("versionCode")})")
    InfoRow("ন্যূনতম Android", androidName(a.optInt("minSdk")))
    InfoRow("টার্গেট Android", androidName(a.optInt("targetSdk")))
    InfoRow("পারমিশন", "${a.optInt("permissionCount")}টি")
    if (a.optBoolean("debuggable")) InfoRow("বিল্ড", "debug")
    a.optString("signerSha256").takeIf { it.isNotEmpty() }?.let { InfoRow("সাইনার", it.take(16) + "…") }
}

@Composable
private fun ArchiveSection(d: SidecarData, m: JSONObject) {
    val entries by produceState<List<ZEntry>>(emptyList(), d) {
        value = withContext(Dispatchers.IO) { d.zipEntries() }
    }
    InfoRow("ভেতরের ফাইল", "${m.optInt("entryCount")}টি")
    InfoRow("আনজিপ সাইজ", formatSize(m.optLong("uncompressed")))
    m.optJSONArray("abis")?.let { arr ->
        InfoRow("আর্কিটেকচার", (0 until arr.length()).joinToString(", ") { arr.getString(it) })
    }
    if (m.optBoolean("truncated")) {
        Text("(প্রথম ৮০০০টি দেখানো হচ্ছে)", style = MaterialTheme.typography.bodySmall)
    }
    if (entries.isNotEmpty()) ArchiveBrowser(entries)
}

private class Row2(val label: String, val isDir: Boolean, val size: Long, val count: Int)

@Composable
private fun ArchiveBrowser(entries: List<ZEntry>) {
    var cwd by remember { mutableStateOf("") }
    val rows = remember(cwd, entries) {
        val dirs = LinkedHashMap<String, LongArray>()   // নাম -> [মোট সাইজ, ফাইল সংখ্যা]
        val files = ArrayList<Row2>()
        for (e in entries) {
            if (!e.name.startsWith(cwd) || e.name == cwd) continue
            val rest = e.name.removePrefix(cwd)
            val slash = rest.indexOf('/')
            if (slash >= 0) {
                val seg = rest.substring(0, slash)
                if (seg.isEmpty()) continue
                val agg = dirs.getOrPut(seg) { LongArray(2) }
                if (!e.isDir) {
                    agg[0] += maxOf(0L, e.size)
                    agg[1] += 1
                }
            } else if (!e.isDir && rest.isNotEmpty()) {
                files.add(Row2(rest, false, e.size, 0))
            }
        }
        dirs.entries.sortedBy { it.key.lowercase() }.map { Row2(it.key, true, it.value[0], it.value[1].toInt()) } +
            files.sortedBy { it.label.lowercase() }
    }

    Text(
        "📂 /" + cwd,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    Box(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(10.dp))) {
        LazyColumn(Modifier.fillMaxWidth()) {
            if (cwd.isNotEmpty()) {
                item {
                    Text(
                        "⬆ উপরে যান",
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                cwd = cwd.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                            }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            items(rows) { r ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = r.isDir) { cwd = cwd + r.label + "/" }
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        (if (r.isDir) "📁 " else "📄 ") + r.label,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        if (r.isDir) "${r.count}টি • ${formatSize(r.size)}" else formatSize(maxOf(0L, r.size)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

internal fun fmtDuration(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

private fun androidName(api: Int): String {
    val v = when (api) {
        24 -> "7.0"; 25 -> "7.1"; 26 -> "8.0"; 27 -> "8.1"; 28 -> "9"; 29 -> "10"; 30 -> "11"
        31 -> "12"; 32 -> "12L"; 33 -> "13"; 34 -> "14"; 35 -> "15"; 36 -> "16"
        else -> null
    }
    return if (v != null) "API $api (Android $v)" else "API $api"
}
