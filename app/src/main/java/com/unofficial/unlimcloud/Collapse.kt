package com.unofficial.unlimcloud

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Velocity
import kotlin.math.roundToInt

/**
 * স্ক্রল-ডাউনে টাইটেল-বার উপরে উঠে মিলিয়ে যায়, স্ক্রল-আপে ফিরে আসে।
 * consume = true হলে (কনটেন্ট হেডারের নিচে ঠেলে বসানো) হেডার সরার সময় স্ক্রল খেয়ে ফেলে, যাতে দ্বিগুণ না নড়ে।
 */
class CollapseState(private val consume: Boolean) {
    var offset by mutableFloatStateOf(0f)      // 0 .. -headerHeight
    var headerHeight by mutableIntStateOf(0)
    var pinnedHeight by mutableIntStateOf(0)

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val max = headerHeight.toFloat()
            if (max <= 0f || available.y == 0f) return Offset.Zero
            val new = (offset + available.y).coerceIn(-max, 0f)
            val used = new - offset
            offset = new
            return if (consume) Offset(0f, used) else Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            settle()
            return Velocity.Zero
        }
    }

    /** অর্ধেক অবস্থায় থেমে না থেকে পুরো দেখা/পুরো লুকানোয় গিয়ে বসে */
    suspend fun settle() {
        val max = headerHeight.toFloat()
        if (max <= 0f || offset == 0f || offset == -max) return
        val target = if (offset > -max / 2) 0f else -max
        animate(offset, target, animationSpec = spring(stiffness = 600f)) { v, _ -> offset = v }
    }
}

@Composable
fun rememberCollapseState(consume: Boolean = false) = remember { CollapseState(consume) }

/** header লুকিয়ে যায় (উপরে উঠে + ফিকে হয়ে), pinned উপরে উঠে তার জায়গা নেয় কিন্তু থেকে যায় */
@Composable
fun CollapsingHeader(
    state: CollapseState,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
    pinned: @Composable () -> Unit = {}
) {
    Layout(
        contents = listOf(
            { Column(Modifier.onSizeChanged { state.headerHeight = it.height }) { header() } },
            { Column(Modifier.onSizeChanged { state.pinnedHeight = it.height }) { pinned() } }
        ),
        modifier = modifier.clipToBounds()
    ) { (hm, pm), c ->
        val loose = c.copy(minHeight = 0)
        val h = hm.map { it.measure(loose) }
        val p = pm.map { it.measure(loose) }
        val hH = h.maxOfOrNull { it.height } ?: 0
        val pH = p.maxOfOrNull { it.height } ?: 0
        val off = state.offset.coerceIn(-hH.toFloat(), 0f)
        val visible = (hH + off).roundToInt().coerceAtLeast(0)
        val w = maxOf(h.maxOfOrNull { it.width } ?: 0, p.maxOfOrNull { it.width } ?: 0, c.minWidth)
        layout(w, visible + pH) {
            val fade = if (hH == 0) 1f else (1f + off / hH).coerceIn(0f, 1f)
            h.forEach { it.placeWithLayer(0, off.roundToInt()) { alpha = fade * fade } }
            p.forEach { it.place(0, visible) }
        }
    }
}
