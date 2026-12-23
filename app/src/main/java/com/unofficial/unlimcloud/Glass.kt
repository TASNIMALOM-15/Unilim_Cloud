package com.unofficial.unlimcloud

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// =================================================================== ব্যাকড্রপ (পুরো অ্যাপের পেছনের দৃশ্য)

/** অ্যাপের ব্যাকগ্রাউন্ডের সব তথ্য; গ্লাস-সারফেসগুলো এটি থেকেই "ঝাপসা পেছনের দৃশ্য" আঁকে। */
class Backdrop(
    val source: BgSource,
    val baseColors: List<Color>,
    val accent: Color,
    val displayImage: ImageBitmap?,
    val glassImage: ImageBitmap?,
    val fit: BgFit,
    val overlay: Color,     // ব্যবহারকারীর উজ্জ্বলতা-ওভারলে
    val scrim: Color,       // লেখা পড়ার উপযোগী রাখতে স্বয়ংক্রিয় আবরণ
    val rootSize: Size
)

val LocalBackdrop = compositionLocalOf<Backdrop?> { null }
val LocalIsDark = compositionLocalOf { false }
val LocalGlassAlpha = compositionLocalOf { 0.25f }

private fun DrawScope.drawImageFit(img: ImageBitmap, fit: BgFit, w: Float, h: Float) {
    val bw = img.width.toFloat()
    val bh = img.height.toFloat()
    val scale = when (fit) {
        BgFit.COVER -> max(w / bw, h / bh)
        BgFit.CONTAIN -> min(w / bw, h / bh)
        BgFit.CENTER -> 1f
    }
    val dw = bw * scale
    val dh = bh * scale
    drawImage(
        image = img,
        dstOffset = IntOffset(((w - dw) / 2f).roundToInt(), ((h - dh) / 2f).roundToInt()),
        dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
        filterQuality = FilterQuality.Medium
    )
}

fun DrawScope.drawBackdrop(b: Backdrop, w: Float, h: Float, glass: Boolean) {
    val full = Size(w, h)
    drawRect(Brush.linearGradient(b.baseColors, start = Offset.Zero, end = Offset(w, h)), size = full)
    if (b.source != BgSource.IMAGE) {
        // নরম আলোর দুটি ছোপ, যাতে গ্লাসের পেছনে দেখার মতো কিছু থাকে
        drawRect(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.30f), Color.Transparent),
                center = Offset(w * 0.15f, h * 0.12f), radius = w * 0.9f
            ), size = full
        )
        drawRect(
            Brush.radialGradient(
                listOf(b.accent.copy(alpha = 0.28f), Color.Transparent),
                center = Offset(w * 0.9f, h * 0.85f), radius = w * 1.0f
            ), size = full
        )
    } else {
        val img = if (glass) b.glassImage else b.displayImage
        if (img != null) drawImageFit(img, b.fit, w, h)
    }
    if (b.overlay.alpha > 0f) drawRect(b.overlay, size = full)
    if (b.scrim.alpha > 0f) drawRect(b.scrim, size = full)
}

// =================================================================== গ্লাস সারফেস

/**
 * Liquid Glass: ঝাপসা পেছনের দৃশ্য + স্বচ্ছ টিন্ট + উপরের প্রতিফলন + হালকা হাইলাইট বর্ডার (+ ঐচ্ছিক গ্লো)।
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    tint: Color? = null,
    glow: Color? = null,
    strong: Boolean = false,
    withShadow: Boolean = true,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit
) {
    // গ্লাস বাতিল: এখন সাধারণ সলিড কার্ড (নাম একই রাখা হয়েছে যাতে বাকি কোড বদলাতে না হয়)
    Box(
        modifier
            .clip(shape)
            .background(tint ?: solidCardColor())
            .border(
                1.dp,
                if (LocalIsDark.current) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.07f),
                shape
            ),
        contentAlignment = contentAlignment
    ) { content() }
}

@Composable
internal fun solidCardColor(): Color = if (LocalIsDark.current) Color(0xFF1C1C1F) else Color.White

/** কার্ডের ওপরে বসানো নিরপেক্ষ বাটন/চিপের রঙ */
@Composable
internal fun solidChipColor(): Color = if (LocalIsDark.current) Color(0xFF2C2C30) else Color(0xFFE9EBEE)

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(26.dp)
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

// =================================================================== বাটন, চিপ, FAB

@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "glassButtonScale"
    )
    val green = MaterialTheme.colorScheme.primary
    GlassSurface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.5f
            }
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick),
        shape = CircleShape,
        tint = if (primary) green else solidChipColor(),
        glow = null,
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier.padding(horizontal = 24.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompositionLocalProvider(
                LocalContentColor provides (if (primary) MaterialTheme.colorScheme.onPrimary else LocalContentColor.current)
            ) { content() }
        }
    }
}

@Composable
fun GlassChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val green = MaterialTheme.colorScheme.primary
    GlassSurface(
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick
        ),
        shape = CircleShape,
        tint = if (selected) green else solidChipColor(),
        glow = null,
        withShadow = false,
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            CompositionLocalProvider(
                LocalContentColor provides (if (selected) MaterialTheme.colorScheme.onPrimary else LocalContentColor.current)
            ) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) { label() }
            }
        }
    }
}

@Composable
fun GlassFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 450f),
        label = "glassFabScale"
    )
    val green = MaterialTheme.colorScheme.primary
    GlassSurface(
        modifier = modifier
            .size(64.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        shape = CircleShape,
        tint = green,
        glow = null,
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onPrimary) { content() }
    }
}

// =================================================================== টুলবার

@Composable
fun GlassTopBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {}
) {
    // সমতল টপ বার (কার্ড/কাচ ছাড়া), ব্যাকগ্রাউন্ডের ওপরেই
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        navigationIcon()
        Box(
            Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            ProvideTextStyle(MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold)) { title() }
        }
        actions()
    }
}

// =================================================================== নিচের নেভিগেশন (ভাসমান গ্লাস বার)

class NavEntry(val label: String, val icon: @Composable () -> Unit)

/** পাতলা ভাসমান কাচের ক্যাপসুল; পেছনের রং ঝাপসা হয়ে ফুটে ওঠে। */
@Composable
fun GlassBottomBar(selected: Int, onSelect: (Int) -> Unit, items: List<NavEntry>, nodes: Any?, contentOrigin: () -> Offset) {
    val dark = LocalIsDark.current
    val backdrop = LocalBackdrop.current
    val base = MaterialTheme.colorScheme.background
    var pos by remember { mutableStateOf(Offset.Zero) }
    // Android 12-এর নিচে ব্লার নেই, তাই টিন্ট বেশি ঘন
    val alpha = if (nodes != null) 0.55f else 0.94f
    val tint = (if (dark) Color(0xFF3A3A3D) else Color(0xFFF4F4F6)).copy(alpha = alpha)
    val ink = if (dark) Color.White else Color(0xFF151517)
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .height(56.dp)
            .onGloballyPositioned { pos = it.positionInRoot() }
            .clip(CircleShape)
            .blurBehind(nodes, { pos - contentOrigin() }) {
                val o = contentOrigin()
                if (backdrop != null) translate(-o.x, -o.y) {
                    drawBackdrop(backdrop, backdrop.rootSize.width, backdrop.rootSize.height, false)
                } else drawRect(base, size = Size(4000f, 4000f))
            }
            .background(tint)
            // আঙুলের স্পর্শ যেন নিচের তালিকায় না যায়
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(4.dp)
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val itemW = maxWidth / items.size
            val offsetX by animateDpAsState(
                targetValue = itemW * selected,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f),
                label = "navPill"
            )
            Box(
                Modifier
                    .offset(x = offsetX)
                    .width(itemW)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(ink.copy(alpha = if (dark) 0.14f else 0.09f))
            )
            Row(Modifier.fillMaxSize()) {
                items.forEachIndexed { i, entry ->
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(i) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CompositionLocalProvider(LocalContentColor provides ink) {
                            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { entry.icon() }
                            Text(entry.label, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

// =================================================================== ডায়ালগ ও মেনু

val PopupShape = RoundedCornerShape(26.dp)

/** গ্যালারির ৩-ডট মেনুর glassPane-এর টিন্ট; ব্লার থাকলে 0.6, না থাকলে 0.95 */
private fun popupTintArgb(dark: Boolean, blur: Boolean): Int =
    ((if (blur) 0x99 else 0xF2) shl 24) or (if (dark) 0x3A3A3D else 0xF4F4F6)

/**
 * ডায়ালগ উইন্ডোকেই গ্লাস প্যানেল বানায়: ২৬dp গোলাকার টিন্ট + শুধু প্যানেলের পেছনে ব্লার (API 31+)।
 * উইন্ডো কনটেন্টের মাপে থাকে, তাই ব্লার ঠিক বক্সের আকারে হয় — গ্যালারির মেনুর মতো।
 */
@Composable
fun GlassWindow(dim: Float, place: ((android.view.Window) -> Unit)? = null) {
    val view = androidx.compose.ui.platform.LocalView.current
    val dark = LocalIsDark.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.SideEffect {
        val w = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return@SideEffect
        val blur = android.os.Build.VERSION.SDK_INT >= 31 && w.windowManager.isCrossWindowBlurEnabled
        w.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = with(density) { 26.dp.toPx() }
            setColor(popupTintArgb(dark, blur))
        })
        if (android.os.Build.VERSION.SDK_INT >= 31) w.setBackgroundBlurRadius(with(density) { 22.dp.toPx() }.toInt())
        w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        w.setDimAmount(dim)
        place?.invoke(w)
    }
}

/** ইন-উইন্ডো গ্লাস ডায়ালগ (গ্যালারির ৩-ডট মেনুর মতো আসল ব্যাকড্রপ ব্লার): হোস্ট স্ক্রিন পোর্টাল দেয় */
class GlassPortal { val items = androidx.compose.runtime.mutableStateMapOf<Any, @Composable () -> Unit>() }
class GlassCtx(val nodes: Any?, val origin: () -> Offset)
val LocalGlassPortal = compositionLocalOf<GlassPortal?> { null }
val LocalGlassCtx = compositionLocalOf<GlassCtx?> { null }

@Composable
fun PortalPanel(portal: GlassPortal, ctx: GlassCtx, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val key = remember { Any() }
    val cur by androidx.compose.runtime.rememberUpdatedState(content)
    val dis by androidx.compose.runtime.rememberUpdatedState(onDismiss)
    androidx.activity.compose.BackHandler { dis() }
    androidx.compose.runtime.DisposableEffect(portal) {
        portal.items[key] = {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.15f))
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { dis() }
                    .statusBarsPadding().navigationBarsPadding().imePadding().padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.glassPane(ctx.nodes, RoundedCornerShape(26.dp)) { ctx.origin() }) {
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface) { cur() }
                }
            }
        }
        onDispose { portal.items.remove(key) }
    }
}

@Composable
fun GlassAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null
) {
    val width = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 56).coerceAtMost(420).dp
    val body: @Composable () -> Unit = {
        Column(modifier.width(width).padding(20.dp)) {
            if (title != null) {
                ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp)) { title() }
                Spacer(Modifier.height(12.dp))
            }
            if (text != null) {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp)) { text() }
                Spacer(Modifier.height(12.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
    val portal = LocalGlassPortal.current
    val gctx = LocalGlassCtx.current
    if (portal != null && gctx != null) { PortalPanel(portal, gctx, onDismissRequest, body); return }
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassWindow(dim = 0.15f)
        body()
    }
}

/**
 * গ্যালারির ৩-ডট মেনুর হুবহু ধাঁচ: ২৪০dp চওড়া, ২৬dp গোলাকার, পেছনে ব্লার + স্বচ্ছ টিন্ট, ১৬sp লেখা।
 * অ্যাঙ্কর (প্যারেন্ট Box) এর নিচে ডানে মিলিয়ে বসে।
 */
@Composable
fun GlassMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    var anchor by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    Box(Modifier.size(0.dp).onGloballyPositioned { c ->
        c.parentLayoutCoordinates?.let { anchor = it.boundsInWindow() }
    })
    if (!expanded) return
    val density = androidx.compose.ui.platform.LocalDensity.current
    val gap = with(density) { 8.dp.toPx() }
    val menuW = with(density) { 240.dp.toPx() }
    val edge = with(density) { 10.dp.toPx() }
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        GlassWindow(dim = 0f) { w ->
            val screenW = w.context.resources.displayMetrics.widthPixels
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            w.attributes = w.attributes.apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                x = (anchor.right - menuW).coerceIn(edge, screenW - menuW - edge).toInt()
                y = (anchor.bottom + gap).toInt()
                windowAnimations = android.R.style.Animation_Dialog
            }
        }
        val base = MaterialTheme.colorScheme
        MaterialTheme(
            colorScheme = base,
            typography = MaterialTheme.typography.copy(labelLarge = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp))
        ) {
            Column(Modifier.width(240.dp).padding(vertical = 8.dp), content = content)
        }
    }
}

/** মেনুর আইটেম: গ্যালারির মতো ২০dp/১২dp প্যাডিং */
@Composable
fun GlassMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true
) = androidx.compose.material3.DropdownMenuItem(
    text = text, onClick = onClick, modifier = modifier, leadingIcon = leadingIcon,
    trailingIcon = trailingIcon, enabled = enabled,
    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
)

// =================================================================== টেক্সট ফিল্ড

@Composable
fun glassFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.30f)
)


// =================================================================== পিল সার্চ বার ও পিল ট্যাব (হুবহু নতুন ডিজাইন)

@Composable
fun PillSearchBar(
    value: String, onChange: (String) -> Unit, hint: String, onClose: () -> Unit,
    focus: androidx.compose.ui.focus.FocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
) {
    val bg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    androidx.compose.runtime.LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: Throwable) {} }
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.foundation.layout.Row(
            Modifier.weight(1f).height(56.dp).background(bg, CircleShape).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LucideIcon(Lucide.Search, iconSize = 22.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(
                    hint, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    fontSize = 17.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                androidx.compose.foundation.text.BasicTextField(
                    value = value, onValueChange = onChange, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(56.dp).background(bg, CircleShape).clip(CircleShape).clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) { LucideIcon(Lucide.X, iconSize = 26.dp) }
    }
}

/** "Turn on" বাটনের মতো পিল: নির্বাচিত = হালকা নীল ব্যাকগ্রাউন্ড + নীল লেখা। */
@Composable
fun PillChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit) {
    val p = MaterialTheme.colorScheme.primary
    val bg by androidx.compose.animation.animateColorAsState(
        if (selected) p.copy(alpha = 0.20f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f), tween(200), label = "pillBg"
    )
    val fg by androidx.compose.animation.animateColorAsState(
        if (selected) p else MaterialTheme.colorScheme.onSurfaceVariant, tween(200), label = "pillFg"
    )
    Box(
        Modifier.height(44.dp).clip(CircleShape).background(bg).clickable(onClick = onClick).padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides fg) {
            ProvideTextStyle(MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium)) { label() }
        }
    }
}
