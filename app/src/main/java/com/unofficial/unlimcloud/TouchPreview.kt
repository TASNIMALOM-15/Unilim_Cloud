package com.unofficial.unlimcloud

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val FRAME_MS = 250L

/**
 * আঙুল ছোঁয়া থেকে তোলা পর্যন্ত true। কোনো ইভেন্ট consume করে না, আর Initial pass-এ শোনে,
 * তাই স্ক্রোল, ট্যাপ, লং-প্রেস আগের মতোই চলে এবং স্ক্রোলের সময়ও ছোঁয়া ধরা পড়ে।
 */
fun Modifier.onTouching(change: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        change(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            change(false)
        }
    }
}

/** সাধারণ থাম্বনেইল; play হলে ও ভিডিওর seek-sheet থাকলে ফ্রেমগুলো পরপর চলে */
@Composable
fun PreviewThumb(f: CloudFile, play: Boolean, modifier: Modifier = Modifier, corner: Dp) {
    var sheet by remember(f.messageId) { mutableStateOf<SeekSheet?>(null) }
    var frame by remember(f.messageId) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(f.messageId, play) {
        if (!play || !f.isVideo()) {
            frame = null
            return@LaunchedEffect
        }
        val s = sheet ?: withContext(Dispatchers.IO) {
            try { SeekSheet.from(SidecarStore.load(f.messageId)) } catch (e: Exception) { null }
        }?.also { sheet = it } ?: return@LaunchedEffect
        var i = 0
        while (s.count > 0) {
            frame = withContext(Dispatchers.Default) { s.tileAt(i * s.interval * 1000L) }
            i = (i + 1) % s.count
            delay(FRAME_MS)
        }
    }

    Box(modifier) {
        Thumb(f, Modifier.fillMaxSize(), corner)
        frame?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(corner))
            )
        }
    }
}
