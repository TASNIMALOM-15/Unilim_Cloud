package com.unofficial.unlimcloud

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "Share → Unlim Cloud" করা ফাইল কোন ফোল্ডারে যাবে তা জিজ্ঞেস করে আপলোড শুরু করে। */
@Composable
fun ShareUploadDialog(uris: List<Uri>, onFinished: () -> Unit) {
    val context = LocalContext.current
    val files by TdManager.files.collectAsState()
    val custom by TdManager.customFolders.collectAsState()

    // ফোল্ডারের পূর্ণ তালিকার জন্য সব ফাইলের তথ্য লোড করা হয়
    DisposableEffect(Unit) {
        TdManager.setNeedAll(true)
        onDispose { TdManager.setNeedAll(false) }
    }
    val folders = remember(files, custom) { TdManager.folderNames(files, custom) }

    var selected by remember { mutableStateOf("") }
    var newFolder by remember { mutableStateOf("") }

    // শুরুর কয়েকটি ফাইলের নাম (ব্যাকগ্রাউন্ডে পড়া হয়)
    var names by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(uris) {
        names = withContext(Dispatchers.IO) {
            uris.take(3).map { uri ->
                var n: String? = null
                try {
                    context.contentResolver.query(
                        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                    )?.use { c ->
                        if (c.moveToFirst() && !c.isNull(0)) n = c.getString(0)
                    }
                } catch (_: Exception) {
                }
                n ?: (uri.lastPathSegment ?: "ফাইল")
            }
        }
    }

    GlassAlertDialog(
        onDismissRequest = onFinished,
        title = { Text("Unlim Cloud-এ আপলোড") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${uris.size}টি ফাইল", style = MaterialTheme.typography.titleMedium)
                names.forEach {
                    Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (uris.size > names.size && names.isNotEmpty()) {
                    Text("…আরও ${uris.size - names.size}টি", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Text("ফোল্ডার", style = MaterialTheme.typography.labelLarge)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassChip(
                        selected = selected.isEmpty() && newFolder.isBlank(),
                        onClick = { selected = ""; newFolder = "" },
                        label = { Text("ফোল্ডারহীন") }
                    )
                    folders.forEach { f ->
                        GlassChip(
                            selected = selected == f && newFolder.isBlank(),
                            onClick = { selected = f; newFolder = "" },
                            label = { Text(f) }
                        )
                    }
                }
                OutlinedTextField(
                    value = newFolder,
                    onValueChange = { newFolder = it },
                    colors = glassFieldColors(),
                    singleLine = true,
                    label = { Text("অথবা নতুন ফোল্ডার") }
                )
            }
        },
        dismissButton = { TextButton(onClick = onFinished) { Text("বাতিল") } },
        confirmButton = {
            TextButton(onClick = {
                val target = if (newFolder.isNotBlank()) {
                    TdManager.createFolder(newFolder) ?: ""
                } else selected
                uris.forEach { TdManager.upload(context.contentResolver, it, target) }
                onFinished()
            }) { Text("আপলোড") }
        }
    )
}
