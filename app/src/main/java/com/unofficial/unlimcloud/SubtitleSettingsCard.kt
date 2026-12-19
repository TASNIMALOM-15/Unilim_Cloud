package com.unofficial.unlimcloud

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val SUB_ENCODINGS = listOf(
    "UTF-8", "UTF-16", "ISO-8859-1", "windows-1252", "windows-1251", "windows-1256",
    "GBK", "Big5", "Shift_JIS", "EUC-KR", "TIS-620"
)

@Composable
private fun SubSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** মেনু ট্যাবে সাবটাইটেল কাস্টমাইজেশন কার্ড */
@Composable
fun SubtitleSettingsCard() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { PlayerSettings.init(ctx) }
    val size by PlayerSettings.subSize.collectAsState()
    val color by PlayerSettings.subColor.collectAsState()
    val bg by PlayerSettings.subBg.collectAsState()
    val bold by PlayerSettings.subBold.collectAsState()
    val italic by PlayerSettings.subItalic.collectAsState()
    val font by PlayerSettings.subFont.collectAsState()
    val pos by PlayerSettings.subPos.collectAsState()
    val enc by PlayerSettings.subEncoding.collectAsState()
    val langsRaw by PlayerSettings.subLangs.collectAsState()
    val langs = langsRaw.split(',').filter { it.isNotEmpty() }

    val families = listOf(
        tr("Default", "ডিফল্ট") to FontFamily.Default,
        "Sans" to FontFamily.SansSerif,
        "Serif" to FontFamily.Serif,
        "Mono" to FontFamily.Monospace,
        "Casual" to FontFamily.Cursive
    )

    GlassCard {
        SectionHeader(tr("Subtitle customization", "সাবটাইটেল কাস্টমাইজেশন"))

        Box(
            Modifier.fillMaxWidth().background(Color(0xFF3A3A3A)).padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                tr("Subtitle preview", "সাবটাইটেল প্রিভিউ"),
                modifier = Modifier.background(Color(bg)),
                color = Color(color),
                fontSize = size.sp,
                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                fontFamily = families[font].second
            )
        }

        Spacer(Modifier.height(12.dp))
        Text(tr("Font size", "ফন্ট সাইজ") + ": ${size.toInt()}", style = MaterialTheme.typography.labelLarge)
        Slider(value = size, onValueChange = { PlayerSettings.setSubSize(Math.round(it).toFloat()) }, valueRange = 14f..40f)

        Text(tr("Font", "ফন্ট"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            families.forEachIndexed { i, f ->
                GlassChip(selected = font == i, onClick = { PlayerSettings.setSubFont(i) }, label = { Text(f.first) })
            }
        }

        Spacer(Modifier.height(12.dp))
        SubSwitchRow(tr("Bold", "বোল্ড"), bold) { PlayerSettings.setSubBold(it) }
        SubSwitchRow(tr("Italic", "ইটালিক"), italic) { PlayerSettings.setSubItalic(it) }

        Spacer(Modifier.height(12.dp))
        Text(tr("Text color", "লেখার রঙ"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                tr("White", "সাদা") to 0xFFFFFFFF,
                tr("Yellow", "হলুদ") to 0xFFFFEB3B,
                tr("Green", "সবুজ") to 0xFF76FF03,
                tr("Cyan", "আকাশি") to 0xFF00E5FF,
                tr("Orange", "কমলা") to 0xFFFFA726
            ).forEach { (name, c) ->
                GlassChip(
                    selected = color == c.toInt(),
                    onClick = { PlayerSettings.setSubColor(c.toInt()) },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("● ", color = Color(c.toInt()))
                            Text(name)
                        }
                    }
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(tr("Background", "ব্যাকগ্রাউন্ড"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                tr("None", "নেই") to 0x00000000,
                tr("Semi-transparent", "আধা-স্বচ্ছ") to 0x99000000,
                tr("Black", "কালো") to 0xFF000000
            ).forEach { (name, c) ->
                GlassChip(selected = bg == c.toInt(), onClick = { PlayerSettings.setSubBg(c.toInt()) }, label = { Text(name) })
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(tr("Position (height from bottom)", "অবস্থান (নিচ থেকে উচ্চতা)") + ": ${(pos * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
        Slider(value = pos, onValueChange = { PlayerSettings.setSubPos(Math.round(it * 100) / 100f) }, valueRange = 0f..0.4f)

        Spacer(Modifier.height(12.dp))
        Text(tr("Preferred subtitle languages", "পছন্দের সাবটাইটেল ভাষা"), style = MaterialTheme.typography.labelLarge)
        Text(
            tr("Tap several; earlier picks win. None = default behaviour.", "একাধিক বাছা যায়; আগেরটি অগ্রাধিকার পায়। কিছু না বাছলে ডিফল্ট।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("bn" to "বাংলা", "en" to "English", "hi" to "हिन्दी", "ar" to "العربية", "ur" to "اردو").forEach { (code, label) ->
                GlassChip(
                    selected = code in langs,
                    onClick = {
                        val n = if (code in langs) langs - code else langs + code
                        PlayerSettings.setSubLangs(n.joinToString(","))
                    },
                    label = { Text(label) }
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(tr("Subtitle file encoding", "সাবটাইটেল ফাইলের এনকোডিং"), style = MaterialTheme.typography.labelLarge)
        Text(
            tr("Used when you add an external subtitle file (.srt .vtt .ass).", "বাইরের সাবটাইটেল ফাইল (.srt .vtt .ass) যোগ করার সময় ব্যবহৃত হয়।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SUB_ENCODINGS.forEach { e ->
                GlassChip(selected = enc == e, onClick = { PlayerSettings.setSubEncoding(e) }, label = { Text(e) })
            }
        }
    }
}
