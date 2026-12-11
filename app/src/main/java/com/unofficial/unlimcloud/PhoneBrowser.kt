package com.unofficial.unlimcloud

import androidx.compose.foundation.layout.Column
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import java.io.File

private fun hasAccess(ctx: android.content.Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

/** হোমের "ইন্টারনাল স্টোরেজ" ব্রাউজার: ফোল্ডারে ঢোকা, ফাইল খোলা */
@Composable
fun PhoneBrowser(onExit: () -> Unit) {
    val ctx = LocalContext.current
    val root = remember { Environment.getExternalStorageDirectory() }
    var granted by remember { mutableStateOf(hasAccess(ctx)) }
    var dir by rememberSaveable { mutableStateOf(root.path) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val ob = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) granted = hasAccess(ctx) }
        owner.lifecycle.addObserver(ob)
        onDispose { owner.lifecycle.removeObserver(ob) }
    }
    val legacyPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = hasAccess(ctx) }

    val cur = File(dir)
    val atRoot = cur.path == root.path
    BackHandler { if (atRoot || !granted) onExit() else dir = (cur.parentFile ?: root).path }

    val files = remember(dir, granted) {
        if (!granted) emptyList()
        else (cur.listFiles()?.toList() ?: emptyList())
            .filter { !it.name.startsWith(".") }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
    }

    BlurHeader(
        header = {
            Column {
            GlassTopBar(
                title = { Text(if (atRoot) tr("Internal storage", "ইন্টারনাল স্টোরেজ") else cur.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    GlassIconButton(onClick = { if (atRoot || !granted) onExit() else dir = (cur.parentFile ?: root).path }) { LucideIcon(Lucide.ArrowLeft) }
                }
            )
            }
        },
        pinned = {
            Column {
            if (granted && files.isNotEmpty()) Text(
                    cur.path.removePrefix(root.path).ifEmpty { "/" }, fontSize = 12.sp, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
}
        }
    ) {
        Column(Modifier.fillMaxSize()) {
            if (!granted) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("Allow access to browse your files", "ফাইল দেখতে অনুমতি দিন"))
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        if (Build.VERSION.SDK_INT >= 30) {
                            try {
                                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
                            } catch (e: Exception) {
                                ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                            }
                        } else legacyPerm.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                    }) { Text(tr("Grant access", "অনুমতি দিন")) }
                }
            } else if (files.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(tr("Empty folder", "ফোল্ডার খালি"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = LocalTopInset.current, bottom = LocalNavInset.current)) {
                    items(files, key = { it.path }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (f.isDirectory) dir = f.path
                                else TdManager.pendingAction.value = FileAction(f.path, f.name, false)
                            }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val ext = f.name.substringAfterLast('.', "").lowercase()
                            LucideIcon(
                                when {
                                    f.isDirectory -> Lucide.Folder
                                    ext in setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "ts") -> Lucide.FileVideo
                                    ext in setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus") -> Lucide.FileAudio
                                    ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> Lucide.Image
                                    else -> Lucide.File
                                }, iconSize = 24.dp
                            )
                            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                                Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (f.isDirectory) "${f.listFiles()?.size ?: 0} " + tr("items", "টি আইটেম")
                                    else formatSize(f.length()) + " • " + formatDate((f.lastModified() / 1000).toInt()),
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
