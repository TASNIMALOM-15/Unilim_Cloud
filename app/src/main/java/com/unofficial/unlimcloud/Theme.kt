package com.unofficial.unlimcloud

import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import android.app.Activity
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val LightScheme = lightColorScheme(
    primary = Color(0xFF2E9E3F),
    onPrimary = Color.White,
    secondary = Color(0xFF65DE69),
    background = Color(0xFFF2F3F5),
    onBackground = Color(0xFF111418),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111418),
    onSurfaceVariant = Color(0xFF4A505C),
    error = Color(0xFFD32F2F),
    outlineVariant = Color(0x22000000)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF5BE37A),
    onPrimary = Color(0xFF00210A),
    secondary = Color(0xFF65DE69),
    background = Color(0xFF0D0D0F),
    onBackground = Color(0xFFECEFF4),
    surface = Color(0xFF171B22),
    onSurface = Color(0xFFECEFF4),
    onSurfaceVariant = Color(0xFFB4BAC6),
    error = Color(0xFFFF6B6B),
    outlineVariant = Color(0x33FFFFFF)
)

/**
 * পুরো অ্যাপের মূল কাঠামো: থিম (লাইট/ডার্ক/অটো) ও অ্যাক্সেন্ট ঠিক করে, সলিড ব্যাকগ্রাউন্ড দেয়।
 * (গ্লাস/ওয়ালপেপার বাতিল করা হয়েছে)
 */
@Composable
fun AppRoot(content: @Composable () -> Unit) {
    val ap by Appearance.state.collectAsState()
    val systemDark = isSystemInDarkTheme()

    val dark = when (ap.themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.AUTO -> systemDark
    }

    var scheme = if (dark) DarkScheme else LightScheme
    val ctx = LocalContext.current
    val accentColor: Color? = when {
        ap.accent == -1 && Build.VERSION.SDK_INT >= 31 ->
            (if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)).primary
        ap.accent > 0 && ap.accent < Appearance.accents.size -> Appearance.accents[ap.accent].color
        else -> null
    }
    if (accentColor != null) {
        // ডার্ক থিমে রঙ একটু হালকা করা হয়, যাতে কালো ব্যাকগ্রাউন্ডে স্পষ্ট দেখা যায়
        val p = if (dark && ap.accent != -1) lerp(accentColor, Color.White, 0.3f) else accentColor
        scheme = scheme.copy(
            primary = p,
            onPrimary = if (p.luminance() > 0.5f) Color(0xFF101010) else Color.White,
            secondary = lerp(p, Color.White, 0.3f)
        )
    }
    val amoledOn = dark && ap.amoled
    if (amoledOn) scheme = scheme.copy(background = Color.Black, surface = Color(0xFF0A0A0A))

    // স্ট্যাটাস/নেভিগেশন বারের আইকনের রঙ থিম অনুযায়ী
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    val baseDensity = LocalDensity.current
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * ap.fontScale),
            LocalIsDark provides dark,
            LocalContentColor provides scheme.onBackground
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(scheme.background)
                    // উপরে প্যাডিং নেই: হেডারের ব্লার স্ট্যাটাস বার পর্যন্ত যায়
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            ) {
                content()
            }
        }
    }
}
