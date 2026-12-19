package com.unofficial.unlimcloud

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// "More" ট্যাবের সেটিংস-ডিজাইন: গোল ব্যাক বাটন + মাঝে শিরোনাম, প্রোফাইল কার্ড,
// আইকনসহ সারির গ্রুপ-কার্ড (পাতলা বিভাজক), লাইম-সবুজ সুইচ, নিচে সাদা Log Out বাটন।

/** এই স্ক্রিনের আইকনগুলো (Lucide, ২৪×২৪)। */
internal object SIcon {
    val Chevron = arrayOf("m9 18 6-6-6-6")
    val Transfer = arrayOf("M8 3 4 7l4 4", "M4 7h16", "m16 21 4-4-4-4", "M20 17H4")
    val Sliders = arrayOf(
        "M21 4h-7", "M10 4H3", "M21 12h-9", "M8 12H3", "M21 20h-5", "M12 20H3",
        "M14 2v4", "M8 10v4", "M16 18v4"
    )
    val Moon = arrayOf("M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z")
    val Languages = arrayOf(
        "m5 8 6 6", "m4 14 6-6 2-3", "M2 5h12", "M7 2h1", "m22 22-5-10-5 10", "M14 18h6"
    )
    val Palette = arrayOf(
        "M12 22a1 1 0 0 1 0-20 10 9 0 0 1 10 9 5 5 0 0 1-5 5h-2.25a1.75 1.75 0 0 0-1.4 2.8l.3.4a1.75 1.75 0 0 1-1.4 2.8z",
        "M13.5 6.5a.5.5 0 1 1-1 0 .5.5 0 0 1 1 0",
        "M17.5 10.5a.5.5 0 1 1-1 0 .5.5 0 0 1 1 0",
        "M6.5 12.5a.5.5 0 1 1-1 0 .5.5 0 0 1 1 0",
        "M8.5 7.5a.5.5 0 1 1-1 0 .5.5 0 0 1 1 0"
    )
    val Sunset = arrayOf(
        "M12 10V2", "m4.93 10.93 1.41 1.41", "M2 18h2", "M20 18h2", "m19.07 10.93-1.41 1.41",
        "M22 22H2", "m16 6-4 4-4-4", "M16 18a4 4 0 0 0-8 0"
    )
    val Sun = arrayOf(
        "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8", "M12 2v2", "M12 20v2", "m4.93 4.93 1.41 1.41",
        "m17.66 17.66 1.41 1.41", "M2 12h2", "M20 12h2", "m6.34 17.66-1.41 1.41", "m19.07 4.93-1.41 1.41"
    )
    val Clock = arrayOf("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20", "M12 6v6l4 2")
    val Gauge = arrayOf("m12 14 4-4", "M3.34 19a10 10 0 1 1 17.32 0")
    val Play = arrayOf("M6 3 20 12 6 21 6 3z")
    val Captions = arrayOf(
        "M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z",
        "M7 15h4", "M15 15h2", "M7 11h2", "M13 11h4"
    )
    val Grid = arrayOf("M3 3h7v7H3z", "M14 3h7v7h-7z", "M14 14h7v7h-7z", "M3 14h7v7H3z")
    val Eye = arrayOf(
        "M2 12s3-7 10-7 10 7 10 7-3 7-10 7-10-7-10-7Z", "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6"
    )
    val Lock = arrayOf(
        "M7 11V7a5 5 0 0 1 10 0v4",
        "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z"
    )
    val Info = arrayOf("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20", "M12 16v-4", "M12 8h.01")
    val LogOut = arrayOf("M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4", "m16 17 5-5-5-5", "M21 12H9")
}

private val SettingsLime = Color(0xFFCCFF00)

@Composable
private fun cardBorderColor(): Color =
    if (LocalIsDark.current) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.07f)

@Composable
private fun mutedColor(): Color = MaterialTheme.colorScheme.onSurfaceVariant

/** উপরের বার: বামে গোল ব্যাক বাটন, মাঝে শিরোনাম */
@Composable
internal fun SettingsTopBar(title: String, onBack: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .height(48.dp)
    ) {
        Box(
            Modifier
                .size(44.dp)
                .align(Alignment.CenterStart)
                .glassCircle()
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            LucideIcon(Lucide.ArrowLeft, iconSize = 20.dp)
        }
        Text(
            title,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp),
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** প্রোফাইল কার্ড: গোল অবতার (নামের প্রথম অক্ষর), নাম, ছোট লেখা, ডানে তীর */
@Composable
internal fun SettingsProfileCard(name: String, subtitle: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(solidCardColor())
            .border(1.dp, cardBorderColor(), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text(
                name.trim().firstOrNull()?.uppercase() ?: "U",
                color = MaterialTheme.colorScheme.onPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                fontSize = 13.sp,
                color = mutedColor(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        LucideIcon(SIcon.Chevron, tint = mutedColor(), iconSize = 20.dp)
    }
}

/** গ্রুপ-কার্ডের ভেতরের সারি জমা করার স্কোপ */
internal class SettingsGroupScope {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    fun row(icon: Array<String>, title: String, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
        rows.add { SettingsRow(icon, title, subtitle, onClick, trailing) }
    }

    fun navRow(icon: Array<String>, title: String, subtitle: String? = null, onClick: () -> Unit) {
        rows.add {
            SettingsRow(icon, title, subtitle, onClick) {
                LucideIcon(SIcon.Chevron, tint = mutedColor(), iconSize = 20.dp)
            }
        }
    }

    fun switchRow(icon: Array<String>, title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
        rows.add {
            SettingsRow(icon, title, subtitle, { onChange(!checked) }) {
                SettingsSwitch(checked, onChange)
            }
        }
    }
}

/** একাধিক সারির গোল কোণার কার্ড; সারিগুলোর মাঝে পাতলা বিভাজক */
@Composable
internal fun SettingsGroup(content: SettingsGroupScope.() -> Unit) {
    val scope = SettingsGroupScope().apply(content)
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(solidCardColor())
            .border(1.dp, cardBorderColor(), shape)
    ) {
        scope.rows.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider(thickness = 1.dp, color = cardBorderColor())
            r()
        }
    }
}

@Composable
private fun SettingsRow(
    icon: Array<String>,
    title: String,
    subtitle: String?,
    onClick: (() -> Unit)?,
    trailing: (@Composable () -> Unit)?
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .height(64.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LucideIcon(icon, tint = mutedColor(), iconSize = 20.dp, strokeWidth = 1.6f)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) {
                Text(
                    subtitle,
                    modifier = Modifier.padding(top = 2.dp),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = mutedColor(),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
private fun SettingsSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val dark = LocalIsDark.current
    Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = SettingsLime,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = Color.White,
            uncheckedTrackColor = if (dark) Color(0xFF3A3A40) else Color(0xFFC9CCD2),
            uncheckedBorderColor = Color.Transparent
        )
    )
}

/** নিচের সাদা "Log Out" বাটন: লাল আইকন ও লেখা */
@Composable
internal fun SettingsLogoutButton(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(30.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(shape)
            .background(Color.White)
            .border(1.dp, Color.Black.copy(alpha = 0.08f), shape)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        LucideIcon(SIcon.LogOut, tint = ErrorRed, iconSize = 20.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = ErrorRed, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}
