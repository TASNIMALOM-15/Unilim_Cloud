package com.unofficial.unlimcloud

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal val ErrorRed = Color(0xFFD32F2F)

@Composable
internal fun SectionHeader(text: String, color: Color = Color.Unspecified) {
    Text(
        text,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = if (color == Color.Unspecified) MaterialTheme.colorScheme.primary else color
    )
}

// ============================================================ Menu ট্যাব (সেটিংস ও লগআউট)

/** More ট্যাবের সাব-পেজগুলোর নাম */
private enum class MorePage { ACCOUNT, LANGUAGE, STYLE, VIEW, SECURITY, TRANSFER_SET, STORAGE, PREVIEW, PLAYER, SUBTITLE, AUTO_UPLOAD }

@Composable
fun MenuScreen(onOpenTransfers: () -> Unit = {}, onBack: () -> Unit = {}) {
    var pageName by rememberSaveable { mutableStateOf("") }
    val page = MorePage.values().firstOrNull { it.name == pageName }
    if (page != null) {
        MorePageScreen(page, onBack = { pageName = "" })
    } else {
        MoreMain(onOpenTransfers = onOpenTransfers, onBack = onBack, onOpenPage = { pageName = it.name })
    }
}

@Composable
private fun MoreMain(onOpenTransfers: () -> Unit, onBack: () -> Unit, onOpenPage: (MorePage) -> Unit) {
    val account by TdManager.accountName.collectAsState()
    val columns by TdManager.viewColumns.collectAsState()
    val context = LocalContext.current
    val dark = LocalIsDark.current

    LaunchedEffect(Unit) { PlayerSettings.init(context) }
    val nightMode by PlayerSettings.nightMode.collectAsState()
    val hdrMode by PlayerSettings.hdrMode.collectAsState()
    val continueBtn by PlayerSettings.continueBtn.collectAsState()
    val rememberSpeed by PlayerSettings.rememberSpeed.collectAsState()

    var confirmLogout by remember { mutableStateOf(false) }

    val version = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
    }
    val langName = if (Lang.code == "bn") "বাংলা" else "English"
    val viewName = if (columns == 0) tr("List", "তালিকা") else tr("Grid $columns", "গ্রিড $columns")

    BackHandler(onBack = onBack)

    BlurHeader(header = { SettingsTopBar(tr("Settings", "সেটিংস"), onBack) }) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = LocalTopInset.current, bottom = LocalNavInset.current)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsProfileCard(
                name = if (account.isBlank()) tr("Telegram account", "Telegram অ্যাকাউন্ট") else account,
                subtitle = tr("Telegram · Saved Messages", "Telegram · Saved Messages"),
                onClick = { onOpenPage(MorePage.ACCOUNT) }
            )

            SettingsGroup {
                navRow(SIcon.Transfer, tr("Transfers", "ট্রান্সফার"), tr("Running and finished uploads and downloads", "চলমান ও শেষ হওয়া আপলোড/ডাউনলোড"), onOpenTransfers)
                navRow(SIcon.Sliders, tr("Transfer settings", "ট্রান্সফার সেটিং")) { onOpenPage(MorePage.TRANSFER_SET) }
                navRow(SIcon.Transfer, tr("Storage and cache", "স্টোরেজ ও ক্যাশ"), tr("See and clear cached files by type", "ধরন অনুযায়ী ক্যাশ দেখুন ও মুছুন")) { onOpenPage(MorePage.STORAGE) }
                navRow(SIcon.Transfer, tr("Auto upload", "অটো আপলোড"), tr("Camera/Downloads auto upload and Non Uploaded Files banner", "Camera/Downloads অটো আপলোড ও Non Uploaded Files ব্যানার")) { onOpenPage(MorePage.AUTO_UPLOAD) }
            }

            SettingsGroup {
                switchRow(SIcon.Moon, tr("Dark mode", "ডার্ক মোড"), null, dark) { v ->
                    Appearance.update { it.copy(themeMode = if (v) ThemeMode.DARK else ThemeMode.LIGHT) }
                }
                navRow(SIcon.Languages, tr("Language", "ভাষা"), langName) { onOpenPage(MorePage.LANGUAGE) }
                navRow(SIcon.Palette, tr("Theme and style", "থিম ও স্টাইল"), tr("Accent color, AMOLED black, text size", "অ্যাক্সেন্ট রঙ, AMOLED কালো, লেখার আকার")) { onOpenPage(MorePage.STYLE) }
            }

            SettingsGroup {
                switchRow(SIcon.Sunset, tr("Night mode", "নাইট মোড"), tr("Warm, dim filter in the player", "প্লেয়ারে গরম, কম আলোর ফিল্টার"), nightMode) { PlayerSettings.setNightMode(it) }
                switchRow(SIcon.Sun, tr("HDR mode", "HDR মোড"), tr("HDR output for HDR videos on supported screens", "সাপোর্টেড স্ক্রিনে HDR ভিডিও HDR আউটপুটে"), hdrMode) { PlayerSettings.setHdrMode(it) }
                switchRow(SIcon.Clock, tr("Continue watching button", "Continue Watching বাটন"), null, continueBtn) { PlayerSettings.setContinueBtn(it) }
                switchRow(SIcon.Gauge, tr("Remember last speed", "শেষ স্পিড মনে রাখুন"), null, rememberSpeed) { PlayerSettings.setRememberSpeed(it) }
                navRow(SIcon.Play, tr("Video player", "ভিডিও প্লেয়ার"), tr("Gestures, speed, boost, audio and more", "জেসচার, স্পিড, বুস্ট, অডিও ইত্যাদি")) { onOpenPage(MorePage.PLAYER) }
                navRow(SIcon.Captions, tr("Subtitles", "সাবটাইটেল")) { onOpenPage(MorePage.SUBTITLE) }
            }

            SettingsGroup {
                navRow(SIcon.Grid, tr("Default view and sort", "ডিফল্ট ভিউ ও ক্রম"), viewName) { onOpenPage(MorePage.VIEW) }
                navRow(SIcon.Eye, tr("Preview", "প্রিভিউ")) { onOpenPage(MorePage.PREVIEW) }
                navRow(SIcon.Lock, tr("Security", "নিরাপত্তা"), tr("PIN, vault and screen protection", "PIN, ভল্ট ও স্ক্রিন সুরক্ষা")) { onOpenPage(MorePage.SECURITY) }
            }

            DiagnosticsCard()

            SettingsGroup {
                row(
                    SIcon.Info,
                    "Unlim Cloud (Unofficial)",
                    (if (version.isNotEmpty()) tr("Version $version", "সংস্করণ $version") + " · " else "") +
                        tr("Powered by Telegram's TDLib", "Telegram-এর TDLib দিয়ে চলে")
                )
                navRow(SIcon.LogOut, tr("Log out", "লগআউট")) { confirmLogout = true }
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    if (confirmLogout) {
        GlassAlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(tr("Log out?", "লগআউট করবেন?")) },
            text = { Text(tr("Your Telegram session on this device will end. Files will not be deleted.", "এই ডিভাইস থেকে আপনার Telegram সেশন বন্ধ হবে। ফাইল মুছবে না।")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    Security.paused = false
                    VaultSkip.clear(context)
                    TdManager.logout()
                }) { Text(tr("Log out", "লগআউট")) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }
}

/** সাব-পেজ: আগের কার্ডগুলো আগের মতোই, শুধু আলাদা স্ক্রিনে (উপরে গোল ব্যাক বাটন) */
@Composable
private fun MorePageScreen(page: MorePage, onBack: () -> Unit) {
    var confirmCreds by remember { mutableStateOf(false) }
    val account by TdManager.accountName.collectAsState()
    BackHandler(onBack = onBack)

    val title = when (page) {
        MorePage.ACCOUNT -> tr("Account", "অ্যাকাউন্ট")
        MorePage.LANGUAGE -> tr("Language", "ভাষা")
        MorePage.STYLE -> tr("Theme and style", "থিম ও স্টাইল")
        MorePage.VIEW -> tr("Default view and sort", "ডিফল্ট ভিউ ও ক্রম")
        MorePage.SECURITY -> tr("Security", "নিরাপত্তা")
        MorePage.TRANSFER_SET -> tr("Transfer settings", "ট্রান্সফার সেটিং")
        MorePage.STORAGE -> tr("Storage and cache", "স্টোরেজ ও ক্যাশ")
        MorePage.PREVIEW -> tr("Preview", "প্রিভিউ")
        MorePage.PLAYER -> tr("Video player", "ভিডিও প্লেয়ার")
        MorePage.SUBTITLE -> tr("Subtitles", "সাবটাইটেল")
        MorePage.AUTO_UPLOAD -> tr("Auto upload", "অটো আপলোড")
    }

    BlurHeader(header = { SettingsTopBar(title, onBack) }) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = LocalTopInset.current, bottom = LocalNavInset.current)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (page) {
                MorePage.ACCOUNT -> {
                    GlassCard {
                        SectionHeader(if (account.isBlank()) tr("Telegram account", "Telegram অ্যাকাউন্ট") else account)
                        Text(
                            tr("Your files are stored in your Telegram \"Saved Messages\".", "আপনার ফাইল আপনার Telegram \"Saved Messages\"-এ সংরক্ষিত হয়।"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!TdManager.hasEmbeddedCredentials) {
                        GlassCard {
                            SectionHeader("Telegram API")
                            GlassButton(onClick = { confirmCreds = true }) { Text(tr("Change api_id / api_hash", "api_id / api_hash বদলান")) }
                        }
                    }
                }
                MorePage.LANGUAGE -> LanguageCard()
                MorePage.STYLE -> StyleCard()
                MorePage.VIEW -> DefaultViewCard()
                MorePage.SECURITY -> SecurityCard()
                MorePage.TRANSFER_SET -> TransferSettingsCard()
                MorePage.STORAGE -> StorageCacheCard()
                MorePage.PREVIEW -> PreviewSettingsCard()
                MorePage.PLAYER -> PlayerSettingsCard()
                MorePage.SUBTITLE -> SubtitleSettingsCard()
                MorePage.AUTO_UPLOAD -> AutoUploadSettingsCard()
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (confirmCreds) {
        GlassAlertDialog(
            onDismissRequest = { confirmCreds = false },
            title = { Text(tr("Change API credentials?", "API credentials বদলাবেন?")) },
            text = { Text(tr("The app will ask for a new api_id and api_hash, and you may need to log in again.", "অ্যাপ নতুন api_id ও api_hash চাইবে এবং আপনাকে আবার লগইন করতে হতে পারে।")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmCreds = false
                    TdManager.resetCredentials()
                }) { Text(tr("Change", "বদলান")) }
            },
            dismissButton = { TextButton(onClick = { confirmCreds = false }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }
}

@Composable
private fun DefaultViewCard() {
    val columns by TdManager.viewColumns.collectAsState()
    val sort by TdManager.sortMode.collectAsState()
    GlassCard {
        SectionHeader(tr("Default view", "ডিফল্ট ভিউ"))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(0 to tr("List", "তালিকা"), 2 to tr("Grid 2", "গ্রিড ২"), 3 to tr("Grid 3", "গ্রিড ৩"), 4 to tr("Grid 4", "গ্রিড ৪"), 5 to tr("Grid 5", "গ্রিড ৫")).forEach { (n, label) ->
                GlassChip(
                    selected = columns == n,
                    onClick = { TdManager.setViewColumns(n) },
                    label = { Text(label) }
                )
            }
        }
        SectionHeader(tr("Default sort", "ডিফল্ট ক্রম"))
        SortMode.values().forEach { m ->
            Row(
                Modifier.fillMaxWidth().clickable { TdManager.setSort(m) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = sort == m, onClick = { TdManager.setSort(m) })
                Text(m.label, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

// ============================================================ ডিজাইন ও ব্যাকগ্রাউন্ড

@Composable
internal fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    shown: String,
    onChange: (Float) -> Unit
) {
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(shown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

// ============================================================ ডায়াগনস্টিক (ক্র্যাশ লগ)

@Composable
private fun DiagnosticsCard() {
    val context = LocalContext.current
    var hasLog by remember { mutableStateOf(CrashLogger.hasLog(context)) }
    if (!hasLog) return

    GlassCard {
        SectionHeader(tr("Problem log", "সমস্যার লগ"))
        Text(
            tr("The app crashed earlier. Sharing the log helps find the problem.", "অ্যাপ আগে ক্র্যাশ করেছিল। লগটি শেয়ার করলে সমস্যা খুঁজে বের করা সহজ হয়।"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(onClick = {
                try {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context, context.packageName + ".fileprovider", CrashLogger.file(context)
                    )
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(android.content.Intent.createChooser(send, tr("Share log", "লগ শেয়ার করুন")))
                } catch (e: Exception) {
                    TdManager.message.value = tr("Could not share the log", "লগ শেয়ার করা যায়নি")
                }
            }) { Text(tr("Share", "শেয়ার")) }
            GlassButton(onClick = {
                CrashLogger.clear(context)
                hasLog = false
            }) { Text(tr("Delete", "মুছুন")) }
        }
    }
}

@Composable
private fun LanguageCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    GlassCard {
        SectionHeader(tr("Language", "ভাষা"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("en" to "English", "bn" to "বাংলা").forEach { (code, label) ->
                GlassChip(
                    selected = Lang.code == code,
                    onClick = { Lang.set(context, code) },
                    label = { Text(label) }
                )
            }
        }
    }
}
