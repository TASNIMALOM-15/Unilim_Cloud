package com.unofficial.unlimcloud

import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.CompositionLocalProvider
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import java.io.File

private const val TAB_HOME = 0
private const val TAB_DRIVE = 1
private const val TAB_CHANNELS = 2
private const val TAB_MORE = 3

internal fun launchFileAction(ctx: Context, a: FileAction) {
    try {
        val file = File(a.path)
        if (!file.exists()) {
            TdManager.message.value = tr("File not found, please try again", "ফাইলটি পাওয়া যায়নি, আবার চেষ্টা করুন")
            return
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        val ext = a.name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"

        val base = if (a.share) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, mime) }
        }
        base.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        base.clipData = ClipData.newRawUri(a.name, uri)

        val chooser = Intent.createChooser(base, if (a.share) tr("Share", "শেয়ার করুন") else tr("Open", "খুলুন"))
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(chooser)
    } catch (e: ActivityNotFoundException) {
        TdManager.message.value = tr("No app can open this file", "এই ফাইল খোলার মতো কোনো অ্যাপ নেই")
    } catch (e: Exception) {
        TdManager.message.value = tr("Could not open file: ${e.message}", "ফাইল খোলা যায়নি: ${e.message}")
    }
}

// ============================================================ নিচের ৪ ট্যাবের কাঠামো

@Composable
fun MainShell(onPick: (String) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(TAB_HOME) }
    var openFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var homeCat by rememberSaveable { mutableStateOf<String?>(null) }
    var showPhone by rememberSaveable { mutableStateOf(false) }
    var showTransfers by rememberSaveable { mutableStateOf(false) }
    var autoScreen by rememberSaveable { mutableIntStateOf(0) }   // 0 = নেই, 1 = Non Uploaded, 2 = Uploaded (মোছার জন্য)
    var openChat by rememberSaveable { mutableStateOf(0L) }

    val transfers by TdManager.transfers.collectAsState()
    val failedUp by TdManager.failedUploads.collectAsState()
    val failedDown by TdManager.failedDownloads.collectAsState()
    val message by TdManager.message.collectAsState()
    val pending by TdManager.pendingAction.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    // অ্যাপ সামনে থাকলেই ফাইল খোলা/শেয়ার করা যায় (ব্যাকগ্রাউন্ড থেকে অ্যাক্টিভিটি শুরু নিষিদ্ধ)
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumed = true
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                resumed = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(pending, resumed, Security.locked) {
        val a = pending
        if (a != null && resumed && !Security.locked) {
            TdManager.pendingAction.value = null
            launchFileAction(context, a)
        }
    }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            TdManager.message.value = null
        }
    }

    val driveReq by DriveNav.openReq.collectAsState()
    LaunchedEffect(driveReq) { if (driveReq > 0) { tab = TAB_DRIVE; openFolder = null } }
    // অন্য অ্যাপ থেকে ফাইল এলে Drive খুলে ফোল্ডার বাছাই করা হয়
    val incoming by ShareInbox.pending.collectAsState()
    LaunchedEffect(incoming) {
        if (incoming.isNotEmpty()) {
            tab = TAB_DRIVE; openFolder = null; showTransfers = false
            DriveNav.mode.value = DriveNav.NORMAL
        }
    }
    BackHandler(enabled = tab == TAB_HOME && homeCat != null) { homeCat = null }
    BackHandler(enabled = tab == TAB_CHANNELS && openChat != 0L) { openChat = 0L }
    BackHandler(enabled = tab == TAB_MORE && showTransfers) { showTransfers = false }
    BackHandler(enabled = tab == TAB_DRIVE && openFolder != null) { openFolder = null; Security.vaultOpen = false }

    val hasFailed = failedUp.isNotEmpty() || failedDown.isNotEmpty()
    val hasActivity = transfers.isNotEmpty() || hasFailed

    val nodes = remember { newBlurNodes() }
    var contentPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    // নিচে স্ক্রল করলে বার নেমে লুকায়, উপরে স্ক্রল করলে ফিরে আসে
    var barVisible by remember { mutableStateOf(true) }
    val barProgress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (barVisible) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(260),
        label = "navHide"
    )
    val scrollConn = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (available.y < -6f) barVisible = false
                else if (available.y > 6f) barVisible = true
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    LaunchedEffect(tab, homeCat, openChat, showTransfers, showPhone) { barVisible = true }

    Scaffold(containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (!(tab == TAB_CHANNELS && openChat != 0L) && !(tab == TAB_HOME && homeCat == Cat.PHOTOS.name)) Box(
                Modifier.graphicsLayer {
                    translationY = size.height * (1f - barProgress)
                    alpha = barProgress
                }
            ) { GlassBottomBar(
                nodes = nodes,
                contentOrigin = { contentPos },
                selected = tab,
                onSelect = { i ->
                    if (i == TAB_DRIVE && tab == TAB_DRIVE) openFolder = null
                    if (i == TAB_HOME && tab == TAB_HOME) { homeCat = null; showPhone = false; autoScreen = 0 }
                    if (i == TAB_MORE && tab == TAB_MORE) showTransfers = false
                    if (i == TAB_CHANNELS && tab == TAB_CHANNELS) openChat = 0L
                    tab = i
                    Security.vaultOpen = false
                },
                items = listOf(
                    NavEntry("Home") { LucideIcon(Lucide.LayoutGrid) },
                    NavEntry("Drive") { LucideIcon(Lucide.Cloud) },
                    NavEntry("Channels") { LucideIcon(Lucide.MessageSquare) },
                    NavEntry("More") {
                        BadgedBox(badge = {
                            if (hasActivity) {
                                Badge(
                                    containerColor = if (hasFailed) Color(0xFFD32F2F) else MaterialTheme.colorScheme.primary
                                )
                            }
                        }) { LucideIcon(Lucide.Menu) }
                    },
                )
            ) }
        }
    ) { padding ->
        // কনটেন্ট বারের নিচ পর্যন্ত যায়; ফাঁকা জায়গা প্রতিটি তালিকা নিজে রাখে
        val adsReady by Ads.ready.collectAsState()
        val adLoaded by Ads.bannerLoaded.collectAsState()
        val showAd = adsReady && tab != TAB_CHANNELS && !(tab == TAB_HOME && homeCat == Cat.PHOTOS.name)
        CompositionLocalProvider(LocalNavInset provides padding.calculateBottomPadding() + (if (showAd && adLoaded) Ads.BANNER_HEIGHT else 0.dp)) {
        Box(
            Modifier.fillMaxSize()
                .onGloballyPositioned { contentPos = it.positionInRoot() }
                .nestedScroll(scrollConn)
                .blurSource(nodes)
        ) {
            when (tab) {
                TAB_HOME -> {
                    val c = homeCat?.let { n -> Cat.entries.firstOrNull { it.name == n } }
                    val nc = homeCat?.takeIf { it.startsWith("n:") }?.let { n -> Cat.entries.firstOrNull { "n:" + it.name == n } }
                    if (nc != null) NormalCategoryScreen(nc, onBack = { homeCat = null })
                    else if (c != null) CategoryScreen(c, onBack = { homeCat = null })
                    else if (autoScreen != 0) AutoUploadReview(autoScreen, onExit = { autoScreen = 0 })
                    else if (showPhone) PhoneBrowser(onExit = { showPhone = false })
                    else HomeScreen(
                        onOpenPhone = { showPhone = true },
                        onOpenCat = { homeCat = it.name },
                        onOpenNormalCat = { homeCat = "n:" + it.name },
                        onOpenDrive = { DriveNav.open(DriveNav.ENC) },
                        onOpenTransfers = { tab = TAB_MORE; showTransfers = true },
                        onOpenNonUploaded = { autoScreen = 1 },
                        onOpenUploaded = { autoScreen = 2 }
                    )
                }
                TAB_DRIVE -> DriveTab(
                    openFolder = openFolder,
                    setFolder = { openFolder = it; if (it == null) Security.vaultOpen = false },
                    onHome = { tab = TAB_HOME },
                    onPick = onPick,
                    onOpenTransfers = { tab = TAB_MORE; showTransfers = true }
                )
                TAB_CHANNELS -> ChannelsScreen(openChat, onOpen = { openChat = it }, onBack = { openChat = 0L })
                else -> if (showTransfers) DownloadsScreen() else MenuScreen(onOpenTransfers = { showTransfers = true }, onBack = { tab = TAB_HOME })
            }
            if (showAd) AdBanner(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = padding.calculateBottomPadding() * barProgress))
            // চ্যানেলের ইনলাইন ভিডিও স্ক্রল/ব্যাক করলেও এখানে চলতে থাকে
            MiniPlayerOverlay(
                Modifier.align(androidx.compose.ui.Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = padding.calculateBottomPadding() + 12.dp)
            )
        }
        }
    }
}

// ============================================================ Drive ট্যাব: Normal / Encrypted

@Composable
private fun DriveTab(
    openFolder: String?,
    setFolder: (String?) -> Unit,
    onHome: () -> Unit,
    onPick: (String) -> Unit,
    onOpenTransfers: () -> Unit
) {
    val mode by DriveNav.mode.collectAsState()
    val shared by ShareInbox.pending.collectAsState()
    val vaultState by EncVault.state.collectAsState()
    val inFolder = mode == DriveNav.NORMAL && openFolder != null
    val vaultFiles = mode == DriveNav.ENC && vaultState == VState.Unlocked
    // ফোল্ডার তালিকা ও আনলক করা ভল্ট নিজের হেডারে টাইটেলের নিচে সাব-ট্যাব দেখায়
    val outerHeader = mode == DriveNav.ENC && !vaultFiles
    Column(Modifier.fillMaxSize()) {
        if (outerHeader) Column(Modifier.statusBarsPadding()) {
            GlassTopBar(title = { Text(tr("Drive", "ড্রাইভ")) })
            DriveSubTabs()
        }
        val navInset = LocalNavInset.current
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .then(if (inFolder) Modifier.statusBarsPadding() else Modifier)
        ) {
          CompositionLocalProvider(LocalNavInset provides if (shared.isEmpty()) navInset else 0.dp) {
            if (mode == DriveNav.ENC) {
                EncryptedVaultScreen(onBack = onHome, onPick = onPick, onOpenTransfers = onOpenTransfers)
            } else when {
                openFolder == null -> {
                    BackHandler { onHome() }
                    FoldersScreen(onOpen = { setFolder(it) }, onOpenTransfers = onOpenTransfers)
                }
                openFolder == VAULT_FOLDER && !Security.vaultOpen -> VaultGate(onBack = { setFolder(null) })
                else -> FileBrowser(
                    folder = openFolder,
                    title = when (openFolder) {
                        VAULT_FOLDER -> tr("Hidden vault", "লুকানো ভল্ট")
                        "" -> tr("Files without a folder", "ফোল্ডারহীন ফাইল")
                        else -> openFolder
                    },
                    onBack = { setFolder(null) },
                    onPick = onPick,
                    onOpenTransfers = onOpenTransfers
                )
            }
          }
        }
        if (shared.isNotEmpty()) {
            val canUpload = if (mode == DriveNav.ENC) vaultFiles
                else openFolder != VAULT_FOLDER || Security.vaultOpen
            ShareUploadBar(shared, canUpload, if (mode == DriveNav.ENC) EncVault.TARGET else openFolder ?: "")
        }
    }
}

@Composable
fun DriveSubTabs() {
    val mode by DriveNav.mode.collectAsState()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
    ) {
        GlassChip(selected = mode == DriveNav.NORMAL, onClick = { DriveNav.mode.value = DriveNav.NORMAL },
            label = { IconLabel(Lucide.Cloud, tr("Normal", "সাধারণ"), iconSize = 16.dp) })
        GlassChip(selected = mode == DriveNav.ENC, onClick = { DriveNav.mode.value = DriveNav.ENC },
            label = { IconLabel(Lucide.ShieldCheck, tr("Encrypted", "এনক্রিপ্টেড"), iconSize = 16.dp) })
    }
}

// ============================================================ ফাইল ব্রাউজার (Gallery ও ফোল্ডারের ভেতর)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FileBrowser(
    folder: String?,                 // null = সব ফাইল (Gallery); নাম = সেই ফোল্ডার; "" = ফোল্ডারহীন
    title: String,
    onBack: (() -> Unit)?,
    onPick: (String) -> Unit,
    onOpenTransfers: () -> Unit
) {
    val files by TdManager.files.collectAsState()
    val loading by TdManager.loading.collectAsState()
    val hasMore by TdManager.hasMore.collectAsState()
    val filter by TdManager.currentFilter.collectAsState()
    val columns by TdManager.viewColumns.collectAsState()
    val sort by TdManager.sortMode.collectAsState()

    var viewMenuOpen by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var queryText by remember { mutableStateOf("") }
    var selection by remember { mutableStateOf(setOf<Long>()) }
    var selected by remember { mutableStateOf<CloudFile?>(null) }
    var details by remember { mutableStateOf<CloudFile?>(null) }
    var toDelete by remember { mutableStateOf<List<CloudFile>>(emptyList()) }
    var moveTargets by remember { mutableStateOf<List<CloudFile>>(emptyList()) }
    val focus = remember { FocusRequester() }

    // ফোল্ডার দেখতে সব ফাইল লাগে; বেরিয়ে গেলে খোঁজার শব্দও মুছে ফেলা হয়
    DisposableEffect(folder) {
        if (folder != null) TdManager.setNeedAll(true)
        onDispose {
            if (folder != null) TdManager.setNeedAll(false)
            TdManager.setQuery("")
        }
    }
    LaunchedEffect(queryText) {
        delay(350)
        TdManager.setQuery(queryText.trim())
    }
    LaunchedEffect(searching) { if (searching) runCatching { focus.requestFocus() } }

    val visible = remember(files, sort, queryText, filter, folder) {
        var list = when (filter) {
            Filter.ALL -> files
            Filter.DOCS -> files.filter { it.kind == Kind.DOC }
            Filter.MEDIA -> files.filter { it.kind == Kind.MEDIA }
            Filter.AUDIO -> files.filter { it.kind == Kind.AUDIO }
        }
        list = if (folder != null) list.filter { it.folder == folder }
            else list.filter { it.folder != VAULT_FOLDER }
        val q = queryText.trim()
        if (q.isNotEmpty()) list = list.filter { it.name.contains(q, ignoreCase = true) }
        TdManager.applySort(list, sort)
    }
    val inSelection = selection.isNotEmpty()
    val selectedFiles = visible.filter { it.messageId in selection }
    val toggle: (Long) -> Unit = { id -> selection = if (id in selection) selection - id else selection + id }

    BackHandler(enabled = inSelection || searching) {
        if (inSelection) {
            selection = emptySet()
        } else {
            searching = false
            queryText = ""
        }
    }

    val collapse = rememberCollapseState(consume = true)
    Scaffold(containerColor = Color.Transparent, 
        floatingActionButton = {
            if (!inSelection && ShareInbox.pending.collectAsState().value.isEmpty()) {
                GlassFab(onClick = { onPick(folder ?: "") }) {
                    LucideIcon(Lucide.Plus, tr("Upload", "আপলোড"))
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().nestedScroll(collapse.connection)) {
            // স্ক্রল-ডাউনে টাইটেল-বার উঠে মিলিয়ে যায়; ফিল্টার-চিপ উপরে উঠে থেকে যায়
            CollapsingHeader(collapse, Modifier.fillMaxWidth(), header = {
            if (inSelection) {
                GlassTopBar(
                    title = { Text(tr("${selectedFiles.size} selected", "${selectedFiles.size}টি")) },
                    navigationIcon = {
                        IconButton(onClick = { selection = emptySet() }) {
                            LucideIcon(Lucide.X, tr("Clear selection", "নির্বাচন বাতিল"))
                        }
                    },
                    actions = {
                        TextButton(onClick = { selection = visible.map { it.messageId }.toSet() }) { Text(tr("All", "সব")) }
                        IconButton(onClick = {
                            selectedFiles.forEach { TdManager.download(it) }
                            selection = emptySet()
                        }) { LucideIcon(Lucide.Download, tr("Download", "ডাউনলোড")) }
                        IconButton(onClick = { moveTargets = selectedFiles }) { LucideIcon(Lucide.Folder, tr("Move to folder", "ফোল্ডারে সরান")) }
                        IconButton(onClick = { toDelete = selectedFiles }) {
                            LucideIcon(Lucide.Trash, tr("Delete", "মুছুন"))
                        }
                    }
                )
            } else {
                if (searching) PillSearchBar(queryText, { queryText = it }, tr("Search file names", "ফাইলের নাম খুঁজুন"), { searching = false; queryText = "" }, focus) else GlassTopBar(
                    title = {
                        if (searching) {
                            TextField(
                                value = queryText,
                                onValueChange = { queryText = it },
                                placeholder = { Text(tr("Search file names", "ফাইলের নাম খুঁজুন")) },
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                modifier = Modifier.fillMaxWidth().focusRequester(focus)
                            )
                        } else {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                LucideIcon(Lucide.ArrowLeft, tr("Back", "পিছনে"))
                            }
                        }
                    },
                    actions = {
                        if (searching) {
                            IconButton(onClick = {
                                searching = false
                                queryText = ""
                            }) { LucideIcon(Lucide.X, tr("Close search", "খোঁজা বন্ধ")) }
                        } else {
                            IconButton(onClick = { searching = true }) {
                                LucideIcon(Lucide.Search, tr("Search", "খুঁজুন"))
                            }
                        }
                        TransferStatusIcon(onClick = onOpenTransfers)
                    }
                )
            }
            }, pinned = {
            // ফিল্টার-চিপ এবং তার পরে গ্রিড/ক্রম আইকন
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        Filter.ALL to tr("All", "সব"),
                        Filter.DOCS to tr("Documents", "ডকুমেন্ট"),
                        Filter.MEDIA to tr("Photos/Videos", "ছবি/ভিডিও"),
                        Filter.AUDIO to tr("Audio", "অডিও")
                    ).forEach { (f, label) ->
                        GlassChip(
                            selected = filter == f,
                            onClick = { TdManager.setFilter(f) },
                            label = { Text(label) }
                        )
                    }
                }
                Box {
                    IconButton(onClick = { viewMenuOpen = true }) { GridIcon(columns != 0) }
                    GlassMenu(expanded = viewMenuOpen, onDismissRequest = { viewMenuOpen = false }) {
                        Text(
                            tr("View", "ভিউ"),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        listOf(
                            0 to tr("List", "তালিকা"),
                            2 to tr("Grid: 2 per row", "গ্রিড: প্রতি লাইনে ২টি"),
                            3 to tr("Grid: 3 per row", "গ্রিড: প্রতি লাইনে ৩টি"),
                            4 to tr("Grid: 4 per row", "গ্রিড: প্রতি লাইনে ৪টি"),
                            5 to tr("Grid: 5 per row", "গ্রিড: প্রতি লাইনে ৫টি")
                        ).forEach { (n, label) ->
                            GlassMenuItem(
                                leadingIcon = { MenuCheck(columns == n) },
                                text = { Text(label) },
                                onClick = {
                                    viewMenuOpen = false
                                    TdManager.setViewColumns(n)
                                }
                            )
                        }
                        HorizontalDivider()
                        Text(
                            tr("Sort", "ক্রম"),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        SortMode.values().forEach { mode ->
                            GlassMenuItem(
                                leadingIcon = { MenuCheck(sort == mode) },
                                text = { Text(mode.label) },
                                onClick = {
                                    viewMenuOpen = false
                                    TdManager.setSort(mode)
                                }
                            )
                        }
                    }
                }
            }
            })

            // নিচে টানলে রিফ্রেশ
            PullRefreshBox(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onRefresh = { TdManager.reload() }
            ) {
                if (loading && files.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else if (visible.isEmpty() && !hasMore) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            when {
                                files.isEmpty() -> tr("No files yet. Tap + to upload.", "কোনো ফাইল নেই। + চেপে আপলোড করুন।")
                                queryText.isBlank() -> tr("No files here.", "এখানে কোনো ফাইল নেই।")
                                else -> tr("Nothing found for \"${queryText.trim()}\".", "\"${queryText.trim()}\" নামে কিছু পাওয়া যায়নি।")
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else if (columns == 0) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(visible, key = { it.messageId }) { f ->
                            FileRow(
                                f = f,
                                isSelected = f.messageId in selection,
                                inSelection = inSelection,
                                onClick = { if (inSelection) toggle(f.messageId) else selected = f },
                                onLongClick = { toggle(f.messageId) }
                            )
                            HorizontalDivider()
                        }
                        if (hasMore) {
                            item(key = "more") {
                                LaunchedEffect(files.size) { TdManager.loadMore() }
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        gridItems(visible, key = { it.messageId }) { f ->
                            GridCell(
                                f = f,
                                columns = columns,
                                isSelected = f.messageId in selection,
                                onClick = { if (inSelection) toggle(f.messageId) else selected = f },
                                onLongClick = { toggle(f.messageId) }
                            )
                        }
                        if (hasMore) {
                            item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                                LaunchedEffect(files.size) { TdManager.loadMore() }
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- একটি ফাইলের অ্যাকশন
    selected?.let { f ->
        GlassAlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Thumb(f, Modifier.fillMaxWidth().aspectRatio(1.8f), corner = 12.dp)
                    Spacer(Modifier.height(8.dp))
                    Text("${formatSize(f.size)} • ${formatDate(f.date)}", style = MaterialTheme.typography.bodyMedium)
                    if (f.folder.isNotEmpty()) {
                        Text(tr("Folder: ${f.folder}", "ফোল্ডার: ${f.folder}"), style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (f.isVideo()) {
                        val playCtx = LocalContext.current
                        ActionButton(tr("Play (instant)", "প্লে করুন (ইনস্ট্যান্ট)"), icon = Lucide.Play) {
                            launchPlayer(playCtx, f, visible.filter { it.isVideo() && !it.enc })
                            selected = null
                        }
                    }
                    ActionButton(tr("ℹ Details and preview", "ℹ বিস্তারিত ও প্রিভিউ")) {
                        details = f
                        selected = null
                    }
                    val openCtx = LocalContext.current
                    ActionButton(tr("Open", "খুলুন")) {
                        if (f.isPhoto()) launchPhotoViewer(openCtx, f, visible.filter { it.isPhoto() })
                        else TdManager.download(f, DownloadAction.OPEN)
                        selected = null
                    }
                    ActionButton(tr("Share", "শেয়ার করুন")) {
                        TdManager.download(f, DownloadAction.SHARE)
                        selected = null
                    }
                    ActionButton(tr("Save to Downloads", "Downloads-এ সংরক্ষণ")) {
                        TdManager.download(f, DownloadAction.SAVE)
                        selected = null
                    }
                    ActionButton(tr("Move to folder", "ফোল্ডারে সরান")) {
                        moveTargets = listOf(f)
                        selected = null
                    }
                    ActionButton(tr("Delete", "মুছুন"), danger = true) {
                        toDelete = listOf(f)
                        selected = null
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text(tr("Close", "বন্ধ")) } }
        )
    }

    details?.let { FileDetailsDialog(it) { details = null } }

    if (moveTargets.isNotEmpty()) {
        MoveDialog(
            targets = moveTargets,
            onDismiss = {
                moveTargets = emptyList()
                selection = emptySet()
            }
        )
    }

    if (toDelete.isNotEmpty()) {
        val list = toDelete
        GlassAlertDialog(
            onDismissRequest = { toDelete = emptyList() },
            title = { Text(if (list.size == 1) tr("Delete file?", "ফাইল মুছবেন?") else tr("Delete ${list.size} files?", "${list.size}টি ফাইল মুছবেন?")) },
            text = {
                Text(
                    (if (list.size == 1) "\"${list[0].name}\"" else tr("The selected files", "নির্বাচিত ফাইলগুলো")) +
                        tr(" will also be deleted from Telegram Saved Messages.", " Telegram-এর Saved Messages থেকেও মুছে যাবে।")
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    TdManager.deleteMany(list)
                    toDelete = emptyList()
                    selection = emptySet()
                }) { Text(tr("Delete", "মুছুন")) }
            },
            dismissButton = { TextButton(onClick = { toDelete = emptyList() }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }
}

// ============================================================ ফোল্ডারে সরানোর ডায়ালগ

@Composable
private fun MoveDialog(targets: List<CloudFile>, onDismiss: () -> Unit) {
    val all by TdManager.files.collectAsState()
    val custom by TdManager.customFolders.collectAsState()
    val names = remember(all, custom) { TdManager.folderNames(all, custom) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (targets.size == 1) tr("Move to folder", "ফোল্ডারে সরান") else tr("Move ${targets.size} files", "${targets.size}টি ফাইল সরান")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (creating) {
                    OutlinedTextField(colors = glassFieldColors(), 
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text(tr("New folder name", "নতুন ফোল্ডারের নাম")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    ActionButton(tr("New folder", "নতুন ফোল্ডার"), icon = Lucide.FolderPlus) { creating = true }
                    ActionButton(tr("No folder", "ফোল্ডার ছাড়া")) {
                        TdManager.moveToFolder(targets, "")
                        onDismiss()
                    }
                    ActionButton(tr("Hide in vault", "ভল্টে লুকান"), icon = Lucide.Lock) {
                        TdManager.moveToFolder(targets, VAULT_FOLDER)
                        onDismiss()
                    }
                    names.forEach { n ->
                        ActionButton("$FOLDER_MARK $n") {
                            TdManager.moveToFolder(targets, n)
                            onDismiss()
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) {
                TextButton(onClick = {
                    val n = TdManager.createFolder(newName)
                    if (n != null) {
                        TdManager.moveToFolder(targets, n)
                        onDismiss()
                    }
                }) { Text(tr("Create and move", "তৈরি ও সরান")) }
            }
        },
        dismissButton = {
            TextButton(onClick = { if (creating) creating = false else onDismiss() }) {
                Text(if (creating) tr("Back", "পিছনে") else tr("Cancel", "বাতিল"))
            }
        }
    )
}

// ============================================================ ছোট UI অংশ

@Composable
internal fun ActionButton(label: String, danger: Boolean = false, icon: Array<String>? = null, onClick: () -> Unit) {
    val c = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        if (icon != null) {
            IconLabel(icon, label, modifier = Modifier.fillMaxWidth(), color = c)
        } else {
            Text(label, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start, color = c)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    f: CloudFile,
    isSelected: Boolean,
    inSelection: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var touching by remember { mutableStateOf(false) }
    Row(
        Modifier
            .onTouching { touching = it }
            .fillMaxWidth()
            .background(if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (inSelection) {
            Checkbox(checked = isSelected, onCheckedChange = null)
            Spacer(Modifier.width(12.dp))
        }
        PreviewThumb(f, touching, Modifier.size(56.dp), corner = 8.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(
                "${formatSize(f.size)} • ${formatDate(f.date)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridCell(
    f: CloudFile,
    columns: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var touching by remember { mutableStateOf(false) }
    Box(
        Modifier
            .onTouching { touching = it }
            .aspectRatio(1f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        PreviewThumb(f, touching, Modifier.fillMaxSize(), corner = 4.dp)
        // কম কলামে নাম দেখানো হয়; বেশি কলামে জায়গা কম, তাই শুধু থাম্বনেইল
        if (columns <= 3) {
            Text(
                f.name,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Color(0x99000000))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall
            )
        }
        if (isSelected) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)))
            LucideIcon(
                Lucide.Check,
                tint = Color.White,
                iconSize = 22.dp,
                strokeWidth = 3f,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
            )
        }
    }
}

/** ভিউ বদলের আইকন: গ্রিড হলে চার-ঘরের গ্রিড, তালিকা হলে লাইনের তালিকা। */
@Composable
internal fun GridIcon(isGrid: Boolean) {
    LucideIcon(if (isGrid) Lucide.LayoutGrid else Lucide.List, tint = MaterialTheme.colorScheme.onSurface)
}


// ধাপ ২+ এ পূর্ণ স্ক্রিন আসবে; আপাতত খালি জায়গা
@Composable
internal fun ComingSoon(title: String, hint: String) {
    Scaffold(containerColor = Color.Transparent, topBar = { GlassTopBar(title = { Text(title) }) }) { p ->
        Box(Modifier.padding(p).fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
