package com.unofficial.unlimcloud

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
private fun PlayerSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** মেনু ট্যাবে "Video player customization" কার্ড */
@Composable
fun PlayerSettingsCard() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { PlayerSettings.init(ctx) }
    val dt by PlayerSettings.doubleTapSeek.collectAsState()
    val sec by PlayerSettings.seekSeconds.collectAsState()
    val br by PlayerSettings.brightnessSwipe.collectAsState()
    val vol by PlayerSettings.volumeSwipe.collectAsState()
    val hs by PlayerSettings.horizontalSeek.collectAsState()
    val pz by PlayerSettings.pinchZoom.collectAsState()
    val asp by PlayerSettings.defaultAspect.collectAsState()
    val rot by PlayerSettings.defaultRotation.collectAsState()
    val qs by PlayerSettings.quickSeekSec.collectAsState()
    val bo by PlayerSettings.boostEnabled.collectAsState()
    val bm by PlayerSettings.boostMaxPct.collectAsState()
    val bh by PlayerSettings.boostHeadphones.collectAsState()
    val spd by PlayerSettings.defaultSpeed.collectAsState()
    val remSpd by PlayerSettings.rememberSpeed.collectAsState()
    val cpp by PlayerSettings.centerPlayPause.collectAsState()
    val pm by PlayerSettings.playMode.collectAsState()
    val cb by PlayerSettings.continueBtn.collectAsState()
    val cs by PlayerSettings.continueSecs.collectAsState()
    val al by PlayerSettings.audioLang.collectAsState()
    val ds by PlayerSettings.delayStepMs.collectAsState()
    val nm by PlayerSettings.nightMode.collectAsState()
    val nl by PlayerSettings.nightIntensity.collectAsState()
    val hdr by PlayerSettings.hdrMode.collectAsState()

    GlassCard {
        SectionHeader(tr("Video player customization", "ভিডিও প্লেয়ার কাস্টমাইজেশন"))
        PerfectSettings()
        PlayerSwitchRow(tr("Double tap to seek", "ডাবল ট্যাপ করে সিক"), dt) { PlayerSettings.setDoubleTap(it) }
        Text(
            tr("Double tap left / right side of the screen", "স্ক্রিনের বাম / ডান পাশে ডাবল ট্যাপ করুন"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (dt) {
            Spacer(Modifier.height(8.dp))
            Text(tr("Seek amount", "কত সেকেন্ড সিক হবে"), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 30).forEach { s ->
                    GlassChip(selected = sec == s, onClick = { PlayerSettings.setSeekSeconds(s) }, label = { Text("${s}s") })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("Double tap center to play/pause", "মাঝখানে ডাবল ট্যাপে প্লে/পজ"), cpp) { PlayerSettings.setCenterPlayPause(it) }
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("Swipe for brightness", "সোয়াইপ করে ব্রাইটনেস"), br) { PlayerSettings.setBrightnessSwipe(it) }
        Text(
            tr("Swipe up/down on the left side", "বাম পাশে উপর/নিচে সোয়াইপ"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("Swipe for volume", "সোয়াইপ করে ভলিউম"), vol) { PlayerSettings.setVolumeSwipe(it) }
        Text(
            tr("Swipe up/down on the right side", "ডান পাশে উপর/নিচে সোয়াইপ"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("Swipe left/right to seek", "ডানে/বামে সোয়াইপ করে সিক"), hs) { PlayerSettings.setHorizontalSeek(it) }
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("Pinch to zoom", "পিঞ্চ করে জুম"), pz) { PlayerSettings.setPinchZoom(it) }
        Spacer(Modifier.height(12.dp))
        Text(tr("Default screen size", "ডিফল্ট স্ক্রিন সাইজ"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                tr("Fit", "ফিট"),
                tr("Crop to fill", "ক্রপ"),
                tr("Stretch", "স্ট্রেচ"),
                tr("Original", "অরিজিনাল")
            ).forEachIndexed { i, label ->
                GlassChip(selected = asp == i, onClick = { PlayerSettings.setDefaultAspect(i) }, label = { Text(label) })
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("Default rotation", "ডিফল্ট রোটেশন"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(tr("Auto", "অটো"), tr("Landscape", "ল্যান্ডস্কেপ"), tr("Portrait", "পোর্ট্রেট")).forEachIndexed { i, label ->
                GlassChip(selected = rot == i, onClick = { PlayerSettings.setDefaultRotation(i) }, label = { Text(label) })
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("Quick seek buttons", "কুইক সিক বাটন"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5, 10, 30).forEach { s2 ->
                GlassChip(selected = qs == s2, onClick = { PlayerSettings.setQuickSeek(s2) }, label = { Text("${s2}s") })
            }
        }
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("Volume boost", "ভলিউম বুস্ট"), bo) { PlayerSettings.setBoostEnabled(it) }
        Text(
            tr("Swipe volume up past 100%. Resets for every video; too much may distort sound or harm hearing.", "ভলিউম ১০০%-এর পরেও বাড়ানো যায়। প্রতিটি ভিডিওতে রিসেট হয়; বেশি হলে শব্দ ফাটতে বা কানের ক্ষতি হতে পারে।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (bo) {
            Spacer(Modifier.height(8.dp))
            Text(tr("Maximum boost", "সর্বোচ্চ বুস্ট"), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(50, 100).forEach { m ->
                    GlassChip(selected = bm == m, onClick = { PlayerSettings.setBoostMax(m) }, label = { Text("${100 + m}%") })
                }
            }
            Spacer(Modifier.height(8.dp))
            PlayerSwitchRow(tr("Allow with headphones", "হেডফোনে অনুমতি দিন"), bh) { PlayerSettings.setBoostHeadphones(it) }
            Text(
                tr("Off by default: boost is blocked while headphones are connected.", "ডিফল্টে বন্ধ: হেডফোন যুক্ত থাকলে বুস্ট কাজ করবে না।"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("Default playback speed", "ডিফল্ট প্লেব্যাক স্পিড"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { v ->
                GlassChip(selected = spd == v, onClick = { PlayerSettings.setDefaultSpeed(v) }, label = { Text(speedLabel(v)) })
            }
        }
        Spacer(Modifier.height(8.dp))
        PlayerSwitchRow(tr("Remember last speed", "শেষ স্পিড মনে রাখুন"), remSpd) { PlayerSettings.setRememberSpeed(it) }
        Spacer(Modifier.height(12.dp))
        Text(tr("Preferred audio language", "পছন্দের অডিও ভাষা"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("" to tr("Auto", "অটো"), "bn" to "বাংলা", "en" to "English", "hi" to "हिन्दी").forEach { (code, label) ->
                GlassChip(selected = al == code, onClick = { PlayerSettings.setAudioLang(code) }, label = { Text(label) })
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("Audio delay step", "অডিও ডিলে স্টেপ"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(25, 50, 100, 250).forEach { v ->
                GlassChip(selected = ds == v, onClick = { PlayerSettings.setDelayStep(v) }, label = { Text("${v} ms") })
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(tr("When a video ends", "ভিডিও শেষ হলে"), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                tr("Play in order", "ক্রমানুযায়ী"),
                tr("Shuffle", "শাফল"),
                tr("Repeat current", "বর্তমানটি রিপিট"),
                tr("Stop", "থামুন")
            ).forEachIndexed { i, label ->
                GlassChip(selected = pm == i, onClick = { PlayerSettings.setPlayMode(i) }, label = { Text(label) })
            }
        }
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("Night mode", "নাইট মোড"), nm) { PlayerSettings.setNightMode(it) }
        Text(
            tr("Warm, dim filter for dark rooms. Can also be toggled in the player (⋮).", "অন্ধকার ঘরের জন্য গরম, কম আলোর ফিল্টার। প্লেয়ারের ⋮ মেনু থেকেও বদলানো যায়।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (nm) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(tr("Low", "কম"), tr("Medium", "মাঝারি"), tr("High", "বেশি")).forEachIndexed { i, label ->
                    GlassChip(selected = nl == i + 1, onClick = { PlayerSettings.setNightIntensity(i + 1) }, label = { Text(label) })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("HDR mode", "HDR মোড"), hdr) { PlayerSettings.setHdrMode(it) }
        Text(
            tr("Uses HDR output for HDR videos on supported screens. Off: the system converts HDR to normal colors.", "সাপোর্টেড স্ক্রিনে HDR ভিডিও HDR আউটপুটে চলে। বন্ধ থাকলে সিস্টেম নিজে সাধারণ রঙে রূপান্তর করে।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        PlayerSwitchRow(tr("Continue watching button", "Continue Watching বাটন"), cb) { PlayerSettings.setContinueBtn(it) }
        Text(
            tr("Videos always start from the beginning; if you watched before, a button briefly offers to continue.", "ভিডিও সবসময় শুরু থেকে চলে; আগে দেখা থাকলে কিছুক্ষণের জন্য চালিয়ে যাওয়ার বাটন ভেসে ওঠে।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (cb) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4, 6, 10, 15).forEach { v ->
                    GlassChip(selected = cs == v, onClick = { PlayerSettings.setContinueSecs(v) }, label = { Text("${v}s") })
                }
            }
        }
    }
}

fun speedLabel(v: Float): String = (if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString().trimEnd('0')) + "x"

@Composable
private fun PerfectSettings() {
    val hide by PlayerSettings.hideSecs.collectAsState()
    val ls by PlayerSettings.longSpeed.collectAsState()
    val pip by PlayerSettings.autoPip.collectAsState()
    val hp by PlayerSettings.headsetPause.collectAsState()
    val focus by PlayerSettings.audioFocus.collectAsState()
    Text(tr("Hide controls after", "কন্ট্রোল লুকাবে"))
    androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        listOf(2, 3, 5, 10).forEach { v -> GlassChip(selected = hide == v, onClick = { PlayerSettings.setHideSecs(v) }, label = { Text("${v}s") }) }
    }
    Text(tr("Long press speed", "চেপে ধরলে স্পিড"))
    androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        listOf(0f, 1.5f, 2f, 3f).forEach { v -> GlassChip(selected = ls == v, onClick = { PlayerSettings.setLongSpeed(v) }, label = { Text(if (v == 0f) tr("Off", "বন্ধ") else "${v}x") }) }
    }
    PlayerSwitchRow(tr("Auto picture-in-picture", "অ্যাপ ছাড়লে পপ-আপ প্লেয়ার"), pip) { PlayerSettings.setAutoPip(it) }
    PlayerSwitchRow(tr("Pause when headset unplugged", "হেডফোন খুললে পজ"), hp) { PlayerSettings.setHeadsetPause(it) }
    PlayerSwitchRow(tr("Pause for other apps' audio", "অন্য অ্যাপের শব্দে পজ"), focus) { PlayerSettings.setAudioFocus(it) }
}
