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

    GlassCard {
        SectionHeader("প্রিভিউ ও মেটাডাটা")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "আপলোডের সময় থাম্বনেইল, প্রিভিউ ও ফাইলের তথ্য তৈরি করুন",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            Switch(checked = enabled, onCheckedChange = { MediaPrepSettings.setEnabled(it) })
        }
        Text(
            "ছবি, ভিডিও, অডিও, APK, ZIP, PDF-এর জন্য। আপলোডের গতি কমে না — কাজ ব্যাকগ্রাউন্ডে চলে।",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (enabled) {
            Spacer(Modifier.height(12.dp))
            Text("ভিডিও সিক-প্রিভিউ: প্রতি কত সেকেন্ডে একটি ফ্রেম", style = MaterialTheme.typography.labelLarge)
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
    }
}
