package com.unofficial.unlimcloud

import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** "Share → Unlim Cloud" করা ফাইল: Drive-এ ফোল্ডারে ঢুকে "Upload here" চাপলে আপলোড হয় */
@Composable
fun ShareUploadBar(uris: List<Uri>, canUpload: Boolean, target: String) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = LocalNavInset.current + 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(tr("Files: ${uris.size}", "${uris.size}টি ফাইল"), Modifier.weight(1f))
        TextButton(onClick = { ShareInbox.clear() }) { Text(tr("Cancel", "বাতিল")) }
        GlassButton(primary = true, enabled = canUpload, onClick = {
            if (target == EncVault.TARGET) EncVault.enqueueShared(uris)
            else uris.forEach {
                try { context.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                TdManager.upload(context.contentResolver, it, target)
            }
            ShareInbox.clear()
        }) { Text(tr("Upload here", "এখানে আপলোড")) }
    }
}
