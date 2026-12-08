package com.unofficial.unlimcloud

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private class StylePreset(val name: String, val apply: (AppearanceState) -> AppearanceState)

private val presets = listOf(
    StylePreset("ক্লাসিক") {
        it.copy(source = BgSource.DEFAULT, accent = 0, amoled = false, glassAlpha = 0.25f, brightness = 0f, blur = 0f, themeMode = ThemeMode.AUTO)
    },
    StylePreset("সাগর") {
        it.copy(source = BgSource.GRADIENT, gradientIndex = 2, accent = 1, amoled = false, glassAlpha = 0.28f, brightness = 0f, themeMode = ThemeMode.LIGHT)
    },
    StylePreset("সূর্যাস্ত") {
        it.copy(source = BgSource.GRADIENT, gradientIndex = 1, accent = 5, amoled = false, glassAlpha = 0.3f, brightness = 0f, themeMode = ThemeMode.LIGHT)
    },
    StylePreset("গোলাপি") {
        it.copy(source = BgSource.GRADIENT, gradientIndex = 5, accent = 3, amoled = false, glassAlpha = 0.3f, brightness = 0f, themeMode = ThemeMode.LIGHT)
    },
    StylePreset("মধ্যরাত") {
        it.copy(source = BgSource.GRADIENT, gradientIndex = 6, accent = 2, amoled = false, glassAlpha = 0.2f, brightness = 0f, themeMode = ThemeMode.DARK)
    },
    StylePreset("AMOLED কালো") {
        it.copy(source = BgSource.DEFAULT, accent = 1, amoled = true, glassAlpha = 0.18f, brightness = 0f, blur = 0f, themeMode = ThemeMode.DARK)
    }
)

/** সেটিংসে: রেডিমেড স্টাইল, অ্যাক্সেন্ট রঙ, AMOLED কালো ও লেখার আকার */
@Composable
internal fun StyleCard() {
    val ap by Appearance.state.collectAsState()

    GlassCard {
        SectionHeader("থিম ও স্টাইল")

        SectionHeader("রেডিমেড স্টাইল (এক ট্যাপে)")
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEach { p ->
                GlassChip(selected = false, onClick = { Appearance.update { p.apply(it) } }, label = { Text(p.name) })
            }
        }

        SectionHeader("অ্যাক্সেন্ট রঙ")
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (Build.VERSION.SDK_INT >= 31) {
                Swatch(
                    Brush.sweepGradient(listOf(Color(0xFFEA4335), Color(0xFFFBBC05), Color(0xFF34A853), Color(0xFF4285F4), Color(0xFFEA4335))),
                    selected = ap.accent == -1
                ) { Appearance.update { it.copy(accent = -1) } }
            }
            Appearance.accents.forEachIndexed { i, a ->
                Swatch(Brush.linearGradient(listOf(a.color, a.color)), selected = ap.accent == i) {
                    Appearance.update { it.copy(accent = i) }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            Text(
                "প্রথম গোল রঙটি আপনার ফোনের ওয়ালপেপার থেকে নেওয়া সিস্টেম রঙ (Material You)।",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("AMOLED কালো", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "ডার্ক থিমে ডিফল্ট ব্যাকগ্রাউন্ড খাঁটি কালো হয় (ব্যাটারি সাশ্রয়)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = ap.amoled, onCheckedChange = { v -> Appearance.update { it.copy(amoled = v) } })
        }

        LabeledSlider(
            label = "লেখার আকার",
            value = ap.fontScale,
            range = 0.8f..1.4f,
            shown = "${(ap.fontScale * 100).toInt()}%"
        ) { v -> Appearance.update { it.copy(fontScale = v) } }
    }
}

@Composable
private fun Swatch(brush: Brush, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(brush)
            .border(
                if (selected) 3.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.onBackground else Color.White.copy(alpha = 0.6f),
                CircleShape
            )
            .clickable(onClick = onClick)
    ) {}
}
