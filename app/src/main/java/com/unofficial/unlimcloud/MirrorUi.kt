package com.unofficial.unlimcloud

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** একটি ক্লাউড-ফোল্ডারের "ফোনে মিরর" সেটিং ও অবস্থা */
@Composable
fun MirrorDialog(folder: String, onDismiss: () -> Unit, onPickFolder: () -> Unit) {
    val rules by FolderMirror.rules.collectAsState()
    val statuses by FolderMirror.status.collectAsState()
    val rule = rules.firstOrNull { it.folder == folder }
    if (rule == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Mirror to phone", "ফোনে মিরর")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LucideIcon(Lucide.Cloud, iconSize = 18.dp)
                    Text(folder, modifier = Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.bodyMedium)
                    LucideIcon(Lucide.ArrowRight, iconSize = 16.dp)
                    LucideIcon(Lucide.Smartphone, iconSize = 18.dp, modifier = Modifier.padding(start = 6.dp))
                    Text(FolderMirror.prettyPath(rule.uri), modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    statuses[folder] ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Also delete from phone when removed from cloud", "ক্লাউড থেকে সরলে ফোন থেকেও মুছুন"), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            tr("Only files this mirror downloaded are ever deleted", "শুধু মিররের নিজের নামানো ফাইলই মুছবে"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = rule.deleteRemoved, onCheckedChange = { FolderMirror.setDeleteRemoved(folder, it) })
                }
                ActionButton(tr("Sync now", "এখনই সিঙ্ক করুন")) { FolderMirror.syncNow() }
                ActionButton(tr("Re-check & download missing files", "আবার মিলিয়ে দেখুন ও না-থাকা ফাইল নামান")) { FolderMirror.refill(folder) }
                ActionButton(tr("Change phone folder", "ফোনের ফোল্ডার বদলান")) { onPickFolder() }
                ActionButton(tr("Stop mirroring (keeps files on phone)", "মিরর বন্ধ করুন (ফোনের ফাইল থাকবে)"), danger = true) {
                    FolderMirror.disable(folder)
                    onDismiss()
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close", "বন্ধ")) } }
    )
}
