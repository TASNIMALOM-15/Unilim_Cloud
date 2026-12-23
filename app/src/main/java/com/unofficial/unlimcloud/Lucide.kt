package com.unofficial.unlimcloud

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.Alignment
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser

/** ভিডিও প্লেয়ারের আইকনের আকার (dp)। বড়/ছোট করতে শুধু এই দুটি সংখ্যা বদলান। */
const val PLAYER_ICON_DP = 20   // আইকনের নিজের আকার
const val PLAYER_HIT_DP = 40    // ট্যাপ করার জায়গা

/**
 * Lucide (https://lucide.dev) আইকন, ২৪×২৪ গ্রিড, স্ট্রোক ২, গোল প্রান্ত।
 * প্রতিটি আইকন কয়েকটি path-এর তালিকা।
 */
object Lucide {
    val ArrowLeft = arrayOf("m12 19-7-7 7-7", "M19 12H5")
    val ArrowUp = arrayOf("m5 12 7-7 7 7", "M12 19V5")
    val ArrowDown = arrayOf("M12 5v14", "m19 12-7 7-7-7")
    val Menu = arrayOf("M4 12h16", "M4 6h16", "M4 18h16")
    val X = arrayOf("M18 6 6 18", "m6 6 12 12")
    val Calendar = arrayOf("M8 2v4", "M16 2v4", "M5 4h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z", "M3 10h18")
    val Search = arrayOf("M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0", "m21 21-4.3-4.3")
    val Plus = arrayOf("M5 12h14", "M12 5v14")
    val Minus = arrayOf("M5 12h14")
    val Trash = arrayOf(
        "M3 6h18",
        "M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6",
        "M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2",
        "M10 11v6",
        "M14 11v6"
    )
    val MoreVertical = arrayOf(
        "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
        "M11 5a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
        "M11 19a1 1 0 1 0 2 0a1 1 0 1 0 -2 0"
    )
    val Image = arrayOf(
        "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
        "M7 9a2 2 0 1 0 4 0a2 2 0 1 0 -4 0",
        "m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21"
    )
    val Folder = arrayOf(
        "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
    )
    val FolderPlus = arrayOf(
        "M12 10v6",
        "M9 13h6",
        "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
    )
    val Download = arrayOf("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "m7 10 5 5 5-5", "M12 15V3")
    val Upload = arrayOf("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "m17 8-5-5-5 5", "M12 3v12")
    val Lock = arrayOf(
        "M7 11V7a5 5 0 0 1 10 0v4",
        "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z"
    )
    val Unlock = arrayOf(
        "M7 11V7a5 5 0 0 1 9.9-1",
        "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z"
    )
    val RotateCw = arrayOf("M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8", "M21 3v5h-5")
    val Maximize = arrayOf(
        "M8 3H5a2 2 0 0 0-2 2v3",
        "M21 8V5a2 2 0 0 0-2-2h-3",
        "M3 16v3a2 2 0 0 0 2 2h3",
        "M16 21h3a2 2 0 0 0 2-2v-3"
    )
    val List = arrayOf("M8 6h13", "M8 12h13", "M8 18h13", "M3 6h.01", "M3 12h.01", "M3 18h.01")
    val ZoomIn = arrayOf("M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0", "m21 21-4.3-4.3", "M11 8v6", "M8 11h6")
    val ZoomOut = arrayOf("M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0", "m21 21-4.3-4.3", "M8 11h6")
    val Check = arrayOf("M20 6 9 17l-5-5")
    val ArrowRight = arrayOf("M5 12h14", "m12 5 7 7-7 7")
    val CornerLeftUp = arrayOf("M14 9 9 4 4 9", "M20 20h-7a4 4 0 0 1-4-4V4")
    val Fingerprint = arrayOf("M12 10a2 2 0 0 0-2 2c0 1.02-.1 2.51-.26 4", "M14 13.12c0 2.38 0 6.38-1 8.88", "M17.29 21.02c.12-.6.43-2.3.5-3.02", "M2 12a10 10 0 0 1 18-6", "M2 16h.01", "M21.8 16c.2-2 .131-5.354 0-6", "M5 19.5C5.5 18 6 15 6 12a6 6 0 0 1 .34-2", "M8.65 22c.21-.66.45-1.32.57-2", "M9 6.8a6 6 0 0 1 9 5.2v2")
    val Pin = arrayOf("M12 17v5", "M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z")
    val Pip = arrayOf("M21 9V6a2 2 0 0 0-2-2H4a2 2 0 0 0-2 2v10c0 1.1.9 2 2 2h4", "M14 13h6a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2h-6a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2z")
    val Bookmark = arrayOf("m19 21-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16z")
    val Play = arrayOf("M6 3 20 12 6 21 6 3z")
    val Pause = arrayOf(
        "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z",
        "M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z"
    )
    val FastForward = arrayOf("m13 19 9-7-9-7v14z", "m2 19 9-7-9-7v14z")
    val Rewind = arrayOf("m11 19-9-7 9-7v14z", "m22 19-9-7 9-7v14z")
    val FolderOpen = arrayOf("m6 14 1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0 1 2 2v2")
    val File = arrayOf("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z", "M14 2v4a2 2 0 0 0 2 2h4")
    val Music = arrayOf("M9 18V5l12-2v13", "M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M15 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0")
    val Cloud = arrayOf("M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z")
    val Smartphone = arrayOf("M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M12 18h.01")
    val RefreshCw = arrayOf(
        "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8", "M21 3v5h-5",
        "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16", "M8 16H3v5"
    )
    val ShieldCheck = arrayOf(
        "M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z",
        "m9 12 2 2 4-4"
    )
    val FlipHorizontal = arrayOf(
        "M8 3H5a2 2 0 0 0-2 2v14c0 1.1.9 2 2 2h3", "M16 3h3a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-3",
        "M12 20v2", "M12 14v2", "M12 8v2", "M12 2v2"
    )
    val Moon = arrayOf("M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z")
    val Repeat = arrayOf("m17 2 4 4-4 4", "M3 11v-1a4 4 0 0 1 4-4h14", "m7 22-4-4 4-4", "M21 13v1a4 4 0 0 1-4 4H3")
    val Headphones = arrayOf("M3 14h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a9 9 0 0 1 18 0v7a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3")
    val MessageSquare = arrayOf("M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z")
    val Bell = arrayOf("M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9", "M10.3 21a1.94 1.94 0 0 0 3.4 0")
    val BellOff = arrayOf("M8.7 3A6 6 0 0 1 18 8a21.3 21.3 0 0 0 .6 5", "M17 17H3s3-2 3-9a4.67 4.67 0 0 1 .3-1.7", "M10.3 21a1.94 1.94 0 0 0 3.4 0", "m2 2 20 20")
    val LogOut = arrayOf("M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4", "m16 17 5-5-5-5", "M21 12H9")
    val LinkChain = arrayOf("M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71", "M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71")
    val Reply = arrayOf("M9 14 4 9l5-5", "M20 20v-7a4 4 0 0 0-4-4H4")
    val CornerUpRight = arrayOf("m15 14 5-5-5-5", "M4 20v-7a4 4 0 0 1 4-4h12")
    val Copy = arrayOf("M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2z", "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2")
    val Pencil = arrayOf("M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z")
    val CheckCircle = arrayOf("M22 11.08V12a10 10 0 1 1-5.93-9.14", "m9 11 3 3L22 4")
    val TextT = arrayOf("M4 7V4h16v3", "M9 20h6", "M12 4v16")
    val Megaphone = arrayOf("m3 11 18-5v12L3 14v-3z", "M11.6 16.8a3 3 0 1 1-5.8-1.6")
    val Users = arrayOf("M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2", "M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8", "M22 21v-2a4 4 0 0 0-3-3.87", "M16 3.13a4 4 0 0 1 0 7.75")
    val Smile = arrayOf("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z", "M8 14s1.5 2 4 2 4-2 4-2", "M9 9h.01", "M15 9h.01")
    val ChevronUp = arrayOf("m18 15-6-6-6 6")
    val ChevronDown = arrayOf("m6 9 6 6 6-6")
    val Shield = arrayOf("M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z")
    val Clock = arrayOf("M12 6v6l4 2", "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0z")
    val UserX = arrayOf("M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2", "M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8", "m17 8 5 5", "m22 8-5 5")
    val UserPlus = arrayOf("M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2", "M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8", "M19 8v6", "M22 11h-6")
    val Flag = arrayOf("M4 22V4a1 1 0 0 1 .4-.8A6 6 0 0 1 8 2c3 0 5 2 7.33 2 1.7 0 3.17-.6 4.2-1.2.37-.2.47.1.47.5v10c0 .4-.1.7-.47.9-1 .6-2.5 1.3-4.2 1.3C13 15.5 11 13.5 8 13.5a6 6 0 0 0-3.6 1.3")
    val FolderIcon = arrayOf("M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2z")
    val ArrowUpToLine = arrayOf("M5 3h14", "m18 13-6-6-6 6", "M12 7v14")
    val Archive = arrayOf("M21 8v13H3V8", "M1 3h22v5H1z", "M10 12h4")
    val CheckCheck = arrayOf("M18 6 7 17l-5-5", "m22 10-7.5 7.5L13 16")
    val Eye = arrayOf("M2 12s3-7 10-7 10 7 10 7-3 7-10 7-10-7-10-7Z", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0")
    val Volume2 = arrayOf("M11 5 6 9H2v6h4l5 4V5z", "M15.54 8.46a5 5 0 0 1 0 7.07", "M19.07 4.93a10 10 0 0 1 0 14.14")
    val TriangleAlert = arrayOf("m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3", "M12 9v4", "M12 17h.01")
    val Zap = arrayOf("M13 2 3 14h9l-1 8 10-12h-9l1-8z")
    val Sun = arrayOf(
        "M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0", "M12 2v2", "M12 20v2", "m4.93 4.93 1.41 1.41",
        "m17.66 17.66 1.41 1.41", "M2 12h2", "M20 12h2", "m6.34 17.66-1.41 1.41", "m19.07 4.93-1.41 1.41"
    )
    val FileVideo = arrayOf("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z", "M14 2v4a2 2 0 0 0 2 2h4", "m10 12 5 3-5 3Z")
    val FileAudio = arrayOf("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z", "M14 2v4a2 2 0 0 0 2 2h4", "M9.5 18a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0 -3 0", "M12.5 18v-5l3 1")
    val Android = arrayOf("M5 17a7 7 0 0 1 14 0Z", "m8 6 1.5 2.5", "m16 6-1.5 2.5", "M9.5 13.5h.01", "M14.5 13.5h.01")
    val Package = arrayOf("m7.5 4.27 9 5.15", "M21 8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16Z", "m3.3 7 8.7 5 8.7-5", "M12 22V12")
    val Share = arrayOf("M4 12v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8", "m16 6-4-4-4 4", "M12 2v13")
    val SquarePen = arrayOf(
        "M12 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7",
        "M18.375 2.625a1 1 0 0 1 3 3l-9.013 9.014a2 2 0 0 1-.853.505l-2.873.84a.5.5 0 0 1-.62-.62l.84-2.873a2 2 0 0 1 .506-.852z"
    )
    val Heart = arrayOf("M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z")
    val MoreCircle = arrayOf(
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0",
        "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
        "M16 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
        "M6 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0"
    )
    val RotateSquare = arrayOf("M5 12v5a3 3 0 0 0 3 3h8a3 3 0 0 0 3-3v-6a3 3 0 0 0-3-3h-6", "m13 5-3 3 3 3")
    val LayoutGrid = arrayOf(
        "M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z",
        "M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z",
        "M15 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z",
        "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z"
    )
}

/** আইকনের পাশে লেখা (ইমোজির বদলে Lucide আইকন) */
@Composable
fun IconLabel(
    icon: Array<String>,
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    iconSize: Dp = 18.dp,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) {
    val c = if (color == Color.Unspecified) LocalContentColor.current else color
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        LucideIcon(icon, tint = c, iconSize = iconSize)
        Spacer(Modifier.width(8.dp))
        Text(text, color = c, style = style, maxLines = maxLines, overflow = overflow)
    }
}

/** "← পিছনে" বাটন */
@Composable
fun BackTextButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) {
        IconLabel(Lucide.ArrowLeft, tr("Back", "পিছনে"), color = MaterialTheme.colorScheme.primary)
    }
}

/** মেনুতে বেছে নেওয়া আইটেমের টিক (না বাছলে ফাঁকা জায়গা) */
@Composable
fun MenuCheck(selected: Boolean) {
    if (selected) LucideIcon(Lucide.Check, tint = MaterialTheme.colorScheme.primary, iconSize = 20.dp, strokeWidth = 2.6f)
    else Spacer(Modifier.size(20.dp))
}

private fun newStrokePaint(argb: Int, widthUnits: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = widthUnits
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
    color = argb
}

/** Compose-এর জন্য Lucide আইকন। [fillAlpha] > 0 হলে ভেতরে হালকা রঙ ভরে (ফোল্ডারের মতো)। */
@Composable
fun LucideIcon(
    icon: Array<String>,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    iconSize: Dp = 24.dp,
    strokeWidth: Float = 2f,
    fillAlpha: Float = 0f
) {
    val paths = remember(icon) { icon.map { PathParser.createPathFromPathData(it) } }
    var m = modifier.size(iconSize)
    if (contentDescription != null) m = m.semantics { this.contentDescription = contentDescription }
    Canvas(m) {
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val stroke = newStrokePaint(tint.toArgb(), strokeWidth)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = tint.copy(alpha = fillAlpha).toArgb()
            }
            native.save()
            native.scale(this.size.width / 24f, this.size.height / 24f)
            for (p in paths) {
                if (fillAlpha > 0f) native.drawPath(p, fill)
                native.drawPath(p, stroke)
            }
            native.restore()
        }
    }
}

/** ভিডিও প্লেয়ারের (View) জন্য Lucide আইকন Drawable */
class LucideDrawable(
    icon: Array<String>,
    argb: Int,
    private val strokeUnits: Float = 2f
) : Drawable() {
    private val paths = icon.map { PathParser.createPathFromPathData(it) }
    private val paint = newStrokePaint(argb, strokeUnits)

    override fun draw(canvas: AndroidCanvas) {
        val b = bounds
        if (b.isEmpty) return
        val s = minOf(b.width(), b.height()) / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
        canvas.scale(s, s)
        for (p in paths) canvas.drawPath(p, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
