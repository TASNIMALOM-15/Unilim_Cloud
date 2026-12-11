package com.unofficial.unlimcloud

import androidx.compose.foundation.layout.statusBarsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** এনক্রিপ্টেড ভল্টের স্ক্রিন: তৈরি → আনলক → ফাইল তালিকা */
@Composable
fun EncryptedVaultScreen(onBack: () -> Unit, onPick: (String) -> Unit, onOpenTransfers: () -> Unit) {
    val state by EncVault.state.collectAsState()
    BackHandler { onBack() }
    when (state) {
        VState.Checking -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        VState.NeedSetup -> VaultSetup(onBack)
        VState.Locked -> VaultUnlock(onBack)
        VState.Unlocked -> VaultFiles(onBack, onPick, onOpenTransfers)
    }
}

@Composable
private fun PassField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        colors = glassFieldColors(),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun VaultSetup(onBack: () -> Unit) {
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    var ack by remember { mutableStateOf(false) }
    val working by EncVault.working.collectAsState()
    val err by EncVault.error.collectAsState()
    LaunchedEffect(Unit) { EncVault.error.value = null }
    val ok = p1.length >= 10 && p1 == p2 && ack && !working

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = LocalNavInset.current).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        BackTextButton(onBack)
        IconLabel(Lucide.ShieldCheck, tr("Create encrypted vault", "এনক্রিপ্টেড ভল্ট তৈরি"), iconSize = 28.dp, style = MaterialTheme.typography.headlineSmall)
        Text(
            tr(
                "A separate private Telegram channel will be created. Every file you upload here — and its name and size — is encrypted on your phone (AES-256-GCM) before upload. Telegram's servers only see random bytes.",
                "একটি আলাদা প্রাইভেট Telegram চ্যানেল তৈরি হবে। এখানে আপলোড করা প্রতিটি ফাইল (এবং তার নাম ও সাইজ) আপলোডের আগে ফোনেই AES-256-GCM দিয়ে এনক্রিপ্ট হবে। Telegram-এর সার্ভার শুধু এলোমেলো বাইট দেখবে।"
            ),
            style = MaterialTheme.typography.bodyMedium
        )
        PassField(p1, tr("Encryption passphrase (min 10 characters)", "এনক্রিপশন পাসফ্রেজ (কমপক্ষে ১০ অক্ষর)")) { p1 = it }
        PassField(p2, tr("Enter again", "আবার লিখুন")) { p2 = it }
        Text(
            tr(
                "Use a long, unique passphrase. It is separate from the app PIN and is never stored or sent anywhere.",
                "লম্বা ও অনন্য পাসফ্রেজ দিন। এটি অ্যাপ PIN থেকে আলাদা এবং কোথাও জমা বা পাঠানো হয় না।"
            ),
            style = MaterialTheme.typography.bodySmall
        )
        Row(Modifier.fillMaxWidth().clickable { ack = !ack }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = ack, onCheckedChange = { ack = it })
            Text(
                tr(
                    "I understand: if I forget this passphrase, the files can NEVER be recovered — not even by the developer or Telegram.",
                    "আমি বুঝেছি: পাসফ্রেজ ভুলে গেলে ফাইল কখনোই ফেরত পাওয়া যাবে না — ডেভেলপার বা Telegram-ও পারবে না।"
                ),
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (p1.isNotEmpty() && p2.isNotEmpty() && p1 != p2) Text(tr("Passphrases don't match", "পাসফ্রেজ মেলেনি"), color = MaterialTheme.colorScheme.error)
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        GlassButton(primary = true, enabled = ok, onClick = { EncVault.setup(p1) }, modifier = Modifier.fillMaxWidth()) {
            if (working) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text(tr("Create vault", "ভল্ট তৈরি করুন"))
        }
    }
}

@Composable
private fun VaultUnlock(onBack: () -> Unit) {
    var p by remember { mutableStateOf("") }
    val working by EncVault.working.collectAsState()
    val err by EncVault.error.collectAsState()
    val ctx = LocalContext.current
    val bioOn = remember { VaultBio.enabled(ctx) && VaultBio.available(ctx) }
    fun bio() = VaultBio.unlock(ctx) { k -> if (k != null) EncVault.unlockWithKeys(k) }
    LaunchedEffect(Unit) {
        EncVault.error.value = null
        val saved = if (Security.paused) withContext(Dispatchers.IO) { VaultSkip.load(ctx) } else null
        if (saved != null) EncVault.unlockWithKeys(saved) else if (bioOn) bio()
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconLabel(Lucide.ShieldCheck, tr("Encrypted vault", "এনক্রিপ্টেড ভল্ট"), iconSize = 28.dp, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))
        PassField(p, tr("Encryption passphrase", "এনক্রিপশন পাসফ্রেজ")) { p = it }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(16.dp))
        GlassButton(primary = true, enabled = p.isNotEmpty() && !working, onClick = { EncVault.unlock(p) }, modifier = Modifier.fillMaxWidth()) {
            if (working) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text(tr("Unlock", "আনলক"))
        }
        if (bioOn) TextButton(onClick = { bio() }) { Text(tr("Unlock with fingerprint", "ফিঙ্গারপ্রিন্ট দিয়ে খুলুন")) }
        BackTextButton(onBack)
    }
}

@Composable
private fun VaultFiles(onBack: () -> Unit, onPick: (String) -> Unit, onOpenTransfers: () -> Unit) {
    val skipCtx = LocalContext.current
    LaunchedEffect(Unit) { if (Security.paused) EncVault.keys?.let { k -> withContext(Dispatchers.IO) { VaultSkip.save(skipCtx, k) } } }
    val files by EncVault.items.collectAsState()
    val loading by EncVault.loading.collectAsState()
    val ctx = LocalContext.current
    var selected by remember { mutableStateOf<CloudFile?>(null) }
    var toDelete by remember { mutableStateOf<CloudFile?>(null) }
    var details by remember { mutableStateOf<CloudFile?>(null) }
    val extra by LocalIndex.extraFolders.collectAsState()
    var folder by remember { mutableStateOf("") }          // "" = রুট
    var bioOn by remember { mutableStateOf(VaultBio.enabled(ctx)) }
    var offerBio by remember { mutableStateOf(VaultBio.available(ctx) && !VaultBio.enabled(ctx) && !VaultBio.declined(ctx)) }
    if (offerBio) GlassAlertDialog(
        onDismissRequest = { offerBio = false },
        title = { Text(tr("Unlock with fingerprint?", "ফিঙ্গারপ্রিন্টে আনলক?")) },
        text = { Text(tr("Next time you can open the vault with your fingerprint instead of the passphrase.", "পরের বার পাসফ্রেজের বদলে ফিঙ্গারপ্রিন্ট দিয়ে ভল্ট খুলতে পারবেন।")) },
        confirmButton = { TextButton(onClick = {
            offerBio = false
            EncVault.keys?.let { k -> VaultBio.enable(ctx, k) { bioOn = it } }
        }) { Text(tr("Enable", "চালু করুন")) } },
        dismissButton = { TextButton(onClick = { offerBio = false; VaultBio.decline(ctx) }) { Text(tr("Not now", "এখন না")) } }
    )
    var newFolder by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<CloudFile?>(null) }
    var moving by remember { mutableStateOf<CloudFile?>(null) }
    val folderNames = remember(files, extra) { (files.map { it.folder } + extra).filter { it.isNotEmpty() }.distinct().sorted() }
    val sorted = remember(files, folder) { files.filter { it.folder == folder }.sortedByDescending { it.date } }
    BackHandler(enabled = folder.isNotEmpty()) { folder = "" }
    DisposableEffect(folder) {
        EncVault.uploadFolder = folder
        onDispose { EncVault.uploadFolder = "" }
    }

    BlurHeader(
        header = {
            Column {
            GlassTopBar(
                title = { IconLabel(if (folder.isEmpty()) Lucide.ShieldCheck else Lucide.Folder, if (folder.isEmpty()) tr("Encrypted vault", "এনক্রিপ্টেড ভল্ট") else folder, iconSize = 22.dp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    GlassIconButton(onClick = { if (folder.isNotEmpty()) folder = "" else onBack() }) { LucideIcon(Lucide.ArrowLeft, tr("Back", "পিছনে")) }
                },
                actions = {
                    if (folder.isEmpty()) GlassIconButton(onClick = { newFolder = true }) { LucideIcon(Lucide.FolderPlus, tr("New folder", "নতুন ফোল্ডার")) }
                    if (VaultBio.available(ctx)) GlassIconButton(onClick = {
                        if (bioOn) { VaultBio.disable(ctx); bioOn = false }
                        else EncVault.keys?.let { k -> VaultBio.enable(ctx, k) { bioOn = it } }
                    }) { LucideIcon(Lucide.Fingerprint, tr("Fingerprint unlock", "ফিঙ্গারপ্রিন্ট আনলক"), tint = if (bioOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                    TextButton(onClick = { EncVault.lock() }) { Text(tr("Lock", "লক")) }
                    TransferStatusIcon(onClick = onOpenTransfers)
                }
            )
            }
        },
        pinned = { DriveSubTabs() },
        fab = {
            if (ShareInbox.pending.collectAsState().value.isEmpty()) GlassFab(onClick = { onPick(EncVault.TARGET) }, modifier = Modifier.padding(bottom = LocalNavInset.current)) {
                LucideIcon(Lucide.Plus, tr("Upload", "আপলোড"))
            }
        }
    ) {
        Box(Modifier.fillMaxSize()) {
            if (loading && files.isEmpty()) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else if (sorted.isEmpty() && (folder.isNotEmpty() || folderNames.isEmpty())) {
                Text(
                    tr("The vault is empty. Tap + to upload — files are encrypted automatically.", "ভল্ট খালি। + চেপে আপলোড করুন — ফাইল নিজে থেকেই এনক্রিপ্ট হবে।"),
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = LocalTopInset.current, bottom = LocalNavInset.current)) {
                    if (folder.isEmpty()) items(folderNames, key = { "d:$it" }) { d ->
                        val n = files.count { it.folder == d }
                        Row(
                            Modifier.fillMaxWidth().clickable { folder = d }.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LucideIcon(Lucide.Folder, d)
                            Spacer(Modifier.width(16.dp))
                            Text(d, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                            Text("$n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (n == 0) TextButton(onClick = { LocalIndex.removeFolder(d) }) { Text(tr("Remove", "সরান")) }
                        }
                        HorizontalDivider()
                    }
                    items(sorted, key = { it.messageId }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable { selected = f }.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Thumb(f, Modifier.size(56.dp), corner = 8.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                IconLabel(
                                    Lucide.ShieldCheck,
                                    "${formatSize(f.size)} • ${formatDate(f.date)}",
                                    iconSize = 14.dp,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    selected?.let { f ->
        GlassAlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("${formatSize(f.size)} • ${formatDate(f.date)}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    if (f.isVideo()) {
                        ActionButton(tr("Play", "প্লে করুন"), icon = Lucide.Play) {
                            launchPlayer(ctx, f, sorted.filter { it.isVideo() })
                            selected = null
                        }
                    }
                    ActionButton(tr("Rename", "নাম বদল")) { renaming = f; selected = null }
                    ActionButton(tr("Move to folder", "ফোল্ডারে সরান")) { moving = f; selected = null }
                    ActionButton(tr("Details", "বিস্তারিত")) { details = f; selected = null }
                    ActionButton(tr("Open", "খুলুন")) { TdManager.download(f, DownloadAction.OPEN); selected = null }
                    ActionButton(tr("Share (decrypted)", "শেয়ার করুন (ডিক্রিপ্টেড)")) { TdManager.download(f, DownloadAction.SHARE); selected = null }
                    ActionButton(tr("Save to Downloads (decrypted)", "Downloads-এ সংরক্ষণ (ডিক্রিপ্টেড)")) { TdManager.download(f, DownloadAction.SAVE); selected = null }
                    ActionButton(tr("Delete", "মুছুন"), danger = true) { toDelete = f; selected = null }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(tr("Close", "বন্ধ")) } }
        )
    }

    details?.let { FileDetailsDialog(it) { details = null } }

    toDelete?.let { f ->
        GlassAlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(tr("Delete file?", "ফাইল মুছবেন?")) },
            text = { Text("\"${f.name}\" " + tr("will be permanently deleted from the vault channel.", "ভল্ট চ্যানেল থেকে স্থায়ীভাবে মুছে যাবে।")) },
            confirmButton = {
                TextButton(onClick = { EncVault.delete(listOf(f)); toDelete = null }) { Text(tr("Delete", "মুছুন")) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }

    if (newFolder) {
        var t by remember { mutableStateOf("") }
        GlassAlertDialog(
            onDismissRequest = { newFolder = false },
            title = { Text(tr("New folder", "নতুন ফোল্ডার")) },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { LocalIndex.addFolder(t); newFolder = false }) { Text(tr("Create", "তৈরি")) } },
            dismissButton = { TextButton(onClick = { newFolder = false }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }
    renaming?.let { f ->
        var t by remember(f.messageId) { mutableStateOf(f.name) }
        GlassAlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(tr("Rename", "নাম বদল")) },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { EncVault.editMeta(f, newName = t); renaming = null }) { Text(tr("Save", "সেভ")) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }
    moving?.let { f ->
        GlassAlertDialog(
            onDismissRequest = { moving = null },
            title = { Text(tr("Move to", "কোথায় সরাবেন")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (f.folder.isNotEmpty()) ActionButton(tr("Vault root", "মূল ভল্ট"), icon = Lucide.ShieldCheck) { EncVault.editMeta(f, newFolder = ""); moving = null }
                    folderNames.filter { it != f.folder }.forEach { d ->
                        ActionButton(d, icon = Lucide.Folder) { EncVault.editMeta(f, newFolder = d); moving = null }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moving = null }) { Text(tr("Close", "বন্ধ")) } }
        )
    }
}
