package com.unofficial.unlimcloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** আপলোডের সময় প্রিভিউ/থাম্বনেইল/মেটাডাটা তৈরির সেটিংস */
@Composable
fun PreviewSettingsCard() {
    val enabled by MediaPrepSettings.enabled.collectAsState()
    val interval by MediaPrepSettings.sheetIntervalSec.collectAsState()
    val wifiOrig by MediaPrepSettings.wifiOnlyOriginal.collectAsState()
    val wifiPre by MediaPrepSettings.prefetchWifiOnly.collectAsState()
    val budget by MediaPrepSettings.lowresBudgetMb.collectAsState()
    val vidMedia by MediaPrepSettings.videoAsMedia.collectAsState()

    GlassCard {
        SectionHeader(tr("Previews and metadata", "প্রিভিউ ও মেটাডাটা"))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("Create thumbnails, previews and file info on upload", "আপলোডের সময় থাম্বনেইল, প্রিভিউ ও ফাইলের তথ্য তৈরি করুন"),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            Switch(checked = enabled, onCheckedChange = { MediaPrepSettings.setEnabled(it) })
        }
        Text(
            tr("For photos, videos, audio, APK, ZIP and PDF. Runs in the background without slowing uploads.", "ছবি, ভিডিও, অডিও, APK, ZIP, PDF-এর জন্য। আপলোডের গতি কমে না — কাজ ব্যাকগ্রাউন্ডে চলে।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (enabled) {
            Spacer(Modifier.height(12.dp))
            Text(tr("Video seek preview: one frame every how many seconds", "ভিডিও সিক-প্রিভিউ: প্রতি কত সেকেন্ডে একটি ফ্রেম"), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4, 8, 15, 30).forEach { sec ->
                    GlassChip(
                        selected = interval == sec,
                        onClick = { MediaPrepSettings.setSheetInterval(sec) },
                        label = { Text("${sec}s") }
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Upload videos as video (original quality, streams in Telegram)", "ভিডিও ভিডিও হিসেবে আপলোড (মূল কোয়ালিটি, টেলিগ্রামে স্ট্রিম হয়)"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = vidMedia, onCheckedChange = { MediaPrepSettings.setVideoAsMedia(it) })
        }
        Spacer(Modifier.height(16.dp))
        Text(tr("Photo cache (encrypted Drive)", "ছবির ক্যাশ (এনক্রিপ্টেড Drive)"), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Load originals automatically only on WiFi", "মূল ছবি নিজে থেকে শুধু WiFi-তে নামান"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = wifiOrig, onCheckedChange = { MediaPrepSettings.setWifiOnlyOriginal(it) })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Save low-res copies in background only on WiFi", "low-res কপি ব্যাকগ্রাউন্ডে শুধু WiFi-তে জমান"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = wifiPre, onCheckedChange = { MediaPrepSettings.setPrefetchWifiOnly(it) })
        }
        Spacer(Modifier.height(6.dp))
        Text(tr("Low-res cache limit", "low-res ক্যাশের সীমা"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1024 to "1 GB", 2048 to "2 GB", 4096 to "4 GB", 8192 to "8 GB").forEach { (mb, label) ->
                GlassChip(selected = budget == mb, onClick = { MediaPrepSettings.setLowresBudgetMb(mb) }, label = { Text(label) })
            }
        }
    }
}
