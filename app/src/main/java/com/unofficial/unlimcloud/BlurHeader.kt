package com.unofficial.unlimcloud

import android.graphics.BlendMode
import android.graphics.LinearGradient
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** হেডার যতটা জায়গা ঢাকে; স্ক্রল-কনটেন্টের শুরুতে এতটুকু ফাঁকা রাখা হয় */
val LocalTopInset = compositionLocalOf { 0.dp }

/** কনটেন্ট হেডারের নিচ দিয়ে যায় এবং উপরে উঠতে উঠতে ঝাপসা হয়ে মিশে যায় */
@Composable
fun BlurHeader(
    header: @Composable () -> Unit,
    fab: @Composable () -> Unit = {},
    pinned: (@Composable () -> Unit)? = null,   // থাকলে (sub-tab) তবেই টাইটেল স্ক্রলে লুকায়
    content: @Composable () -> Unit
) {
    val nodes = remember { newBlurNodes() }
    val soft: Any? = remember { if (Build.VERSION.SDK_INT >= 31) RenderNode("headerSoft") else null }
    val collapse = rememberCollapseState()
    val density = LocalDensity.current
    val sb = WindowInsets.statusBars.getTop(density)
    // পুরো (না-লুকানো) হেডারের উচ্চতা: কনটেন্ট শুরুতে এতটুকু ফাঁকা রাখে, তাই হেডার লুকালেও লাফায় না
    val top = with(density) { (sb + collapse.headerHeight + collapse.pinnedHeight).toDp() }
    val bg = MaterialTheme.colorScheme.background
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Box(if (pinned != null) Modifier.fillMaxSize().nestedScroll(collapse.connection) else Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().blurSource(nodes)) {
                CompositionLocalProvider(LocalTopInset provides top) { content() }
            }
            // নিচের বাড়তি ২৮dp শুধু মিলিয়ে যাওয়ার জন্য
            Box(Modifier.fillMaxWidth().fadeBlur(nodes, soft, bg).padding(bottom = 28.dp)) {
                Box(
                    Modifier.fillMaxWidth()
                        .pointerInput(Unit) { detectTapGestures { } }
                        .statusBarsPadding()
                ) { CollapsingHeader(collapse, Modifier.fillMaxWidth(), header, pinned ?: {}) }
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) { fab() }
        }
    }
}

private fun Modifier.fadeBlur(nodes: Any?, soft: Any?, bg: Color): Modifier {
    val blurred = Build.VERSION.SDK_INT >= 31 && nodes is BlurNodes
    return drawWithContent {
        if (Build.VERSION.SDK_INT >= 31 && nodes is BlurNodes) drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (native.isHardwareAccelerated && nodes.content.hasDisplayList()) {
                // হালকা ব্লার পুরো উচ্চতায় ধীরে মিলায়; তার ওপরে গাঢ় ব্লার শুধু উপরের দিকে
                layer(soft as RenderNode, nodes, bg, 5.dp.toPx(), floatArrayOf(0f, 0.55f, 0.8f, 1f), floatArrayOf(1f, 0.9f, 0.5f, 0f))
                layer(nodes.blur, nodes, bg, 18.dp.toPx(), floatArrayOf(0f, 0.4f, 0.6f, 0.82f), floatArrayOf(1f, 1f, 0.55f, 0f))
            }
        }
        drawRect(
            Brush.verticalGradient(
                0f to bg.copy(alpha = if (blurred) 0.65f else 0.97f),
                0.4f to bg.copy(alpha = if (blurred) 0.36f else 0.85f),
                0.7f to bg.copy(alpha = if (blurred) 0.10f else 0.4f),
                1f to Color.Transparent
            )
        )
        drawContent()
    }
}

@RequiresApi(31)
private fun DrawScope.layer(node: RenderNode, nodes: BlurNodes, bg: Color, radius: Float, stops: FloatArray, alphas: FloatArray) {
    node.setPosition(0, 0, size.width.toInt(), size.height.toInt())
    val colors = IntArray(alphas.size) { Color.Black.copy(alpha = alphas[it]).toArgb() }
    val mask = LinearGradient(0f, 0f, 0f, size.height, colors, stops, Shader.TileMode.CLAMP)
    node.setRenderEffect(
        RenderEffect.createBlendModeEffect(
            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP),
            RenderEffect.createShaderEffect(mask),
            BlendMode.DST_IN
        )
    )
    val rec = node.beginRecording()
    try {
        draw(this, layoutDirection, Canvas(rec), size) {
            drawRect(bg)
            drawIntoCanvas { it.nativeCanvas.drawRenderNode(nodes.content) }
        }
    } finally {
        node.endRecording()
    }
    drawIntoCanvas { it.nativeCanvas.drawRenderNode(node) }
}

/** হেডারের গোল কাচের বাটন: লাইট মোডে সাদাটে, ডার্ক মোডে হালকা কালো ভাসমান */
@Composable
fun Modifier.glassCircle(): Modifier {
    val dark = LocalIsDark.current
    return clip(CircleShape)
        .background(if (dark) Color(0x801E1E22) else Color.White.copy(alpha = 0.6f))
        .border(1.dp, Color.White.copy(alpha = if (dark) 0.12f else 0.7f), CircleShape)
}

@Composable
fun GlassIconButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    Box(
        Modifier.padding(horizontal = 4.dp).size(44.dp).glassCircle()
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}
