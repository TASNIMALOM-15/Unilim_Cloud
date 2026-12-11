package com.unofficial.unlimcloud

import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.composed
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp

/** নিচের ভাসমান বার যতটা জায়গা ঢাকে; তালিকার শেষে এতটুকু ফাঁকা রাখা হয় */
val LocalNavInset = compositionLocalOf { 0.dp }

/** ট্যাব-স্ক্রিনের Scaffold শুধু উপরের inset নেয়, যাতে কনটেন্ট বারের নিচ দিয়ে যায় */
val topOnlyInsets: WindowInsets
    @Composable get() = WindowInsets.statusBars

/** কনটেন্টের রেকর্ড ও তার ঝাপসা কপি (Android 12+) */
@RequiresApi(31)
class BlurNodes(val content: RenderNode = RenderNode("navContent")) {
    val blur = RenderNode("navBlur")
}

fun newBlurNodes(): Any? = if (Build.VERSION.SDK_INT >= 31) BlurNodes() else null

fun Modifier.blurSource(nodes: Any?): Modifier =
    if (Build.VERSION.SDK_INT < 31 || nodes !is BlurNodes) this else drawWithContent {
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (!native.isHardwareAccelerated) {
                drawContent()
            } else {
                nodes.content.setPosition(0, 0, size.width.toInt(), size.height.toInt())
                val rec = nodes.content.beginRecording()
                try {
                    draw(this, layoutDirection, Canvas(rec), size) { this@drawWithContent.drawContent() }
                } finally {
                    nodes.content.endRecording()
                }
                native.drawRenderNode(nodes.content)
            }
        }
    }

/** origin() = কনটেন্টের সাপেক্ষে বারের অবস্থান; background = কনটেন্টের পেছনের দৃশ্য */
fun Modifier.blurBehind(
    nodes: Any?,
    origin: () -> Offset,
    background: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit
): Modifier =
    if (Build.VERSION.SDK_INT < 31 || nodes !is BlurNodes) this else drawWithContent {
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (native.isHardwareAccelerated && nodes.content.hasDisplayList()) {
                val o = origin()
                val r = 22.dp.toPx()
                nodes.blur.setPosition(0, 0, size.width.toInt(), size.height.toInt())
                nodes.blur.setRenderEffect(
                    RenderEffect.createColorFilterEffect(
                        android.graphics.ColorMatrixColorFilter(
                            android.graphics.ColorMatrix().apply { setSaturation(1.6f) }
                        ),
                        RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
                    )
                )
                val rec = nodes.blur.beginRecording()
                try {
                    draw(this, layoutDirection, Canvas(rec), size) {
                        translate(-o.x, -o.y) {
                            background()
                            drawIntoCanvas { it.nativeCanvas.drawRenderNode(nodes.content) }
                        }
                    }
                } finally {
                    nodes.blur.endRecording()
                }
                native.drawRenderNode(nodes.blur)
            }
        }
        drawContent()
    }

/** blurSource-এর ভাই-এলিমেন্টে কাচের ব্লার; প্রতিটির নিজস্ব নোড */
fun Modifier.glassPane(nodes: Any?, shape: androidx.compose.ui.graphics.Shape, sourceOrigin: () -> Offset): Modifier = composed {
    val own: Any? = remember {
        if (Build.VERSION.SDK_INT >= 31 && nodes is BlurNodes) BlurNodes(nodes.content) else null
    }
    var pos by remember { mutableStateOf(Offset.Zero) }
    val dark = LocalIsDark.current
    val bg = MaterialTheme.colorScheme.background
    val tint = (if (dark) androidx.compose.ui.graphics.Color(0xFF3A3A3D) else androidx.compose.ui.graphics.Color(0xFFF4F4F6))
        .copy(alpha = if (own != null) 0.6f else 0.95f)
    onGloballyPositioned { pos = it.positionInRoot() }
        .clip(shape)
        .blurBehind(own, { pos - sourceOrigin() }) { drawRect(bg) }
        .background(tint)
        .pointerInput(Unit) { detectTapGestures { } }
}
