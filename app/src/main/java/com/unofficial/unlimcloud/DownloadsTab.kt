package com.unofficial.unlimcloud

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ============================================================ Download ট্যাব (আপলোড + ডাউনলোড)

@Composable
fun DownloadsScreen() {
    val transfers by TdManager.transfers.collectAsState()
    val failedUp by TdManager.failedUploads.collectAsState()
    val failedDown by TdManager.failedDownloads.collectAsState()
    val done by TdManager.recentDone.collectAsState()
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val upPaused by TdManager.uploadsPaused.collectAsState()
    val prevProg by MetaPipeline.progress.collectAsState()
    var showSet by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(0) }   // 0 সব, 1 চলমান, 2 ডাউনলোড, 3 আপলোড, 4 সম্পন্ন, 5 ব্যর্থ, 6 প্রস্তুতি/প্রিভিউ
    val tAll = transfers.values.toList()
    val tShown = when (filter) { 0, 1 -> tAll; 2 -> tAll.filter { !it.upload }; 3 -> tAll.filter { it.upload }; 6 -> tAll.filter { it.preparing }; else -> emptyList() }
    val fuShown = if (filter == 0 || filter == 3 || filter == 5) failedUp else emptyList()
    val fdShown = if (filter == 0 || filter == 2 || filter == 5) failedDown else emptyList()
    val doneShown = when (filter) { 0, 4 -> done; 2 -> done.filter { !it.upload }; 3 -> done.filter { it.upload }; else -> emptyList() }
    val showPrev = (filter == 0 || filter == 1 || filter == 6) && prevProg.second > 0

    BlurHeader(
        header = {
            GlassTopBar(
                title = { Text("Download") },
                actions = {
                    if (done.isNotEmpty()) {
                        TextButton(onClick = { TdManager.clearDone() }) { Text(tr("Clear list", "তালিকা মুছুন")) }
                    }
                }
            )
        }
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp + LocalTopInset.current, bottom = 4.dp + LocalNavInset.current)
        ) {
            item {
                val chips = listOf(
                    tr("All", "সব") to (tAll.size + failedUp.size + failedDown.size + done.size),
                    tr("Ongoing", "চলমান") to tAll.size,
                    tr("Download", "ডাউনলোড") to tAll.count { !it.upload },
                    tr("Upload", "আপলোড") to tAll.count { it.upload },
                    tr("Done", "সম্পন্ন") to done.size,
                    tr("Failed", "ব্যর্থ") to (failedUp.size + failedDown.size),
                    tr("Preparing/Previews", "প্রস্তুতি/প্রিভিউ") to (tAll.count { it.preparing } + (prevProg.second - prevProg.first))
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    chips.forEachIndexed { i, (label, n) ->
                        val on = filter == i
                        Box(Modifier.padding(top = 9.dp, end = 6.dp)) {
                            Box(
                                Modifier.clip(RoundedCornerShape(20.dp))
                                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
                                    .clickable { filter = i }.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    label, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (n > 0) Box(
                                Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-9).dp).heightIn(min = 17.dp).widthIn(min = 17.dp)
                                    .clip(RoundedCornerShape(9.dp)).background(if (i == 5) ErrorRed else MaterialTheme.colorScheme.tertiary)
                                    .padding(horizontal = 5.dp),
                                contentAlignment = Alignment.Center
                            ) { Text(if (n > 999) "999+" else n.toString(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiary) }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().clickable { showSet = !showSet }.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Transfer settings", "ট্রান্সফার সেটিংস"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    LucideIcon(if (showSet) Lucide.ChevronUp else Lucide.ChevronDown, iconSize = 20.dp)
                }
                if (showSet) TransferSettingsCard()
            }
            if (upPaused) item {
                Text(tr("Uploads paused — running ones will finish, queued ones wait.", "আপলোড বিরতিতে — চলমানগুলো শেষ হবে, সারির গুলো অপেক্ষায়।"),
                    style = MaterialTheme.typography.bodySmall, color = ErrorRed, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
            }
            if (tShown.isEmpty() && fuShown.isEmpty() && fdShown.isEmpty() && doneShown.isEmpty() && !showPrev) {
                item {
                    GlassCard {
                        Text(tr("No downloads or uploads.", "কোনো ডাউনলোড বা আপলোড নেই।"), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (showPrev) item {
                GlassSurface(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text(
                            tr("Preview (Thumbnail, seek-sheet, album art) uploading • ${prevProg.first}/${prevProg.second} done",
                                "প্রিভিউ (থাম্বনেইল, সিক-শিট, অ্যালবাম আর্ট) আপলোড হচ্ছে • ${prevProg.first}/${prevProg.second} শেষ"),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = prevProg.first.toFloat() / prevProg.second.coerceAtLeast(1), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            if (tShown.isNotEmpty()) {
                item { SectionHeader(tr("In progress", "চলমান")) }
                item {
                    // মোট বাকি সাইজ, সম্মিলিত গতি ও আনুমানিক শেষ হওয়ার সময়
                    val remain = transfers.values.sumOf { t ->
                        if (t.total <= 0L) 0L else if (t.preparing || t.state == TState.QUEUED) t.total else (t.total * (1f - t.progress)).toLong()
                    }
                    val spd = transfers.values.sumOf { if (it.state == TState.ACTIVE && !it.preparing) it.speed else 0L }
                    if (remain > 0L && spd > 0L) {
                        Text(
                            tr("Remaining ${formatSize(remain)} • ${formatSize(spd)}/s • about ${formatEta(remain / spd)} left",
                                "বাকি ${formatSize(remain)} • ${formatSize(spd)}/সে • আনুমানিক ${formatEta(remain / spd)} বাকি"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (transfers.values.any { !it.upload && !it.preparing }) {
                            TextButton(onClick = { TdManager.pauseAllDownloads() }) { Text(tr("Pause all", "সব বিরতি")) }
                            TextButton(onClick = { TdManager.resumeAllDownloads() }) { Text(tr("Resume all", "সব চালু")) }
                        }
                        if (transfers.values.any { it.upload } || upPaused) {
                            TextButton(onClick = { TdManager.setUploadsPaused(!upPaused) }) {
                                Text(if (upPaused) tr("Resume uploads", "আপলোড চালু") else tr("Pause uploads", "আপলোড বিরতি"))
                            }
                        }
                        TextButton(onClick = { TdManager.cancelAll() }) { Text(tr("Cancel all", "সব বাতিল"), color = ErrorRed) }
                    }
                }
                items(tShown, key = { "t_${it.fileId}" }) { t ->
                    GlassSurface(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(22.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LucideIcon(
                                if (t.upload) Lucide.ArrowUp else Lucide.ArrowDown,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    t.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Spacer(Modifier.height(4.dp))
                                LinearProgressIndicator(progress = t.progress, modifier = Modifier.fillMaxWidth())
                                Text(
                                    transferStatus(t),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!t.upload && !t.preparing) {
                                TextButton(onClick = {
                                    if (t.state == TState.PAUSED) TdManager.resumeDownload(t.fileId)
                                    else TdManager.pauseDownload(t.fileId)
                                }) { Text(if (t.state == TState.PAUSED) tr("Resume", "চালু") else tr("Pause", "বিরতি")) }
                            }
                            IconButton(onClick = { TdManager.cancelTransfer(t) }) {
                                LucideIcon(Lucide.X, tr("Cancel", "বাতিল"))
                            }
                        }
                    }
                }
            }

            if (fuShown.isNotEmpty() || fdShown.isNotEmpty()) {
                item { SectionHeader(tr("Failed", "ব্যর্থ"), ErrorRed) }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { TdManager.retryAllFailed() }) { Text(tr("Retry all", "সব আবার চেষ্টা")) }
                        TextButton(onClick = { TdManager.discardAllFailed() }) { Text(tr("Discard all", "সব বাদ"), color = ErrorRed) }
                    }
                }
                items(fuShown, key = { "fu_${it.id}" }) { f ->
                    FailedRow(
                        tr("Upload failed: ", "আপলোড ব্যর্থ: ") + f.name,
                        onRetry = { TdManager.retryUpload(f) },
                        onDiscard = { TdManager.discardFailed(f) }
                    )
                }
                items(fdShown, key = { "fd_${it.file.messageId}" }) { f ->
                    FailedRow(
                        tr("Download failed: ", "ডাউনলোড ব্যর্থ: ") + f.file.name,
                        onRetry = { TdManager.retryDownload(f) },
                        onDiscard = { TdManager.discardDownload(f) }
                    )
                }
            }

            if (doneShown.isNotEmpty()) {
                item { SectionHeader(tr("Completed", "সম্পন্ন")) }
                items(doneShown, key = { "d_${it.time}_${it.name}" }) { d ->
                    GlassSurface(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(22.dp),
                        withShadow = false
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LucideIcon(
                                if (d.upload) Lucide.ArrowUp else Lucide.ArrowDown,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    (if (d.upload) tr("Uploaded", "আপলোড সম্পন্ন") else tr("Downloaded", "ডাউনলোড সম্পন্ন")) + " • " + timeFmt.format(Date(d.time)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FailedRow(text: String, onRetry: () -> Unit, onDiscard: () -> Unit) {
    GlassSurface(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = RoundedCornerShape(22.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(ErrorRed),
                contentAlignment = Alignment.Center
            ) { Text("!", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            Spacer(Modifier.width(12.dp))
            Text(
                text,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = ErrorRed,
                style = MaterialTheme.typography.bodyMedium
            )
            TextButton(onClick = onRetry) { Text(tr("Retry", "আবার চেষ্টা")) }
            TextButton(onClick = onDiscard) { Text(tr("Dismiss", "বাদ দিন")) }
        }
    }
}

// ------------------------------------------------------------ অবস্থার লেখা ও সেটিংস

private fun formatEta(sec: Long): String = when {
    sec >= 3600 -> tr("${sec / 3600} h ${(sec % 3600) / 60} min", "${sec / 3600} ঘ ${(sec % 3600) / 60} মি")
    sec >= 60 -> tr("${sec / 60} min ${sec % 60} s", "${sec / 60} মি ${sec % 60} সে")
    else -> tr("$sec s", "$sec সে")
}

private fun transferStatus(t: Transfer): String {
    val pct = (t.progress * 100).toInt()
    return when {
        t.preparing && t.state == TState.QUEUED -> tr("Waiting in upload queue", "আপলোডের সারিতে অপেক্ষায়")
        t.preparing -> tr("Preparing • $pct%", "প্রস্তুত হচ্ছে • $pct%")
        t.state == TState.QUEUED -> tr("Queued", "সারিতে অপেক্ষায়") + if (pct > 0) " • $pct%" else ""
        t.state == TState.PAUSED -> tr("Paused • $pct%", "বিরতিতে • $pct%")
        t.speed > 0L -> {
            val eta = if (t.total > 0L) ((t.total * (1f - t.progress)) / t.speed).toLong() else -1L
            tr("$pct% • ${formatSize(t.speed)}/s", "$pct% • ${formatSize(t.speed)}/সে") + if (eta >= 0L) tr(" • ${formatEta(eta)} left", " • বাকি ${formatEta(eta)}") else ""
        }
        else -> "$pct%"
    }
}

/** সেটিংসে: একসাথে কয়টি ফাইল ডাউনলোড/আপলোড হবে */
@Composable
internal fun TransferSettingsCard() {
    val dl by TdManager.maxDownloads.collectAsState()
    val ul by TdManager.maxUploads.collectAsState()
    GlassCard {
        SectionHeader(tr("Transfers and speed", "ট্রান্সফার ও গতি"))
        CountSlider(tr("Simultaneous downloads", "একসাথে ডাউনলোড"), dl, 1, 8) { TdManager.setMaxDownloads(it) }
        CountSlider(tr("Simultaneous uploads", "একসাথে আপলোড"), ul, 1, 6) { TdManager.setMaxUploads(it) }
        val wifi by TdManager.wifiOnly.collectAsState()
        val paused by TdManager.uploadsPaused.collectAsState()
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Wi-Fi only (no new transfers on mobile data)", "শুধু Wi-Fi (মোবাইল ডেটায় নতুন ট্রান্সফার নয়)"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(wifi, { TdManager.setWifiOnly(it) })
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Pause uploads", "আপলোড বিরতি"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(paused, { TdManager.setUploadsPaused(it) })
        }
        Text(
            tr("A higher number runs more files at once. Lower it on a weak network.", "বেশি সংখ্যা মানে একসাথে বেশি ফাইল চলবে। নেটওয়ার্ক দুর্বল হলে কমিয়ে দিন।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun CountSlider(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text("$value", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(),
            steps = max - min - 1
        )
    }
}
