package com.unofficial.unlimcloud

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Telegram-এর ক্লাসিক নীল রং; শুধু Channels ট্যাবে ব্যবহৃত হয় (বাকি অ্যাপ অপরিবর্তিত) */
@Immutable
class TgPalette(val dark: Boolean) {
    val accent = if (dark) Color(0xFF6AB2F2) else Color(0xFF3390EC)
    val header = if (dark) Color(0xFF17212B) else Color(0xFF527DA3)
    val onHeaderSub = if (dark) Color(0xFF6D7F8F) else Color(0xFFCDE3F7)
    val bg = if (dark) Color(0xFF0E1621) else Color.White
    val surface = if (dark) Color(0xFF17212B) else Color.White
    val text = if (dark) Color.White else Color.Black
    val sub = if (dark) Color(0xFF708499) else Color(0xFF8E9399)
    val divider = if (dark) Color(0xFF0E1621) else Color(0xFFE6E8EA)
    val gap = if (dark) Color(0xFF0E1621) else Color(0xFFEFEFF3)
    val pinnedRow = if (dark) Color(0xFF1A2531) else Color(0xFFF4F4F5)
    val bubbleIn = if (dark) Color(0xFF182533) else Color.White
    val bubbleOut = if (dark) Color(0xFF2B5278) else Color(0xFFEFFDDE)
    val timeIn = if (dark) Color(0xFF6D7F8F) else Color(0xFFA0ACB6)
    val timeOut = if (dark) Color(0xFF7DA8D3) else Color(0xFF6DC264)
    val badgeMuted = if (dark) Color(0xFF3E546A) else Color(0xFFC6C9CC)
    val wall: Brush = if (dark) Brush.verticalGradient(listOf(Color(0xFF0E1621), Color(0xFF0A1118)))
        else Brush.linearGradient(listOf(Color(0xFFDDEBC6), Color(0xFFB5D8C6)))

    fun scheme(base: ColorScheme): ColorScheme = base.copy(
        primary = accent, onPrimary = Color.White,
        primaryContainer = if (dark) Color(0xFF2B5278) else Color(0xFFD6E8FA),
        onPrimaryContainer = if (dark) Color.White else Color(0xFF1B4F82),
        background = bg, onBackground = text,
        surface = surface, onSurface = text,
        surfaceVariant = if (dark) Color(0xFF1F2E3D) else Color(0xFFEFF1F3),
        onSurfaceVariant = sub, outline = sub, outlineVariant = divider
    )
}

@Composable
fun tgPalette(): TgPalette {
    val d = LocalIsDark.current
    return remember(d) { TgPalette(d) }
}

private val AvatarColors = longArrayOf(0xFFE17076, 0xFFFAA774, 0xFFA695E7, 0xFF7BC862, 0xFF6EC9CB, 0xFF65AADD, 0xFFEE7AAE)

fun tgAvatarColor(title: String): Color = Color(AvatarColors[(title.hashCode() and 0x7fffffff) % AvatarColors.size])

/** Telegram-এর মতো ছোট "টেইল" সহ মেসেজ বাবল. tail: -1 বামে, 1 ডানে, 0 নেই */
class TgBubbleShape(private val tail: Int) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val r = with(density) { 14.dp.toPx() }.coerceAtMost(minOf(w, h) / 2f)
        if (tail == 0) return Outline.Rounded(RoundRect(0f, 0f, w, h, CornerRadius(r)))
        val t = with(density) { 6.dp.toPx() }
        val k = with(density) { 9.dp.toPx() }.coerceAtMost(h / 2f)
        val p = Path()
        p.moveTo(r, 0f)
        p.lineTo(w - r, 0f)
        p.arcTo(Rect(w - 2 * r, 0f, w, 2 * r), -90f, 90f, false)
        if (tail > 0) {
            p.lineTo(w, h - k)
            p.lineTo(w + t, h)
            p.lineTo(r, h)
            p.arcTo(Rect(0f, h - 2 * r, 2 * r, h), 90f, 90f, false)
        } else {
            p.lineTo(w, h - r)
            p.arcTo(Rect(w - 2 * r, h - 2 * r, w, h), 0f, 90f, false)
            p.lineTo(-t, h)
            p.lineTo(0f, h - k)
        }
        p.lineTo(0f, r)
        p.arcTo(Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false)
        p.close()
        return Outline.Generic(p)
    }
}

/** নীল টপ বার (স্ট্যাটাস বারসহ), সাদা লেখা/আইকন */
@Composable
fun TgHeaderBar(content: @Composable RowScope.() -> Unit) {
    val tg = tgPalette()
    Row(
        Modifier.fillMaxWidth().background(tg.header).statusBarsPadding().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) { CompositionLocalProvider(LocalContentColor provides Color.White) { content() } }
}

@Composable
fun TgIconButton(icon: Array<String>, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        LucideIcon(icon, tint = Color.White)
    }
}

/** হেডারের নিচের ফোল্ডার-ট্যাব: নির্বাচিতটির নিচে সাদা দাগ */
@Composable
fun TgTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val tg = tgPalette()
    Box(Modifier.clickable(onClick = onClick).height(44.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(
            label, fontSize = 14.sp, maxLines = 1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else tg.onHeaderSub
        )
        if (selected) Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
                .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(Color.White)
        )
    }
}

/** প্রোফাইলের গোল-কোণা অ্যাকশন বাটন (Mute / Search / Share / Leave) */
@Composable
fun RowScope.TgAction(icon: Array<String>, label: String, onClick: () -> Unit) {
    val tg = tgPalette()
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(tg.accent.copy(alpha = 0.10f)).clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LucideIcon(icon, tint = tg.accent)
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 12.sp, maxLines = 1, color = tg.accent)
    }
}

/** নীল ছোট লেবেল + নিচে মান (About / Link ইত্যাদি) */
@Composable
fun TgInfo(label: String, value: String, onClick: (() -> Unit)? = null) {
    val tg = tgPalette()
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, fontSize = 13.sp, color = tg.accent, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(2.dp))
        Text(value, fontSize = 16.sp, color = tg.text)
    }
}

class TgMenuItem(val icon: Array<String>, val label: String, val danger: Boolean = false, val onClick: () -> Unit)

/** Telegram-স্টাইল মেসেজ মেনু: উপরে রিঅ্যাকশন পিল, নিচে আইকনসহ অ্যাকশন কার্ড */
@Composable
fun TgMsgMenu(emojis: List<String>, onEmoji: (String) -> Unit, items: List<TgMenuItem>, onDismiss: () -> Unit) {
    val tg = tgPalette()
    val portal = LocalGlassPortal.current
    val gctx = LocalGlassCtx.current
    val body: @Composable () -> Unit = {
        Column(Modifier.width(260.dp).padding(vertical = 8.dp)) {
            if (emojis.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    emojis.forEach { e -> Text(tgEmoji(e), fontSize = 26.sp, modifier = Modifier.clip(CircleShape).clickable { onEmoji(e) }.padding(7.dp)) }
                }
                androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp), thickness = 0.5.dp, color = tg.sub.copy(alpha = 0.3f))
            }
            items.forEach { it ->
                val c = if (it.danger) Color(0xFFE53935) else tg.text
                Row(Modifier.fillMaxWidth().clickable(onClick = it.onClick).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LucideIcon(it.icon, tint = if (it.danger) c else tg.sub)
                    Spacer(Modifier.width(16.dp))
                    Text(it.label, fontSize = 16.sp, color = c)
                }
            }
        }
    }
    if (portal != null && gctx != null) { PortalPanel(portal, gctx, onDismiss, body); return }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GlassWindow(dim = 0.15f)
        body()
    }
}

private const val TEXT_DEFAULT_EMOJI = "❤☺☹✌☝✍❣♥✈☀☁☂❄⚠☎⌛☕♻⚡✂✏✉"

/** কিছু ইমোজি (যেমন ❤) ভেরিয়েশন-সিলেক্টর ছাড়া সাদাকালো টেক্সট-গ্লিফ দেখায়; ইমোজি-স্টাইল বাধ্য করে */
fun tgEmoji(e: String): String =
    if (e.isNotEmpty() && e.length <= 2 && !e.contains('\uFE0F') && e[0] in TEXT_DEFAULT_EMOJI) e + "\uFE0F" else e

/** নিচ থেকে ওঠা অ্যাটাচ-শিট: গ্যালারি / ফাইল / অডিও */
@Composable
fun TgAttachSheet(onDismiss: () -> Unit, onGallery: () -> Unit, onFile: () -> Unit, onAudio: () -> Unit) {
    val tg = tgPalette()
    val portal = LocalGlassPortal.current
    val gctx = LocalGlassCtx.current
    val body: @Composable () -> Unit = {
        val width = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 56).coerceAtMost(420).dp
        Row(
            Modifier.width(width).padding(vertical = 18.dp, horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            @Composable
            fun item(icon: Array<String>, label: String, color: Color, onClick: () -> Unit) {
                Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { onDismiss(); onClick() }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(58.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) { LucideIcon(icon, tint = Color.White) }
                    Spacer(Modifier.height(6.dp))
                    Text(label, fontSize = 13.sp, color = tg.text)
                }
            }
            item(Lucide.Image, tr("Gallery", "গ্যালারি"), Color(0xFF4E9BEF), onGallery)
            item(Lucide.File, tr("File", "ফাইল"), Color(0xFF38B0E8), onFile)
            item(Lucide.Music, tr("Audio", "অডিও"), Color(0xFFF2813B), onAudio)
        }
    }
    if (portal != null && gctx != null) { PortalPanel(portal, gctx, onDismiss, body); return }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GlassWindow(dim = 0.15f)
        body()
    }
}

private val EMOJIS = ("😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😙 😚 😋 😛 😝 😜 🤪 🤨 🧐 🤓 😎 🤩 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 🥺 😢 😭 😤 😠 😡 🤬 🤯 😳 🥵 🥶 😱 😨 😰 😥 😓 🤗 🤔 🤭 🤫 🤥 😶 😐 😑 😬 🙄 😯 😦 😧 😮 😲 🥱 😴 🤤 😪 😵 🤐 🥴 🤢 🤮 🤧 😷 🤒 🤕 🤑 🤠 😈 👿 👹 💀 👻 👽 🤖 💩 " +
    "👍 👎 👌 ✌ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝ ✋ 🤚 🖐 🖖 👋 🤝 🙏 ✍ 💪 👏 🙌 👐 🤲 " +
    "❤ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣ 💕 💞 💓 💗 💖 💘 💝 🔥 ✨ ⭐ 🌟 💫 ⚡ 🎉 🎊 🎁 🏆 💯 ✅ ❌ ❓ ❗ " +
    "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🐦 🦆 🦅 🦉 🐺 🐴 🦄 🐝 🦋 🐢 🐍 🐙 🐬 🐳 " +
    "🍎 🍊 🍌 🍉 🍇 🍓 🍒 🍑 🍍 🥭 🍅 🥕 🌽 🍕 🍔 🍟 🌭 🍿 🍩 🍪 🎂 🍰 🍫 🍬 ☕ 🍺 🍷 " +
    "⚽ 🏀 🏈 ⚾ 🎾 🏐 🎮 🎯 🎵 🎶 🎤 🎧 📱 💻 📷 🎬 📚 ✏ 📌 🔒 🔑 💡 🚗 ✈ 🚀 🏠 🌍 🌈 ☀ ☁ ❄ 🌹 🌸").split(" ")

/** Telegram-এর মতো ইমোজি প্যানেল (ইনপুটের নিচে) */
@Composable
fun TgEmojiPanel(onPick: (String) -> Unit) {
    val tg = tgPalette()
    LazyVerticalGrid(GridCells.Fixed(8), Modifier.fillMaxWidth().height(250.dp).background(tg.surface).padding(horizontal = 4.dp)) {
        gridItems(EMOJIS, key = { it }) { e ->
            Box(Modifier.height(44.dp).clickable { onPick(tgEmoji(e)) }, contentAlignment = Alignment.Center) { Text(tgEmoji(e), fontSize = 26.sp) }
        }
    }
}

@Composable
fun TgIconButtonTint(icon: Array<String>, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { LucideIcon(icon, tint = tint) }
}


/** Telegram-এর হুবহু "ফরওয়ার্ড/শেয়ার" তীর (ফিলড, বাঁকা লেজসহ) — গোল বাটনের ভেতরে */
@Composable
fun TgForwardButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val path = remember {
        androidx.compose.ui.graphics.vector.PathParser()
            .parsePathString("M14 9V5l7 7-7 7v-4.1c-5 0-8.5 1.6-11 5.1 1-5 4-10 11-11z").toPath()
    }
    Box(modifier.size(32.dp).clip(CircleShape).background(Color(0x66000000)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
            val sc = size.width / 24f
            drawContext.canvas.save()
            drawContext.canvas.scale(sc, sc)
            drawPath(path, Color.White)
            drawContext.canvas.restore()
        }
    }
}
