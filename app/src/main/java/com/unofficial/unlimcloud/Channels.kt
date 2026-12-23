package com.unofficial.unlimcloud

import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.drinkless.tdlib.TdApi
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

// ============================================================ মডেল

enum class ChatKind { CHANNEL, GROUP, PRIVATE, SAVED }

data class ChatItem(
    val id: Long,
    val title: String,
    val kind: ChatKind,
    val photoFileId: Int,
    val preview: String,
    val date: Int,
    val unread: Int,
    val muted: Boolean,
    val archived: Boolean = false
)

data class Folder(val id: String, val name: String, val chatIds: Set<Long>)

enum class MsgKind { TEXT, PHOTO, VIDEO, AUDIO, DOC, OTHER }

data class Msg(
    val id: Long,
    val date: Int,
    val outgoing: Boolean,
    val sender: String,
    val kind: MsgKind,
    val text: String,
    val fileId: Int,
    val thumbFileId: Int,
    val fileName: String,
    val size: Long,
    val duration: Int = 0,
    val replyTo: Long = 0,
    val reactions: List<Reaction> = emptyList(),
    val edited: Boolean = false,
    val w: Int = 0,
    val h: Int = 0,
    val album: Long = 0L,           // একই অ্যালবামের মেসেজের অভিন্ন আইডি
    val lpUrl: String = "",         // লিংক প্রিভিউ কার্ড
    val lpTitle: String = "",
    val lpDesc: String = "",
    val lpSite: String = "",
    val mini: ByteArray? = null,    // টেলিগ্রামের বিল্ট-ইন ক্ষুদ্র ঝাপসা ছবি (মেসেজের সাথেই আসে, তাৎক্ষণিক)
    val links: List<Triple<Int, Int, String>> = emptyList(),      // লেখার ভেতরের হাইপারলিংক (শুরু, শেষ, url)
    val buttons: List<List<Pair<String, String>>> = emptyList(),   // ইনলাইন URL বাটন (সারি → (লেখা, url))
    val views: Int = 0
)

data class Reaction(val emoji: String, val count: Int, val chosen: Boolean)

// ============================================================ ডেটা লেয়ার (সাধারণ, এনক্রিপ্ট নয়)

object ChannelsRepo {
    private val exec = Executors.newFixedThreadPool(4)
    private val chats = ConcurrentHashMap<Long, TdApi.Chat>()
    private val userNames = ConcurrentHashMap<Long, String>()
    private val requested = ConcurrentHashMap.newKeySet<Int>()
    private val trackedDownloads = ConcurrentHashMap.newKeySet<Int>()

    val globalResults = MutableStateFlow<List<ChatItem>>(emptyList())
    private val globalIds = ConcurrentHashMap.newKeySet<Long>()
    val manage = MutableStateFlow<Set<Long>>(emptySet())   // যেসব চ্যানেল/গ্রুপ আমি এডিট করতে পারি
    val owner = MutableStateFlow<Set<Long>>(emptySet())
    val postRights = MutableStateFlow<Set<Long>>(emptySet())   // যেসব চ্যানেলে আমি পোস্ট করতে পারি
    val chatList = MutableStateFlow<List<ChatItem>>(emptyList())
    val listLoading = MutableStateFlow(false)
    val messages = MutableStateFlow<List<Msg>>(emptyList())
    val msgLoading = MutableStateFlow(false)
    val hasOlder = MutableStateFlow(true)
    val paths = MutableStateFlow<Map<Int, String>>(emptyMap())      // ডাউনলোড হওয়া ফাইলের পাথ
    val progress = MutableStateFlow<Map<Int, Float>>(emptyMap())    // চলমান ডাউনলোডের অগ্রগতি

    // Shared media (ছবি/ভিডিও/ফাইল/লিংক)
    enum class SharedKind { PHOTO, VIDEO, FILE, AUDIO, LINK }
    val shared = MutableStateFlow<List<Msg>>(emptyList())
    val sharedLoading = MutableStateFlow(false)
    val sharedMore = MutableStateFlow(true)
    @Volatile private var sharedGen = 0
    @Volatile private var appCtx: android.content.Context? = null
    private val saveQueue = ConcurrentHashMap<Int, String>()   // fileId -> নাম (শুধু সেভ, খুলবে না)
    private val saveLeft = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile private var meId = 0L
    val pins = MutableStateFlow<Set<Long>>(emptySet())
    private var pinPrefs: android.content.SharedPreferences? = null

    fun initPins(ctx: android.content.Context) {
        if (pinPrefs != null) return
        appCtx = ctx.applicationContext
        val p = ctx.applicationContext.getSharedPreferences("unlim_channel_pins", android.content.Context.MODE_PRIVATE)
        pinPrefs = p
        pins.value = p.getStringSet("ids", emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()
        loadFolders(ctx)
        initLocks(ctx)
        val dp = ctx.applicationContext.getSharedPreferences("unlim_channel_drafts", android.content.Context.MODE_PRIVATE)
        draftPrefs = dp
        drafts.value = dp.all.mapNotNull { (k, v) -> if (k.startsWith("d") && v is String) k.drop(1).toLongOrNull()?.let { it to v } else null }.toMap()
    }

    // ---------------------------------------------------------- ড্রাফট
    val drafts = MutableStateFlow<Map<Long, String>>(emptyMap())
    private var draftPrefs: android.content.SharedPreferences? = null

    fun draftOf(id: Long): String = drafts.value[id] ?: ""

    fun setDraft(id: Long, text: String) {
        if (text.isBlank()) {
            if (id !in drafts.value) return
            drafts.update { it - id }; draftPrefs?.edit()?.remove("d$id")?.apply()
        } else {
            drafts.update { it + (id to text) }; draftPrefs?.edit()?.putString("d$id", text)?.apply()
        }
    }

    // ---------------------------------------------------------- কাস্টম ফোল্ডার (ডিভাইসে সংরক্ষিত)

    val folders = MutableStateFlow<List<Folder>>(emptyList())
    private var folderPrefs: android.content.SharedPreferences? = null

    // ---- টেলিগ্রামের সিঙ্ক করা চ্যাট ফোল্ডার (শুধু দেখা/নির্বাচন; এডিট টেলিগ্রামেই)
    val tgFolders = MutableStateFlow<List<Folder>>(emptyList())
    @Volatile private var tgInfos: List<Pair<Int, String>> = emptyList()

    private fun setTgInfos(arr: Array<TdApi.ChatFolderInfo>) {
        tgInfos = arr.map { i ->
            val n = fld(i, "name")
            val name = if (n is String) n else txt(fld(n, "text")).ifBlank { txt(n) }
            i.id to name
        }
        if (loaded) refreshTgFolders()
    }

    fun refreshTgFolders() {
        val infos = tgInfos
        exec.execute {
            val out = infos.map { (id, name) ->
                val list = TdApi.ChatListFolder().apply { chatFolderId = id }
                TdManager.callBlocking(TdApi.LoadChats().apply { chatList = list; limit = 200 }, 20_000L)
                val r = TdManager.callBlocking(TdApi.GetChats().apply { chatList = list; limit = 200 }) as? TdApi.Chats
                r?.chatIds?.forEach { cid ->
                    if (!chats.containsKey(cid)) (TdManager.callBlocking(TdApi.GetChat().apply { chatId = cid }) as? TdApi.Chat)?.let { chats[cid] = it }
                }
                Folder("tg:$id", name, r?.chatIds?.toSet() ?: emptySet())
            }
            tgFolders.value = out
            publish()
        }
    }

    private fun loadFolders(ctx: android.content.Context) {
        val p = ctx.applicationContext.getSharedPreferences("unlim_channel_folders", android.content.Context.MODE_PRIVATE)
        folderPrefs = p
        folders.value = try {
            val a = org.json.JSONArray(p.getString("json", "[]"))
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val ids = o.getJSONArray("c")
                Folder(o.getString("i"), o.getString("n"), (0 until ids.length()).map { ids.getLong(it) }.toSet())
            }
        } catch (_: Throwable) { emptyList() }
    }

    private fun saveFolders() {
        val a = org.json.JSONArray()
        folders.value.forEach { f ->
            a.put(org.json.JSONObject().put("i", f.id).put("n", f.name).put("c", org.json.JSONArray(f.chatIds.toList())))
        }
        folderPrefs?.edit()?.putString("json", a.toString())?.apply()
    }

    fun addFolder(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        folders.update { it + Folder(java.util.UUID.randomUUID().toString(), n, emptySet()) }
        saveFolders()
    }

    fun renameFolder(id: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        folders.update { l -> l.map { if (it.id == id) it.copy(name = n) else it } }
        saveFolders()
    }

    fun deleteFolder(id: String) {
        folders.update { l -> l.filter { it.id != id } }
        saveFolders()
    }

    fun toggleInFolder(folderId: String, chatId: Long) {
        folders.update { l -> l.map { f ->
            if (f.id != folderId) f else f.copy(chatIds = if (chatId in f.chatIds) f.chatIds - chatId else f.chatIds + chatId)
        } }
        saveFolders()
    }

    fun togglePin(id: Long) {
        val n = pins.value.let { if (id in it) it - id else it + id }
        pins.value = n
        pinPrefs?.edit()?.putStringSet("ids", n.map { it.toString() }.toSet())?.apply()
    }

    @Volatile private var openId = 0L
    @Volatile private var loaded = false

    fun chatById(id: Long): ChatItem? = chatList.value.firstOrNull { it.id == id } ?: lockedList.value.firstOrNull { it.id == id }

    // ---------------------------------------------------------- লক (শুধু এই অ্যাপে, সিঙ্ক নয়)
    val locked = MutableStateFlow<Set<Long>>(emptySet())
    val lockedList = MutableStateFlow<List<ChatItem>>(emptyList())
    private var lockPrefs: android.content.SharedPreferences? = null

    private fun initLocks(ctx: android.content.Context) {
        if (lockPrefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("unlim_channel_locks", android.content.Context.MODE_PRIVATE)
        lockPrefs = p
        locked.value = p.getStringSet("ids", emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()
        if (chats.isNotEmpty()) publish()
    }

    fun setLocked(ids: Collection<Long>, on: Boolean) {
        val n = if (on) locked.value + ids else locked.value - ids.toSet()
        locked.value = n
        lockPrefs?.edit()?.putStringSet("ids", n.map { it.toString() }.toSet())?.apply()
        publish()
    }

    fun setInFolder(folderId: String, ids: Collection<Long>, on: Boolean) {
        folders.update { l -> l.map { f -> if (f.id != folderId) f else f.copy(chatIds = if (on) f.chatIds + ids else f.chatIds - ids.toSet()) } }
        saveFolders()
    }

    // ---------------------------------------------------------- চ্যাট তালিকা

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        listLoading.value = true
        exec.execute {
            meId = (TdManager.callBlocking(TdApi.GetMe()) as? TdApi.User)?.id ?: 0L
            TdManager.callBlocking(TdApi.LoadChats().apply { chatList = TdApi.ChatListMain(); limit = 200 }, 40_000L)
            val r = TdManager.callBlocking(TdApi.GetChats().apply { chatList = TdApi.ChatListMain(); limit = 200 }) as? TdApi.Chats
            r?.chatIds?.forEach { id ->
                if (!chats.containsKey(id)) {
                    (TdManager.callBlocking(TdApi.GetChat().apply { chatId = id }) as? TdApi.Chat)?.let { chats[id] = it }
                }
            }
            publish()
            listLoading.value = false
            try {
                TdManager.callBlocking(TdApi.LoadChats().apply { chatList = TdApi.ChatListArchive(); limit = 100 }, 20_000L)
                (TdManager.callBlocking(TdApi.GetChats().apply { chatList = TdApi.ChatListArchive(); limit = 100 }) as? TdApi.Chats)?.chatIds?.forEach { id ->
                    if (!chats.containsKey(id)) (TdManager.callBlocking(TdApi.GetChat().apply { chatId = id }) as? TdApi.Chat)?.let { chats[id] = it }
                }
                publish()
            } catch (_: Throwable) {}
            refreshTgFolders()
        }
    }

    private fun kindOf(c: TdApi.Chat): ChatKind {
        val t = c.type
        return when {
            t is TdApi.ChatTypePrivate && meId != 0L && t.userId == meId -> ChatKind.SAVED
            t is TdApi.ChatTypeSupergroup && t.isChannel -> ChatKind.CHANNEL
            t is TdApi.ChatTypeSupergroup || t is TdApi.ChatTypeBasicGroup -> ChatKind.GROUP
            else -> ChatKind.PRIVATE
        }
    }

    private fun publish() {
        val list = chats.values
            .filter { !it.title.startsWith("🔐 Unlim Vault") }
            .filter { it.id !in globalIds || it.positions.any { p -> p.order != 0L } }   // গ্লোবাল সার্চে পাওয়া অজয়েন চ্যানেল মূল তালিকায় ঢুকবে না       // এনক্রিপ্টেড ভল্ট এখানে দেখাবে না
            .map { c ->
                ChatItem(
                    id = c.id,
                    title = if (kindOf(c) == ChatKind.SAVED) tr("Saved Messages", "সংরক্ষিত মেসেজ") else c.title,
                    kind = kindOf(c),
                    photoFileId = c.photo?.small?.id ?: 0,
                    preview = c.lastMessage?.let { previewOf(it.content) } ?: "",
                    date = c.lastMessage?.date ?: 0,
                    unread = c.unreadCount,
                    muted = c.notificationSettings?.muteFor?.let { it > 0 } ?: false,
                    archived = c.positions.any { p -> p.list is TdApi.ChatListArchive && p.order != 0L }
                )
            }
            .sortedByDescending { it.date }
        val lk = locked.value
        chatList.value = list.filter { it.id !in lk }
        lockedList.value = list.filter { it.id in lk }
    }

    internal fun previewOf(c: TdApi.MessageContent): String = when (c) {
        is TdApi.MessageText -> c.text.text
        is TdApi.MessagePhoto -> "📷 " + c.caption.text.ifBlank { "Photo" }
        is TdApi.MessageVideo -> "🎥 " + c.caption.text.ifBlank { "Video" }
        is TdApi.MessageAnimation -> "GIF"
        is TdApi.MessageAudio -> "🎵 " + c.audio.title.ifBlank { c.audio.fileName }
        is TdApi.MessageVoiceNote -> "🎤 Voice message"
        is TdApi.MessageDocument -> "📄 " + c.document.fileName
        is TdApi.MessageSticker -> c.sticker.emoji + " Sticker"
        else -> if (c.javaClass.simpleName == "MessageVideoNote") "🎥 Video message" else otherText(c).lineSequence().firstOrNull() ?: "Message"
    }

    /** TdManager.onUpdate থেকে ডাকা হয় (TDLib হ্যান্ডলার থ্রেড; ভারী কাজ exec-এ) */
    fun onUpdate(obj: TdApi.Object) {
        when (obj) {
            is TdApi.UpdateChatFolders -> setTgInfos(obj.chatFolders)
            is TdApi.UpdateNewChat -> { chats[obj.chat.id] = obj.chat; if (loaded) publish() }
            is TdApi.UpdateChatTitle -> chats[obj.chatId]?.let { it.title = obj.title; publish() }
            is TdApi.UpdateChatPhoto -> chats[obj.chatId]?.let { it.photo = obj.photo; publish() }
            is TdApi.UpdateChatLastMessage -> chats[obj.chatId]?.let { it.lastMessage = obj.lastMessage; publish() }
            is TdApi.UpdateChatPosition -> if (obj.position.list !is TdApi.ChatListFolder) chats[obj.chatId]?.let { c ->
                c.positions = (c.positions.filter { it.list.constructor != obj.position.list.constructor } + obj.position).toTypedArray(); publish()
            }
            is TdApi.UpdateChatReadInbox -> chats[obj.chatId]?.let { it.unreadCount = obj.unreadCount; publish() }
            is TdApi.UpdateMessageIsPinned -> if (obj.chatId == openId) loadPinned(obj.chatId)
            is TdApi.UpdateChatNotificationSettings -> chats[obj.chatId]?.let { it.notificationSettings = obj.notificationSettings; publish() }
            is TdApi.UpdateNewMessage -> if (obj.message.chatId == openId && !jumped.value) {
                val m = obj.message
                exec.execute { toMsg(m)?.let { x -> messages.update { old -> if (old.any { it.id == x.id }) old else (old + x).sortedBy { it.id } } } }
            }
            is TdApi.UpdateMessageSendSucceeded -> if (obj.message.chatId == openId) {
                val m = obj.message
                val old = obj.oldMessageId
                exec.execute {
                    toMsg(m)?.let { x -> messages.update { l -> (l.filter { it.id != old && it.id != x.id } + x).sortedBy { it.id } } }
                }
            }
            is TdApi.UpdateDeleteMessages -> if (obj.chatId == openId && obj.isPermanent) {
                val del = obj.messageIds.toSet()
                messages.update { l -> l.filter { it.id !in del } }
            }
            is TdApi.UpdateMessageContent -> if (obj.chatId == openId) {
                val id = obj.messageId
                val nc = obj.newContent
                messages.update { l -> l.map { if (it.id == id) it.copy(text = textOf(nc)) else it } }
            }
            is TdApi.UpdateMessageEdited -> if (obj.chatId == openId) {
                val id = obj.messageId
                messages.update { l -> l.map { if (it.id == id) it.copy(edited = true) else it } }
            }
            is TdApi.UpdateMessageInteractionInfo -> if (obj.chatId == openId) {
                val id = obj.messageId
                val rs = reactionsOf(obj.interactionInfo)
                messages.update { l -> l.map { if (it.id == id) it.copy(reactions = rs, views = viewsOf(obj.interactionInfo)) else it } }
            }
            is TdApi.UpdateFile -> onFile(obj.file)
            else -> {}
        }
    }

    // ---------------------------------------------------------- ফাইল (অবতার/থাম্বনেইল/ডাউনলোড)

    private fun onFile(f: TdApi.File) {
        if (f.local.isDownloadingCompleted && f.local.path.isNotEmpty()) {
            galleryQueue.remove(f.id)?.let { (nm, vid) -> val p = f.local.path; exec.execute { saveToGallery(p, nm, vid) } }
            saveQueue.remove(f.id)?.let { nm -> val p = f.local.path; exec.execute { saveToDownloads(p, nm) } }
            if (requested.contains(f.id) || trackedDownloads.contains(f.id)) paths.update { it + (f.id to f.local.path) }
            if (trackedDownloads.remove(f.id)) {
                progress.update { it - f.id }
                val name = f.local.path.substringAfterLast('/')
                TdManager.pendingAction.value = FileAction(f.local.path, name, false)
            }
        } else if (trackedDownloads.contains(f.id) && f.size > 0) {
            progress.update { it + (f.id to (f.local.downloadedSize.toFloat() / f.size).coerceIn(0f, 1f)) }
        }
    }

    // ---- থাম্বনেইল লোডার: সবচেয়ে নতুন অনুরোধ আগে (যা এখন পর্দায়), পর্দা ছাড়া হলে বাতিল, সামনের গুলো কম অগ্রাধিকারে আগাম
    private class SmallJob(val fileId: Int, val prio: Int, val seq: Long) : Comparable<SmallJob> {
        override fun compareTo(other: SmallJob): Int =
            if (prio != other.prio) other.prio.compareTo(prio) else other.seq.compareTo(seq)
    }
    private val smallQueue = java.util.concurrent.PriorityBlockingQueue<SmallJob>()
    private val smallSeq = java.util.concurrent.atomic.AtomicLong()
    private val wanted = ConcurrentHashMap.newKeySet<Int>()
    private val inflight = ConcurrentHashMap.newKeySet<Int>()

    init {
        repeat(6) {
            Thread({
                while (true) {
                    val j = try { smallQueue.take() } catch (_: InterruptedException) { return@Thread }
                    try { runSmall(j.fileId) } catch (_: Throwable) {}
                }
            }, "uc-thumb").apply { isDaemon = true; start() }
        }
    }

    private fun runSmall(fileId: Int) {
        if (!wanted.contains(fileId) || paths.value.containsKey(fileId) || !inflight.add(fileId)) return
        try {
            val r = TdManager.callBlocking(
                TdApi.DownloadFile().apply { this.fileId = fileId; priority = 20; offset = 0; limit = 0; synchronous = true },
                40_000L
            ) as? TdApi.File
            if (r != null && r.local.isDownloadingCompleted && r.local.path.isNotEmpty()) {
                paths.update { it + (fileId to r.local.path) }
            }
        } finally {
            inflight.remove(fileId)
        }
    }

    /** ছোট ফাইল (অবতার, থাম্বনেইল) নামায়। prio ১ = এখন দেখা যাচ্ছে, ০ = আগাম */
    fun requestSmall(fileId: Int, prio: Int = 1) {
        if (fileId == 0 || paths.value.containsKey(fileId)) return
        wanted.add(fileId)
        smallQueue.add(SmallJob(fileId, prio, smallSeq.incrementAndGet()))
    }

    /** ঘরটি পর্দা থেকে সরে গেলে ডাকা হয়: সারিতে থাকা অপ্রয়োজনীয় কাজ বাদ পড়ে */
    fun cancelSmall(fileId: Int) { wanted.remove(fileId) }

    /** বড় ফাইল নামায়; শেষ হলে নিজে থেকে খোলার অনুরোধ যায় */
    fun downloadAndOpen(m: Msg) {
        val done = paths.value[m.fileId]
        if (done != null) {
            TdManager.pendingAction.value = FileAction(done, m.fileName, false)
            return
        }
        if (!trackedDownloads.add(m.fileId)) return
        progress.update { it + (m.fileId to 0f) }
        TdManager.send(TdApi.DownloadFile().apply {
            fileId = m.fileId; priority = 16; offset = 0; limit = 0; synchronous = false
        }, onError = { trackedDownloads.remove(m.fileId); progress.update { it - m.fileId } }) { o ->
            if (o is TdApi.File) onFile(o)
        }
    }

    // ---------------------------------------------------------- মেসেজ

    private fun textOf(c: TdApi.MessageContent): String = when (c) {
        is TdApi.MessageText -> c.text.text
        is TdApi.MessagePhoto -> c.caption.text
        is TdApi.MessageVideo -> c.caption.text
        is TdApi.MessageAnimation -> c.caption.text
        is TdApi.MessageAudio -> c.caption.text
        is TdApi.MessageDocument -> c.caption.text
        is TdApi.MessageSticker -> c.sticker.emoji
        else -> ""
    }

    private fun senderName(m: TdApi.Message): String {
        val s = m.senderId
        return if (s is TdApi.MessageSenderUser) {
            userNames.getOrPut(s.userId) {
                val u = TdManager.callBlocking(TdApi.GetUser().apply { userId = s.userId }) as? TdApi.User
                if (u == null) "" else (u.firstName + " " + u.lastName).trim()
            }
        } else ""
    }

    private fun reactionsOf(info: Any?): List<Reaction> {
        if (info == null) return emptyList()
        return try {
            var r: Any? = info.javaClass.getField("reactions").get(info)
            if (r != null && r !is Array<*>) r = r.javaClass.getField("reactions").get(r)
            (r as? Array<*>)?.mapNotNull { x ->
                if (x == null) return@mapNotNull null
                val t = x.javaClass.getField("type").get(x) as? TdApi.ReactionTypeEmoji ?: return@mapNotNull null
                Reaction(t.emoji, x.javaClass.getField("totalCount").getInt(x), x.javaClass.getField("isChosen").getBoolean(x))
            } ?: emptyList()
        } catch (_: Throwable) { emptyList() }
    }

    private fun replyIdOf(m: TdApi.Message): Long = try {
        val r = m.javaClass.getField("replyTo").get(m)
        if (r != null && r.javaClass.simpleName == "MessageReplyToMessage") r.javaClass.getField("messageId").getLong(r) else 0L
    } catch (_: Throwable) {
        try { m.javaClass.getField("replyToMessageId").getLong(m) } catch (_: Throwable) { 0L }
    }

    private fun toMsg(m: TdApi.Message): Msg? =
        toMsgBase(m)?.copy(replyTo = replyIdOf(m), reactions = reactionsOf(m.interactionInfo), edited = m.editDate > 0,
            links = linksOf(m.content), buttons = buttonsOf(m), views = viewsOf(m.interactionInfo))

    private fun viewsOf(i: TdApi.MessageInteractionInfo?): Int = try { i?.viewCount ?: 0 } catch (_: Throwable) { 0 }

    private fun linksOf(c: TdApi.MessageContent): List<Triple<Int, Int, String>> {
        val ft = (fld(c, "text") ?: fld(c, "caption")) as? TdApi.FormattedText ?: return emptyList()
        return ft.entities.mapNotNull { e ->
            val t = e.type
            when {
                t is TdApi.TextEntityTypeTextUrl -> Triple(e.offset, e.offset + e.length, t.url)
                else -> null
            }
        }.filter { it.second <= ft.text.length && it.second > it.first }
    }

    private fun buttonsOf(m: TdApi.Message): List<List<Pair<String, String>>> {
        val rm = m.replyMarkup as? TdApi.ReplyMarkupInlineKeyboard ?: return emptyList()
        return rm.rows.map { row ->
            row.mapNotNull { b -> (b.type as? TdApi.InlineKeyboardButtonTypeUrl)?.let { b.text to it.url } }
        }.filter { it.isNotEmpty() }
    }

    private class LinkPrev(val url: String, val title: String, val desc: String, val site: String, val thumb: Int, val mini: ByteArray?)

    /** TDLib সংস্করণ ভেদে (linkPreview / webPage) লিংক প্রিভিউ পড়ে; না থাকলে null */
    private fun linkPrevOf(c: TdApi.MessageText): LinkPrev? {
        val lp: Any = try { c.javaClass.getField("linkPreview").get(c) } catch (_: Throwable) {
            try { c.javaClass.getField("webPage").get(c) } catch (_: Throwable) { null }
        } ?: return null
        fun any(n: String): Any? = try { lp.javaClass.getField(n).get(lp) } catch (_: Throwable) { null }
        fun str(n: String): String = when (val v = any(n)) { is String -> v; is TdApi.FormattedText -> v.text; else -> "" }
        val url = str("url")
        if (url.isEmpty()) return null
        val photo = any("photo") as? TdApi.Photo
        val small = photo?.sizes?.let { s -> s.firstOrNull { it.width >= 200 } ?: s.firstOrNull() }?.photo?.id ?: 0
        return LinkPrev(url, str("title"), str("description"), str("siteName"), small, photo?.minithumbnail?.data)
    }

    /** শুধু ব্যাকগ্রাউন্ড থ্রেড থেকে ডাকুন (ব্লকিং কল আছে) */
    private fun toMsgBase(m: TdApi.Message): Msg? {
        val c = m.content
        val name = if (chats[m.chatId]?.let { kindOf(it) } == ChatKind.GROUP && !m.isOutgoing) senderName(m) else ""
        fun mk(kind: MsgKind, fid: Int, th: Int, fn: String, sz: Long, dur: Int = 0, mini: ByteArray? = null, w: Int = 0, h: Int = 0, lp: LinkPrev? = null) =
            Msg(m.id, m.date, m.isOutgoing, name, kind, textOf(c), fid, th, fn, sz, dur, w = w, h = h, mini = mini,
                album = m.mediaAlbumId, lpUrl = lp?.url ?: "", lpTitle = lp?.title ?: "", lpDesc = lp?.desc ?: "", lpSite = lp?.site ?: "")
        return when (c) {
            is TdApi.MessagePhoto -> {
                val sizes = c.photo.sizes
                if (sizes.isEmpty()) return null
                val big = sizes.last().photo
                val small = (sizes.firstOrNull { it.width >= 200 } ?: sizes.first()).photo
                mk(MsgKind.PHOTO, big.id, small.id, "photo_${m.id % 100000}.jpg", maxOf(big.size, big.expectedSize).toLong(), 0, c.photo.minithumbnail?.data, sizes.last().width, sizes.last().height)
            }
            is TdApi.MessageVideo -> mk(MsgKind.VIDEO, c.video.video.id, c.video.thumbnail?.file?.id ?: 0,
                c.video.fileName.ifBlank { "video_${m.id % 100000}.mp4" }, maxOf(c.video.video.size, c.video.video.expectedSize).toLong(), c.video.duration, c.video.minithumbnail?.data, c.video.width, c.video.height)
            is TdApi.MessageAnimation -> mk(MsgKind.VIDEO, c.animation.animation.id, c.animation.thumbnail?.file?.id ?: 0,
                c.animation.fileName.ifBlank { "anim_${m.id % 100000}.mp4" }, maxOf(c.animation.animation.size, c.animation.animation.expectedSize).toLong(), c.animation.duration, c.animation.minithumbnail?.data, c.animation.width, c.animation.height)
            is TdApi.MessageAudio -> mk(MsgKind.AUDIO, c.audio.audio.id, 0,
                c.audio.fileName.ifBlank { c.audio.title.ifBlank { "audio_${m.id % 100000}" } + ".mp3" }, maxOf(c.audio.audio.size, c.audio.audio.expectedSize).toLong())
            is TdApi.MessageVoiceNote -> mk(MsgKind.AUDIO, c.voiceNote.voice.id, 0, "voice_${m.id % 100000}.ogg",
                maxOf(c.voiceNote.voice.size, c.voiceNote.voice.expectedSize).toLong())
            is TdApi.MessageDocument -> mk(MsgKind.DOC, c.document.document.id, c.document.thumbnail?.file?.id ?: 0,
                c.document.fileName.ifBlank { "file_${m.id % 100000}" }, maxOf(c.document.document.size, c.document.document.expectedSize).toLong())
            is TdApi.MessageText -> { val lp = linkPrevOf(c); mk(MsgKind.TEXT, 0, lp?.thumb ?: 0, "", 0, 0, lp?.mini, lp = lp) }
            is TdApi.MessageSticker -> mk(MsgKind.TEXT, 0, 0, "", 0)
            else -> otherMsg(m, c, name)
        }
    }

    // ---- অন্যান্য ধরনের মেসেজ: TDLib ভার্সন বদলালেও কম্পাইল যাতে না ভাঙে তাই রিফ্লেকশনে পড়া
    private fun fld(o: Any?, n: String): Any? = try { o?.javaClass?.getField(n)?.get(o) } catch (_: Throwable) { null }
    private fun txt(o: Any?): String = when (o) { is String -> o; is TdApi.FormattedText -> o.text; else -> "" }
    private fun num(o: Any?): Int = (o as? Number)?.toInt() ?: 0

    private fun otherMsg(m: TdApi.Message, c: TdApi.MessageContent, name: String): Msg {
        if (c.javaClass.simpleName == "MessageVideoNote") {   // গোল ভিডিও মেসেজ → সাধারণ ভিডিও হিসেবে চলবে
            val vn = fld(c, "videoNote")
            val f = fld(vn, "video") as? TdApi.File
            if (f != null) {
                val len = num(fld(vn, "length"))
                val th = (fld(fld(vn, "thumbnail"), "file") as? TdApi.File)?.id ?: 0
                val mini = fld(fld(vn, "minithumbnail"), "data") as? ByteArray
                return Msg(m.id, m.date, m.isOutgoing, name, MsgKind.VIDEO, "", f.id, th, "round_${m.id % 100000}.mp4",
                    maxOf(f.size, f.expectedSize).toLong(), num(fld(vn, "duration")), w = len, h = len, mini = mini, album = m.mediaAlbumId)
            }
        }
        val t = otherText(c)
        return Msg(m.id, m.date, m.isOutgoing, name, if (t.isBlank()) MsgKind.OTHER else MsgKind.TEXT, t, 0, 0, "", 0)
    }

    /** অচেনা মেসেজকে পড়ার মতো লেখায় রূপান্তর */
    internal fun otherText(c: TdApi.MessageContent): String {
        val n = c.javaClass.simpleName
        return when (n) {
            "MessageAnimatedEmoji", "MessageDice" -> txt(fld(c, "emoji"))
            "MessagePoll" -> {
                val poll = fld(c, "poll")
                val opts = (fld(poll, "options") as? Array<*>)?.joinToString("\n") { "• " + txt(fld(it, "text")) } ?: ""
                "📊 " + txt(fld(poll, "question")) + if (opts.isNotEmpty()) "\n" + opts else ""
            }
            "MessageLocation", "MessageVenue" -> {
                val loc = fld(c, "location") ?: fld(fld(c, "venue"), "location")
                val lat = fld(loc, "latitude"); val lon = fld(loc, "longitude")
                val title = txt(fld(fld(c, "venue"), "title"))
                "📍 " + (if (title.isNotEmpty()) "$title\n" else "") + "https://maps.google.com/?q=$lat,$lon"
            }
            "MessageContact" -> {
                val ct = fld(c, "contact")
                "👤 " + listOf(txt(fld(ct, "firstName")), txt(fld(ct, "lastName"))).filter { it.isNotBlank() }.joinToString(" ") + "\n" + txt(fld(ct, "phoneNumber"))
            }
            "MessageGame" -> "🎮 " + txt(fld(fld(c, "game"), "title"))
            "MessageStory" -> "📖 " + tr("Story", "স্টোরি")
            "MessageCall" -> "📞 " + tr("Call", "কল")
            "MessagePaidMedia" -> "⭐ " + tr("Paid media", "পেইড মিডিয়া") + txt(fld(c, "caption")).let { if (it.isNotBlank()) "\n$it" else "" }
            "MessagePinMessage" -> "📌 " + tr("Pinned a message", "একটি মেসেজ পিন করা হয়েছে")
            "MessageChatChangeTitle" -> "✏️ " + tr("Title changed to ", "নাম বদলে হয়েছে ") + txt(fld(c, "title"))
            "MessageChatChangePhoto" -> "🖼 " + tr("Photo updated", "ছবি বদলানো হয়েছে")
            "MessageChatDeletePhoto" -> "🖼 " + tr("Photo removed", "ছবি মুছে ফেলা হয়েছে")
            "MessageChatAddMembers", "MessageChatJoinByLink", "MessageChatJoinByRequest" -> "👋 " + tr("Joined", "যোগ দিয়েছে")
            "MessageChatDeleteMember" -> "🚪 " + tr("Left", "চলে গেছে")
            "MessageSupergroupChatCreate", "MessageBasicGroupChatCreate" -> "✨ " + tr("Created ", "তৈরি হয়েছে ") + txt(fld(c, "title"))
            "MessageVideoChatStarted" -> "🎙 " + tr("Live stream started", "লাইভ শুরু হয়েছে")
            "MessageVideoChatEnded" -> "🎙 " + tr("Live stream ended", "লাইভ শেষ হয়েছে")
            "MessageVideoChatScheduled" -> "🎙 " + tr("Live stream scheduled", "লাইভের সময় ঠিক হয়েছে")
            "MessageUnsupported" -> tr("This message needs the official Telegram app", "এই মেসেজটি অফিসিয়াল টেলিগ্রাম অ্যাপে দেখুন")
            else -> {
                // বাকিগুলোর ক্লাস নাম থেকেই পড়ার মতো লেখা: MessageGiftedPremium → "Gifted premium"
                val w = n.removePrefix("Message").replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase()
                val cap = txt(fld(c, "caption")).ifBlank { txt(fld(c, "text")) }
                "ℹ️ " + w.replaceFirstChar { it.uppercase() } + if (cap.isNotBlank()) "\n$cap" else ""
            }
        }
    }

    // ---- অপঠিত, লাফ, সার্চ
    val lastRead = MutableStateFlow(0L)
    val unreadAtOpen = MutableStateFlow(0)
    val jumped = MutableStateFlow(false)
    val jumpTarget = MutableStateFlow(0L)
    val searchResults = MutableStateFlow<List<Msg>>(emptyList())
    @Volatile private var searchGen = 0
    private val fullReq = ConcurrentHashMap.newKeySet<Int>()
    private val galleryQueue = ConcurrentHashMap<Int, Pair<String, Boolean>>()

    fun searchChat(q: String) {
        val cid = openId
        val g = ++searchGen
        if (q.isBlank() || cid == 0L) { searchResults.value = emptyList(); return }
        exec.execute {
            val r = TdManager.callBlocking(TdApi.SearchChatMessages().apply {
                chatId = cid; query = q; fromMessageId = 0L; offset = 0; limit = 50
            }, 30_000L) as? TdApi.FoundChatMessages
            if (g == searchGen) searchResults.value = r?.messages?.mapNotNull { toMsgBase(it) } ?: emptyList()
        }
    }

    /** নির্দিষ্ট মেসেজের আশপাশের অংশ লোড করে সেখানে যায় */
    fun jumpTo(msgId: Long) {
        val cid = openId
        if (cid == 0L) return
        msgLoading.value = true
        exec.execute {
            fun load() = (TdManager.callBlocking(TdApi.GetChatHistory().apply {
                chatId = cid; fromMessageId = msgId; offset = -20; limit = 40; onlyLocal = false
            }, 30_000L) as? TdApi.Messages)?.messages?.mapNotNull { toMsg(it) } ?: emptyList()
            var got = load()
            if (got.size < 5) got = load()
            if (openId == cid) {
                if (got.isNotEmpty()) {
                    messages.value = got.sortedBy { it.id }
                    hasOlder.value = true
                    jumped.value = true
                    jumpTarget.value = msgId
                } else TdManager.message.value = tr("Could not load that part", "ওই অংশ লোড করা যায়নি")
                msgLoading.value = false
            }
        }
    }

    /** তারিখে লাফ (sec = সেই দিনের শুরুর সময়) */
    fun jumpDate(sec: Int) {
        val cid = openId
        if (cid == 0L) return
        exec.execute {
            val r = TdManager.callBlocking(TdApi.GetChatMessageByDate().apply { chatId = cid; date = sec }, 20_000L) as? TdApi.Message
            if (r != null) jumpTo(r.id) else TdManager.message.value = tr("No message around that date", "এই তারিখের কাছে কোনো মেসেজ নেই")
        }
    }

    /** পুরো আকারের ছবি নামায় (ভিউয়ারের জন্য); paths-এ জমা হয় */
    fun requestFull(fileId: Int) {
        if (fileId == 0 || paths.value.containsKey(fileId) || !fullReq.add(fileId)) return
        exec.execute {
            try {
                val r = TdManager.callBlocking(
                    TdApi.DownloadFile().apply { this.fileId = fileId; priority = 24; offset = 0; limit = 0; synchronous = true },
                    180_000L
                ) as? TdApi.File
                if (r != null && r.local.isDownloadingCompleted && r.local.path.isNotEmpty()) paths.update { it + (fileId to r.local.path) }
            } finally { fullReq.remove(fileId) }
        }
    }

    /** ছবি/ভিডিও এক ট্যাপে ফোনের গ্যালারিতে সেভ */
    fun saveGallery(ms: List<Msg>) {
        val l = ms.filter { it.fileId != 0 && (it.kind == MsgKind.PHOTO || it.kind == MsgKind.VIDEO) }
        if (l.isEmpty()) return
        TdManager.message.value = tr("Saving to gallery…", "গ্যালারিতে সেভ হচ্ছে…")
        l.forEach { m ->
            galleryQueue[m.fileId] = m.fileName to (m.kind == MsgKind.VIDEO)
            TdManager.send(TdApi.DownloadFile().apply {
                fileId = m.fileId; priority = 16; offset = 0; limit = 0; synchronous = false
            }, onError = { galleryQueue.remove(m.fileId) }) { o -> if (o is TdApi.File) onFile(o) }
        }
    }

    private fun saveToGallery(path: String, name: String, video: Boolean) {
        val ctx = appCtx ?: return
        try {
            val src = java.io.File(path)
            val ext = name.substringAfterLast('.', "").lowercase()
            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: if (video) "video/mp4" else "image/jpeg"
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val cv = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/UnlimCloud" else "Pictures/UnlimCloud")
                }
                val coll = if (video) android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val uri = ctx.contentResolver.insert(coll, cv) ?: return
                ctx.contentResolver.openOutputStream(uri)?.use { o -> src.inputStream().use { it.copyTo(o) } }
            } else {
                @Suppress("DEPRECATION")
                val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(
                    if (video) android.os.Environment.DIRECTORY_MOVIES else android.os.Environment.DIRECTORY_PICTURES), "UnlimCloud")
                dir.mkdirs()
                val dst = java.io.File(dir, name)
                src.copyTo(dst, overwrite = true)
                android.media.MediaScannerConnection.scanFile(ctx, arrayOf(dst.absolutePath), null, null)
            }
            TdManager.message.value = tr("Saved to gallery", "গ্যালারিতে সেভ হয়েছে")
        } catch (_: Throwable) {
            TdManager.message.value = tr("Could not save", "সেভ করা যায়নি")
        }
    }

    fun open(chatId: Long, toUnread: Boolean = true) {
        openId = chatId
        jumped.value = false
        jumpTarget.value = 0L
        chats[chatId]?.let { lastRead.value = it.lastReadInboxMessageId; unreadAtOpen.value = it.unreadCount } ?: run { lastRead.value = 0L; unreadAtOpen.value = 0 }
        messages.value = emptyList()
        pinned.value = null
        hasOlder.value = true
        msgLoading.value = true
        loadPinned(chatId)
        checkPostRights(chatId)
        val lr = chats[chatId]?.lastReadInboxMessageId ?: 0L
        val atUnread = toUnread && lr != 0L && (chats[chatId]?.unreadCount ?: 0) > 0
        exec.execute {
            TdManager.callBlocking(TdApi.OpenChat().apply { this.chatId = chatId })
            if (atUnread) {
                // প্রথম অপঠিত মেসেজ থেকে শুরু: আগের কিছু + পরের মেসেজ একসাথে
                val around = (TdManager.callBlocking(TdApi.GetChatHistory().apply {
                    this.chatId = chatId; fromMessageId = lr; offset = -49; limit = 60; onlyLocal = false
                }, 30_000L) as? TdApi.Messages)?.messages?.mapNotNull { toMsg(it) } ?: emptyList()
                val firstUnread = around.filter { it.id > lr }.minOfOrNull { it.id }
                if (openId == chatId && firstUnread != null) {
                    messages.value = around.sortedBy { it.id }
                    hasOlder.value = true
                    jumped.value = true
                    jumpTarget.value = firstUnread
                    msgLoading.value = false
                    return@execute
                }
            }
            var got = fetch(0L)
            if (got.isEmpty()) got = fetch(0L)     // প্রথমবার TDLib কম/খালি দিতে পারে
            if (openId == chatId) {
                messages.value = got.sortedBy { it.id }
                hasOlder.value = got.isNotEmpty()
                msgLoading.value = false
                markRead(chatId, got)
            }
        }
    }

    fun close(chatId: Long) {
        if (openId == chatId) openId = 0L
        exec.execute { TdManager.callBlocking(TdApi.CloseChat().apply { this.chatId = chatId }) }
    }

    @Volatile private var newerBusy = false

    /** অপঠিত থেকে শুরু করলে নিচে স্ক্রল করার সাথে সাথে নতুন মেসেজ লোড */
    fun loadNewer() {
        val cid = openId
        val newest = messages.value.lastOrNull()?.id ?: return
        if (cid == 0L || newerBusy || !jumped.value) return
        newerBusy = true
        exec.execute {
            val got = (TdManager.callBlocking(TdApi.GetChatHistory().apply {
                chatId = cid; fromMessageId = newest; offset = -49; limit = 50; onlyLocal = false
            }, 30_000L) as? TdApi.Messages)?.messages?.mapNotNull { toMsg(it) } ?: emptyList()
            val fresh = got.filter { it.id > newest }
            if (openId == cid) {
                if (fresh.isEmpty()) { jumped.value = false; markRead(cid, messages.value) }
                else { messages.update { (it + fresh).distinctBy { x -> x.id }.sortedBy { x -> x.id } }; markRead(cid, fresh) }
            }
            newerBusy = false
        }
    }

    fun availableReactions(m: Msg, cb: (List<String>) -> Unit) {
        val cid = openId
        exec.execute {
            val r = TdManager.callBlocking(TdApi.GetMessageAvailableReactions().apply { chatId = cid; messageId = m.id; rowSize = 8 }) as? TdApi.AvailableReactions
            if (r == null) { cb(emptyList()); return@execute }
            val all = (r.topReactions.toList() + r.recentReactions.toList() + r.popularReactions.toList())
            cb(all.filter { !it.needsPremium }.mapNotNull { (it.type as? TdApi.ReactionTypeEmoji)?.emoji }.distinct())
        }
    }

    fun loadOlder() {
        val cid = openId
        val oldest = messages.value.firstOrNull()?.id ?: return
        if (cid == 0L || msgLoading.value || !hasOlder.value) return
        msgLoading.value = true
        exec.execute {
            val got = fetch(oldest)
            if (openId == cid) {
                hasOlder.value = got.isNotEmpty()
                messages.update { old -> (got + old).distinctBy { it.id }.sortedBy { it.id } }
                msgLoading.value = false
            }
        }
    }

    private fun fetch(from: Long): List<Msg> {
        val cid = openId
        val r = TdManager.callBlocking(TdApi.GetChatHistory().apply {
            chatId = cid; fromMessageId = from; offset = 0; limit = 40; onlyLocal = false
        }, 30_000L) as? TdApi.Messages ?: return emptyList()
        return r.messages.mapNotNull { toMsg(it) }
    }

    /** পড়া হয়েছে বলে চিহ্নিত করে (TDLib সংস্করণ ভেদে `source` ফিল্ড থাকতেও পারে, তাই reflection) */
    private fun markRead(chatId: Long, list: List<Msg>) {
        val last = list.maxByOrNull { it.id } ?: return
        try {
            val req = TdApi.ViewMessages()
            req.chatId = chatId
            req.messageIds = longArrayOf(last.id)
            try { req.javaClass.getField("forceRead").setBoolean(req, true) } catch (_: Throwable) {}
            try {
                val f = req.javaClass.getField("source")
                f.set(req, Class.forName("org.drinkless.tdlib.TdApi\$MessageSourceChatHistory").getDeclaredConstructor().newInstance())
            } catch (_: Throwable) {}
            TdManager.callBlocking(req)
        } catch (_: Throwable) {}
    }

    private fun applyReply(req: TdApi.SendMessage, mid: Long) {
        if (mid == 0L) return
        try {
            val cls = Class.forName("org.drinkless.tdlib.TdApi\$InputMessageReplyToMessage")
            val r = cls.getDeclaredConstructor().newInstance()
            cls.getField("messageId").setLong(r, mid)
            req.javaClass.getField("replyTo").set(req, r)
        } catch (_: Throwable) {
            try { req.javaClass.getField("replyToMessageId").setLong(req, mid) } catch (_: Throwable) {}
        }
    }

    fun react(m: Msg, emoji: String) {
        val cid = openId
        if (cid == 0L) return
        val rt = TdApi.ReactionTypeEmoji().apply { this.emoji = emoji }
        if (m.reactions.any { it.emoji == emoji && it.chosen })
            TdManager.send(TdApi.RemoveMessageReaction().apply { chatId = cid; messageId = m.id; reactionType = rt })
        else
            TdManager.send(TdApi.AddMessageReaction().apply { chatId = cid; messageId = m.id; reactionType = rt; isBig = false; updateRecentReactions = true })
    }

    /** ১০০টির বেশি হলেও একবারে পাঠানো মনে হবে: ভেতরে ১০০-এর ব্যাচে ক্রমানুসারে ভেঙে পাঠায় */
    fun forward(ms: List<Msg>, toChat: Long, hideSender: Boolean = false, hideCaption: Boolean = false) =
        forward(ms, listOf(toChat), hideSender, hideCaption)

    fun forward(ms: List<Msg>, toChats: List<Long>, hideSender: Boolean = false, hideCaption: Boolean = false) {
        val cid = openId
        if (cid == 0L || ms.isEmpty() || toChats.isEmpty()) return
        val chunks = ms.map { it.id }.distinct().sorted().chunked(100)
        Thread {
          for (toChat in toChats) {
            var done = 0
            for (ch in chunks) {
                var tries = 0
                while (true) {
                    val r = TdManager.callBlocking(TdApi.ForwardMessages().apply {
                        chatId = toChat; fromChatId = cid; messageIds = ch.toLongArray()
                        sendCopy = hideSender || hideCaption; removeCaption = hideCaption
                    }, 90_000L)
                    if (r is TdApi.Messages) break
                    val err = r as? TdApi.Error
                    val wait = err?.takeIf { it.code == 429 }?.let { Regex("(\\d+)").find(it.message)?.value?.toLongOrNull() }
                    if (wait != null) { Thread.sleep((wait + 1) * 1000L); continue }
                    if (++tries >= 3 || err?.code == 400 || err?.code == 403) {
                        TdManager.message.value = tr("Forward failed: ${err?.message ?: "timeout"}", "ফরওয়ার্ড হয়নি: ${err?.message ?: "timeout"}")
                        return@Thread
                    }
                    Thread.sleep(2000L)
                }
                done += ch.size
                if (chunks.size > 1) TdManager.message.value = tr("Forwarded $done/${ms.size}", "ফরওয়ার্ড $done/${ms.size}")
            }
          }
            TdManager.message.value = tr("Forwarded", "ফরওয়ার্ড হয়েছে")
        }.start()
    }

    /** চ্যানেলের কনটেন্ট সরাসরি (আপলোড ছাড়াই) নরমাল ড্রাইভে কপি */
    fun saveToDrive(ms: List<Msg>) {
        val cid = openId
        val drive = TdManager.driveChatId()
        if (cid == 0L || ms.isEmpty()) return
        if (drive == 0L) { TdManager.message.value = tr("Drive not ready yet", "ড্রাইভ এখনো প্রস্তুত নয়"); return }
        val ids = ms.filter { it.kind != MsgKind.TEXT }.map { it.id }.distinct().sorted()
        if (ids.isEmpty()) { TdManager.message.value = tr("Select photos, videos or files", "ছবি, ভিডিও বা ফাইল সিলেক্ট করুন"); return }
        Thread {
            var ok = true
            ids.chunked(100).forEach { ch ->
                val r = TdManager.callBlocking(TdApi.ForwardMessages().apply {
                    chatId = drive; fromChatId = cid; messageIds = ch.toLongArray(); sendCopy = true; removeCaption = true
                }, 90_000L)
                if (r !is TdApi.Messages) {
                    ok = false
                    TdManager.message.value = tr("Save failed: ${(r as? TdApi.Error)?.message ?: "timeout"}", "সেভ হয়নি: ${(r as? TdApi.Error)?.message ?: "timeout"}")
                    return@Thread
                }
            }
            if (ok) TdManager.message.value = tr("Saved to Drive (${ids.size})", "ড্রাইভে সেভ হয়েছে (${ids.size})")
        }.start()
    }

    /** নির্বাচিত লেখা কোট ছাড়া নতুন মেসেজ হিসেবে পাঠানো */
    fun sendTextTo(toChat: Long, text: String) {
        text.trim().chunked(4096).forEach { part ->
            TdManager.send(TdApi.SendMessage().apply {
                chatId = toChat
                inputMessageContent = TdApi.InputMessageText().apply { this.text = TdApi.FormattedText().apply { this.text = part; entities = emptyArray() } }
            })
        }
    }

    /** টেলিগ্রামের Saved Messages-এ লেখা সেভ */
    fun saveTextToSaved(text: String) {
        if (text.isBlank()) return
        exec.execute {
            if (meId == 0L) return@execute
            TdManager.callBlocking(TdApi.CreatePrivateChat().apply { userId = meId; force = false })
            sendTextTo(meId, text)
            TdManager.message.value = tr("Saved to Saved Messages", "Saved Messages-এ সেভ হয়েছে")
        }
    }

    // ---- পিন
    val pinned = MutableStateFlow<Msg?>(null)

    fun loadPinned(cid: Long) {
        exec.execute {
            val x = (TdManager.callBlocking(TdApi.GetChatPinnedMessage().apply { chatId = cid }) as? TdApi.Message)?.let { toMsg(it) }
            if (openId == cid) pinned.value = x
        }
    }

    fun pin(m: Msg, doPin: Boolean) {
        val cid = openId
        if (cid == 0L) return
        val fail = { TdManager.message.value = tr("Can't pin/unpin here", "এখানে পিন/আনপিন করা যায়নি") }
        if (doPin) TdManager.send(TdApi.PinChatMessage().apply { chatId = cid; messageId = m.id; disableNotification = false; onlyForSelf = false }, onError = fail) { loadPinned(cid) }
        else TdManager.send(TdApi.UnpinChatMessage().apply { chatId = cid; messageId = m.id }, onError = fail) { loadPinned(cid) }
    }

    fun messageLink(m: Msg, cb: (String?) -> Unit) {
        val cid = openId
        exec.execute { cb((TdManager.callBlocking(TdApi.GetMessageLink().apply { chatId = cid; messageId = m.id }) as? TdApi.MessageLink)?.link) }
    }

    // ---- নোটিফিকেশন
    fun notifOf(cid: Long): TdApi.ChatNotificationSettings? = chats[cid]?.notificationSettings

    private fun pushNotif(cid: Long, ns: TdApi.ChatNotificationSettings) {
        TdManager.send(TdApi.SetChatNotificationSettings().apply { chatId = cid; notificationSettings = ns })
    }

    fun setMute(cid: Long, secs: Int) {
        val ns = notifOf(cid) ?: return
        ns.useDefaultMuteFor = false; ns.muteFor = secs; pushNotif(cid, ns)
    }

    fun setShowPreview(cid: Long, on: Boolean) {
        val ns = notifOf(cid) ?: return
        ns.useDefaultShowPreview = false; ns.showPreview = on; pushNotif(cid, ns)
    }

    fun setMutePinned(cid: Long, mute: Boolean) {
        val ns = notifOf(cid) ?: return
        ns.useDefaultDisablePinnedMessageNotifications = false; ns.disablePinnedMessageNotifications = mute; pushNotif(cid, ns)
    }

    class ChatInfo(val title: String, val kind: ChatKind, val desc: String, val members: Int, val photoFileId: Int, val link: String = "")

    fun loadInfo(cid: Long, cb: (ChatInfo) -> Unit) {
        exec.execute {
            val c = chats[cid] ?: (TdManager.callBlocking(TdApi.GetChat().apply { chatId = cid }) as? TdApi.Chat) ?: return@execute
            var desc = ""; var members = 0; var link = ""
            when (val t = c.type) {
                is TdApi.ChatTypeSupergroup -> {
                    (TdManager.callBlocking(TdApi.GetSupergroupFullInfo().apply { supergroupId = t.supergroupId }) as? TdApi.SupergroupFullInfo)?.let { desc = it.description; members = it.memberCount }
                    (TdManager.callBlocking(TdApi.GetSupergroup().apply { supergroupId = t.supergroupId }) as? TdApi.Supergroup)?.let { sg ->
                        link = ((fld(sg, "username") as? String) ?: ((fld(fld(sg, "usernames"), "activeUsernames") as? Array<*>)?.firstOrNull() as? String)) ?: ""
                    }
                }
                is TdApi.ChatTypeBasicGroup -> (TdManager.callBlocking(TdApi.GetBasicGroupFullInfo().apply { basicGroupId = t.basicGroupId }) as? TdApi.BasicGroupFullInfo)?.let { desc = it.description; members = it.members.size }
                is TdApi.ChatTypePrivate -> (TdManager.callBlocking(TdApi.GetUserFullInfo().apply { userId = t.userId }) as? TdApi.UserFullInfo)?.let { desc = it.bio?.text ?: "" }
                else -> {}
            }
            val item = chatById(cid)
            cb(ChatInfo(c.title, item?.kind ?: ChatKind.CHANNEL, desc, members, item?.photoFileId ?: 0, link))
        }
    }

    fun deleteMsgs(ms: List<Msg>) {
        val cid = openId
        if (cid == 0L || ms.isEmpty()) return
        val ids = ms.map { it.id }.toLongArray()
        val gone = ids.toSet()
        shared.update { l -> l.filter { it.id !in gone } }
        TdManager.send(TdApi.DeleteMessages().apply { chatId = cid; messageIds = ids; revoke = true }, onError = {
            TdManager.send(TdApi.DeleteMessages().apply { chatId = cid; messageIds = ids; revoke = false })
        })
    }

    /** একাধিক ফাইল ডিভাইসের Downloads/UnlimCloud-এ সেভ (খুলবে না) */
    fun saveMany(ms: List<Msg>) {
        val l = ms.filter { it.fileId != 0 }
        if (l.isEmpty()) return
        saveLeft.addAndGet(l.size)
        TdManager.message.value = tr("Downloading ${l.size} file(s)…", "${l.size}টি ফাইল ডাউনলোড হচ্ছে…")
        l.forEach { m ->
            saveQueue[m.fileId] = m.fileName
            TdManager.send(TdApi.DownloadFile().apply {
                fileId = m.fileId; priority = 16; offset = 0; limit = 0; synchronous = false
            }, onError = { saveQueue.remove(m.fileId); saveLeft.decrementAndGet() }) { o -> if (o is TdApi.File) onFile(o) }
        }
    }

    private fun saveToDownloads(path: String, name: String) {
        val ctx = appCtx
        try {
            if (ctx == null) return
            val src = java.io.File(path)
            val ext = name.substringAfterLast('.', "").lowercase()
            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val cv = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                    put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/UnlimCloud")
                }
                val uri = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return
                ctx.contentResolver.openOutputStream(uri)?.use { o -> src.inputStream().use { it.copyTo(o) } }
            } else {
                @Suppress("DEPRECATION")
                val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "UnlimCloud")
                dir.mkdirs()
                src.copyTo(java.io.File(dir, name), overwrite = true)
            }
        } catch (_: Throwable) {
        } finally {
            if (saveLeft.decrementAndGet() <= 0) {
                saveLeft.set(0)
                TdManager.message.value = tr("Saved to Downloads/UnlimCloud", "Downloads/UnlimCloud-এ সেভ হয়েছে")
            }
        }
    }

    fun loadShared(cid: Long, kind: SharedKind, reset: Boolean) {
        if (reset) { sharedGen++; shared.value = emptyList(); sharedMore.value = true }
        else if (sharedLoading.value || !sharedMore.value) return
        val gen = sharedGen
        val from = if (reset) 0L else (shared.value.lastOrNull()?.id ?: 0L)
        sharedLoading.value = true
        exec.execute {
            val r = TdManager.callBlocking(TdApi.SearchChatMessages().apply {
                chatId = cid; query = ""; fromMessageId = from; offset = 0; limit = 50
                filter = when (kind) {
                    SharedKind.PHOTO -> TdApi.SearchMessagesFilterPhoto()
                    SharedKind.VIDEO -> TdApi.SearchMessagesFilterVideo()
                    SharedKind.FILE -> TdApi.SearchMessagesFilterDocument()
                    SharedKind.AUDIO -> TdApi.SearchMessagesFilterAudio()
                    SharedKind.LINK -> TdApi.SearchMessagesFilterUrl()
                }
            }, 30_000L) as? TdApi.FoundChatMessages
            val got = r?.messages?.mapNotNull { toMsgBase(it) } ?: emptyList()
            if (gen == sharedGen) {
                sharedMore.value = got.isNotEmpty()
                shared.update { old -> (old + got).distinctBy { it.id } }
                sharedLoading.value = false
                // পেজ আসামাত্র পুরো পেজের থাম্বনেইল আগাম নামানো শুরু (কম অগ্রাধিকারে)
                got.forEach { requestSmall(it.thumbFileId, 0) }
            }
        }
    }

    fun edit(m: Msg, text: String) {
        val cid = openId
        if (cid == 0L || text.isBlank()) return
        val ft = TdApi.FormattedText().apply { this.text = text; entities = emptyArray() }
        if (m.kind == MsgKind.TEXT)
            TdManager.send(TdApi.EditMessageText().apply {
                chatId = cid; messageId = m.id
                inputMessageContent = TdApi.InputMessageText().apply { this.text = ft }
            })
        else
            TdManager.send(TdApi.EditMessageCaption().apply { chatId = cid; messageId = m.id; caption = ft })
    }

    fun sendText(text: String, replyTo: Long = 0L) {
        val cid = openId
        if (cid == 0L || text.isBlank()) return
        val content = TdApi.InputMessageText().apply {
            this.text = TdApi.FormattedText().apply { this.text = text; entities = emptyArray() }
        }
        val req = TdApi.SendMessage().apply { chatId = cid; inputMessageContent = content }
        applyReply(req, replyTo)
        TdManager.send(req) { o ->
            if (o is TdApi.Message) {
                exec.execute { toMsg(o)?.let { x -> messages.update { l -> (l + x).distinctBy { it.id }.sortedBy { it.id } } } }
            }
        }
    }

    fun canSend(chatId: Long): Boolean = chatById(chatId)?.kind.let { it == ChatKind.GROUP || it == ChatKind.PRIVATE || it == ChatKind.SAVED || (it == ChatKind.CHANNEL && chatId in postRights.value) }

    private fun mainPost(f: () -> Unit) { android.os.Handler(android.os.Looper.getMainLooper()).post(f) }

    private fun copyUri(ctx: android.content.Context, u: android.net.Uri): String? = try {
        val f = java.io.File(java.io.File(ctx.cacheDir, "tgsend").apply { mkdirs() }, "photo_" + System.nanoTime() + ".jpg")
        ctx.contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        f.absolutePath
    } catch (_: Throwable) { null }

    private fun photoReq(ctx: android.content.Context, cid: Long, u: android.net.Uri): TdApi.SetChatPhoto? {
        val p = copyUri(ctx, u) ?: return null
        val inp = TdApi.InputChatPhotoStatic()
        TdCompat.setAny(arrayOf(inp), "photo", TdApi.InputFileLocal().apply { path = p })
        return TdApi.SetChatPhoto().apply { chatId = cid; this.photo = inp }
    }

    /** নতুন চ্যানেল/গ্রুপ (সুপারগ্রুপ) তৈরি; cb(chatId, ত্রুটি) মেইন থ্রেডে */
    fun createChat(ctx: android.content.Context, isCh: Boolean, name: String, about: String, pic: android.net.Uri?, uname: String, cb: (Long?, String?) -> Unit) {
        exec.execute {
            try {
                val r = TdManager.callBlocking(TdApi.CreateNewSupergroupChat().apply { title = name; isChannel = isCh; description = about }, 30_000L)
                val c = r as? TdApi.Chat
                if (c == null) { mainPost { cb(null, (r as? TdApi.Error)?.message ?: "Error") }; return@execute }
                var err: String? = null
                if (pic != null) photoReq(ctx, c.id, pic)?.let { TdManager.send(it) }
                val sid = (c.type as? TdApi.ChatTypeSupergroup)?.supergroupId
                if (uname.isNotBlank() && sid != null) {
                    val u = TdManager.callBlocking(TdApi.SetSupergroupUsername().apply { supergroupId = sid; username = uname }, 20_000L)
                    if (u is TdApi.Error) err = u.message
                }
                mainPost { cb(c.id, err) }
            } catch (e: Throwable) { mainPost { cb(null, e.message ?: "Error") } }
        }
    }

    /** শুধু বদলানো ফিল্ডগুলো (null = অপরিবর্তিত) পাঠায়; cb(ত্রুটি?) মেইন থ্রেডে */
    fun editChat(ctx: android.content.Context, cid: Long, name: String?, about: String?, pic: android.net.Uri?, uname: String?, cb: (String?) -> Unit) {
        exec.execute {
            var err: String? = null
            fun chk(o: TdApi.Object?) { if (o is TdApi.Error && err == null) err = o.message }
            try {
                if (name != null) chk(TdManager.callBlocking(TdApi.SetChatTitle().apply { chatId = cid; title = name }, 20_000L))
                if (about != null) chk(TdManager.callBlocking(TdApi.SetChatDescription().apply { chatId = cid; description = about }, 20_000L))
                if (pic != null) photoReq(ctx, cid, pic)?.let { chk(TdManager.callBlocking(it, 30_000L)) }
                if (uname != null) {
                    val sid = (chats[cid]?.type as? TdApi.ChatTypeSupergroup)?.supergroupId
                    if (sid != null) chk(TdManager.callBlocking(TdApi.SetSupergroupUsername().apply { supergroupId = sid; username = uname }, 20_000L))
                }
            } catch (e: Throwable) { err = e.message ?: "Error" }
            mainPost { cb(err) }
        }
    }

    fun inviteLink(cid: Long, cb: (String?) -> Unit) {
        exec.execute {
            val l = (TdManager.callBlocking(TdApi.CreateChatInviteLink().apply { chatId = cid; name = ""; expirationDate = 0; memberLimit = 0; createsJoinRequest = false }, 20_000L) as? TdApi.ChatInviteLink)?.inviteLink
            mainPost { cb(l) }
        }
    }

    /** (userId, নাম, ভূমিকা owner/admin/"") */
    fun loadMembers(cid: Long, admins: Boolean, banned: Boolean, cb: (List<Triple<Long, String, String>>) -> Unit) {
        exec.execute {
            val out = try {
                val t = chats[cid]?.type as? TdApi.ChatTypeSupergroup
                val flt: TdApi.SupergroupMembersFilter = if (admins) TdApi.SupergroupMembersFilterAdministrators() else if (banned) TdApi.SupergroupMembersFilterBanned().apply { query = "" } else TdApi.SupergroupMembersFilterRecent()
                val r = if (t == null) null else TdManager.callBlocking(TdApi.GetSupergroupMembers().apply { supergroupId = t.supergroupId; filter = flt; offset = 0; limit = 100 }, 30_000L) as? TdApi.ChatMembers
                r?.members?.mapNotNull { m ->
                    val uid = (m.memberId as? TdApi.MessageSenderUser)?.userId ?: return@mapNotNull null
                    val u = TdManager.callBlocking(TdApi.GetUser().apply { userId = uid }, 10_000L) as? TdApi.User
                    val nm = if (u == null) uid.toString() else (u.firstName + " " + u.lastName).trim().ifEmpty { uid.toString() }
                    val role = when (m.status) { is TdApi.ChatMemberStatusCreator -> "owner"; is TdApi.ChatMemberStatusAdministrator -> "admin"; else -> "" }
                    Triple(uid, nm, role)
                } ?: emptyList()
            } catch (_: Throwable) { emptyList() }
            mainPost { cb(out) }
        }
    }

    fun addMember(cid: Long, uname: String, cb: (String?) -> Unit) {
        exec.execute {
            var err: String? = null
            try {
                val pc = TdManager.callBlocking(TdApi.SearchPublicChat().apply { username = uname }, 20_000L)
                val uid = ((pc as? TdApi.Chat)?.type as? TdApi.ChatTypePrivate)?.userId
                if (uid == null) err = (pc as? TdApi.Error)?.message ?: "User not found"
                else {
                    val r = TdManager.callBlocking(TdApi.AddChatMember().apply { chatId = cid; userId = uid; forwardLimit = 0 }, 20_000L)
                    if (r is TdApi.Error) err = r.message
                }
            } catch (e: Throwable) { err = e.message ?: "Error" }
            mainPost { cb(err) }
        }
    }

    fun bigPhotoId(cid: Long): Int = chats[cid]?.photo?.big?.id ?: 0

    class ChatSettings(val prot: Boolean, val autoDelete: Int, val reactionsAll: Boolean, val sign: Boolean, val slow: Int)

    fun loadSettings(cid: Long, cb: (ChatSettings) -> Unit) {
        exec.execute {
            val c = chats[cid] ?: (TdManager.callBlocking(TdApi.GetChat().apply { chatId = cid }, 10_000L) as? TdApi.Chat) ?: return@execute
            val prot = (fld(c, "hasProtectedContent") as? Boolean) ?: false
            val ad = (fld(c, "messageAutoDeleteTime") as? Int) ?: 0
            val r = fld(c, "availableReactions")
            val all = !(r is TdApi.ChatAvailableReactionsSome && r.reactions.isEmpty())
            var sign = false; var slow = 0
            (c.type as? TdApi.ChatTypeSupergroup)?.let { t ->
                (TdManager.callBlocking(TdApi.GetSupergroup().apply { supergroupId = t.supergroupId }, 10_000L) as? TdApi.Supergroup)?.let { sign = (fld(it, "signMessages") as? Boolean) ?: false }
                (TdManager.callBlocking(TdApi.GetSupergroupFullInfo().apply { supergroupId = t.supergroupId }, 10_000L) as? TdApi.SupergroupFullInfo)?.let { slow = (fld(it, "slowModeDelay") as? Int) ?: 0 }
            }
            mainPost { cb(ChatSettings(prot, ad, all, sign, slow)) }
        }
    }
    fun setProtected(cid: Long, v: Boolean) { TdManager.send(TdApi.ToggleChatHasProtectedContent().apply { chatId = cid; hasProtectedContent = v }) }
    fun setAutoDelete(cid: Long, secs: Int) { TdManager.send(TdApi.SetChatMessageAutoDeleteTime().apply { chatId = cid; messageAutoDeleteTime = secs }) }
    fun setSlow(cid: Long, secs: Int) { TdManager.send(TdApi.SetChatSlowModeDelay().apply { chatId = cid; slowModeDelay = secs }) }
    fun setReactions(cid: Long, all: Boolean) {
        val v: TdApi.ChatAvailableReactions = if (all) TdApi.ChatAvailableReactionsAll() else TdApi.ChatAvailableReactionsSome().apply { reactions = emptyArray() }
        TdCompat.setAny(arrayOf(v), "maxReactionCount", 1)
        TdManager.send(TdApi.SetChatAvailableReactions().apply { chatId = cid; availableReactions = v })
    }
    fun setSign(cid: Long, v: Boolean) {
        val sid = (chats[cid]?.type as? TdApi.ChatTypeSupergroup)?.supergroupId ?: return
        TdManager.send(TdApi.ToggleSupergroupSignMessages().apply { supergroupId = sid; signMessages = v })
    }

    fun importContact(first: String, last: String, phone: String, cb: (String?) -> Unit) {
        exec.execute {
            var err: String? = null
            try {
                val c = TdApi.ImportedContact().apply { phoneNumber = phone; firstName = first; lastName = last }
                val r = TdManager.callBlocking(TdApi.ImportContacts().apply { contacts = arrayOf(c) }, 20_000L)
                if (r is TdApi.Error) err = r.message
                else if ((r as? TdApi.ImportedContacts)?.userIds?.firstOrNull() == 0L) err = tr("This number is not on Telegram", "এই নম্বর Telegram-এ নেই")
            } catch (e: Throwable) { err = e.message ?: "Error" }
            mainPost { cb(err) }
        }
    }

    /** এনক্রিপ্টেড (সিক্রেট) চ্যাট শুরু: @username দিয়ে */
    fun secretChat(uname: String, cb: (Long?, String?) -> Unit) {
        exec.execute {
            try {
                val pc = TdManager.callBlocking(TdApi.SearchPublicChat().apply { username = uname }, 20_000L)
                val uid = ((pc as? TdApi.Chat)?.type as? TdApi.ChatTypePrivate)?.userId
                if (uid == null) { mainPost { cb(null, (pc as? TdApi.Error)?.message ?: "User not found") }; return@execute }
                val r = TdManager.callBlocking(TdApi.CreateNewSecretChat().apply { userId = uid }, 20_000L)
                val id = (r as? TdApi.Chat)?.id
                mainPost { cb(id, if (id == null) (r as? TdApi.Error)?.message ?: "Error" else null) }
            } catch (e: Throwable) { mainPost { cb(null, e.message ?: "Error") } }
        }
    }

    /** চ্যানেল রিপোর্ট (স্প্যাম) — TDLib সংস্করণ ভেদে API আলাদা, তাই রিফ্লেকশন */
    fun reportChat(cid: Long, cb: (String?) -> Unit) {
        exec.execute {
            var err: String? = null
            try {
                val req = TdApi.ReportChat()
                TdCompat.setAny(arrayOf(req), "chatId", cid)
                TdCompat.setAny(arrayOf(req), "messageIds", LongArray(0))
                val cls = try { Class.forName("org.drinkless.tdlib.TdApi\$ReportReasonSpam") } catch (_: Throwable) { null }
                if (cls != null) TdCompat.setAny(arrayOf(req), "reason", cls.getDeclaredConstructor().newInstance())
                else TdCompat.setAny(arrayOf(req), "optionId", ByteArray(0))
                val r = TdManager.callBlocking(req, 20_000L)
                if (r is TdApi.Error) err = r.message
            } catch (e: Throwable) { err = e.message ?: "Error" }
            mainPost { cb(err) }
        }
    }

    /** এই চ্যানেলের ডাউনলোড করা সব ফাইল (ক্যাশ) মুছে ফেলে */
    fun resetPaths() { paths.update { emptyMap() } }

    fun clearChatCache(cid: Long, cb: () -> Unit) {
        exec.execute {
            try {
                TdManager.callBlocking(TdApi.OptimizeStorage().apply {
                    size = 0L; ttl = 0; count = 0; immunityDelay = 0
                    fileTypes = emptyArray(); chatIds = longArrayOf(cid); excludeChatIds = LongArray(0)
                    returnDeletedFileStatistics = false; chatLimit = 1
                }, 120_000L)
                paths.update { it.filterKeys { k -> false } }
            } catch (_: Throwable) {}
            mainPost { cb() }
        }
    }

    fun deleteChat(cid: Long) { TdManager.send(TdApi.DeleteChat().apply { chatId = cid }) }

    /** পাবলিক চ্যানেল/গ্রুপ/ইউজার খোঁজা (Telegram-এর "Global search") */
    fun globalSearch(q: String) {
        exec.execute {
            val r = TdManager.callBlocking(TdApi.SearchPublicChats().apply { query = q }, 20_000L) as? TdApi.Chats
            val ids = r?.chatIds?.toList() ?: emptyList()
            globalIds.addAll(ids)
            val out = ids.mapNotNull { id ->
                val c = chats[id] ?: (TdManager.callBlocking(TdApi.GetChat().apply { chatId = id }, 10_000L) as? TdApi.Chat) ?: return@mapNotNull null
                ChatItem(c.id, c.title, kindOf(c), c.photo?.small?.id ?: 0, c.lastMessage?.let { previewOf(it.content) } ?: "", c.lastMessage?.date ?: 0, c.unreadCount, false)
            }
            out.forEach { requestSmall(it.photoFileId, 0) }
            globalResults.value = out.filter { it.id !in locked.value }
        }
    }

    fun archive(cid: Long, on: Boolean) {
        TdManager.send(TdApi.AddChatToList().apply { chatId = cid; chatList = if (on) TdApi.ChatListArchive() else TdApi.ChatListMain() })
    }

    fun markRead(cid: Long) {
        exec.execute {
            val c = chats[cid] ?: return@execute
            val last = c.lastMessage?.id ?: return@execute
            TdManager.callBlocking(TdApi.ViewMessages().apply { chatId = cid; messageIds = longArrayOf(last); forceRead = true }, 10_000L)
            if (c.unreadCount > 0) { c.unreadCount = 0; publish() }
        }
    }

    fun leave(cid: Long) { TdManager.send(TdApi.LeaveChat().apply { chatId = cid }) }

    /** চ্যানেলের মালিক/অ্যাডমিন (পোস্ট-অধিকারসহ) হলে ইনপুট বার দেখাবে */
    fun checkPostRights(cid: Long) {
        exec.execute {
            try {
                val t = chats[cid]?.type as? TdApi.ChatTypeSupergroup ?: return@execute
                val sg = TdManager.callBlocking(TdApi.GetSupergroup().apply { supergroupId = t.supergroupId }) as? TdApi.Supergroup ?: return@execute
                val st = sg.status
                val ok = st is TdApi.ChatMemberStatusCreator ||
                    (st is TdApi.ChatMemberStatusAdministrator && ((fld(st, "canPostMessages") ?: fld(fld(st, "rights"), "canPostMessages")) as? Boolean ?: true))
                if (ok) postRights.update { it + cid }
                if (st is TdApi.ChatMemberStatusCreator || st is TdApi.ChatMemberStatusAdministrator) manage.update { it + cid }
                if (st is TdApi.ChatMemberStatusCreator) owner.update { it + cid }
            } catch (_: Throwable) {}
        }
    }

    /** গ্যালারি/ফাইল থেকে বাছা ফাইল (ছবি/ভিডিও/ডকুমেন্ট) পাঠানো */
    fun sendUris(ctx: android.content.Context, uris: List<android.net.Uri>, replyTo: Long = 0L) {
        val cid = openId
        if (cid == 0L) return
        exec.execute {
            uris.forEach { u ->
                try {
                    val cr = ctx.contentResolver
                    val mime = cr.getType(u) ?: ""
                    var name = "file"
                    cr.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
                    val dir = java.io.File(ctx.cacheDir, "tgsend").apply { mkdirs() }
                    val f = java.io.File(dir, System.nanoTime().toString() + "_" + name.replace('/', '_'))
                    cr.openInputStream(u)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                    val file = TdApi.InputFileLocal().apply { path = f.absolutePath }
                    val cap = TdApi.FormattedText().apply { text = ""; entities = emptyArray() }
                    val content: TdApi.InputMessageContent = when {
                        mime.startsWith("image/") && !mime.contains("gif") -> {
                            val ip = TdApi.InputPhoto()
                            TdCompat.setAny(arrayOf(ip), "photo", file)
                            TdApi.InputMessagePhoto().apply { photo = ip; caption = cap }
                        }
                        mime.startsWith("video/") -> {
                            val iv = TdApi.InputVideo()
                            iv.video = file
                            val vc = TdApi.InputMessageVideo()
                            vc.video = iv; vc.caption = cap
                            TdCompat.setAny(arrayOf(iv, vc), "supportsStreaming", true)
                            vc
                        }
                        else -> {
                            val idoc = TdApi.InputDocument().apply { document = file }
                            TdApi.InputMessageDocument().apply { document = idoc; caption = cap }
                        }
                    }
                    val req = TdApi.SendMessage().apply { chatId = cid; inputMessageContent = content }
                    applyReply(req, replyTo)
                    TdManager.send(req)
                } catch (_: Throwable) {}
            }
        }
    }
}

// ============================================================ UI

private fun fmtViews(n: Int): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000f)
    n >= 1000 -> "%.1fK".format(n / 1000f)
    else -> n.toString()
}

private fun timeLabel(sec: Int): String {
    if (sec == 0) return ""
    val d = Date(sec * 1000L)
    val now = Calendar.getInstance()
    val c = Calendar.getInstance().apply { time = d }
    return if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR))
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(d)
    else SimpleDateFormat("d MMM", Locale.getDefault()).format(d)
}

@Composable
fun AvatarImage(fileId: Int, title: String, size: Int = 52) {
    LaunchedEffect(fileId) { ChannelsRepo.requestSmall(fileId) }
    val paths by ChannelsRepo.paths.collectAsState()
    val path = paths[fileId]
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(ThumbCache.peek(path), path) {
        value = if (path == null) null else ThumbCache.load(path, 200)
    }
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(tgAvatarColor(title)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = img
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(title.trim().take(1).uppercase(), fontWeight = FontWeight.SemiBold, fontSize = (size * 0.42f).sp, color = Color.White)
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var t by remember { mutableStateOf(initial) }
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(t, { t = it }, singleLine = true, placeholder = { Text(tr("e.g. Personal, Work", "যেমন ব্যক্তিগত, কাজ")) }) },
        confirmButton = { TextButton(onClick = { onDone(t) }, enabled = t.isNotBlank()) { Text(tr("OK", "ঠিক আছে")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "বাতিল")) } }
    )
}

@Composable
fun ChannelsScreen(openChatId: Long, onOpen: (Long) -> Unit, onBack: () -> Unit) {
    val tg = tgPalette()
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(tg.dark) {
        val ctl = (view.context as? android.app.Activity)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        ctl?.isAppearanceLightStatusBars = false   // নীল হেডারে সাদা আইকন
        onDispose { ctl?.isAppearanceLightStatusBars = !tg.dark }
    }
    MaterialTheme(colorScheme = tg.scheme(MaterialTheme.colorScheme), typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        CompositionLocalProvider(LocalContentColor provides tg.text) {
            val portal = remember { GlassPortal() }
            val gnodes = remember { newBlurNodes() }
            var gorigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            val gctx = remember(gnodes) { GlassCtx(gnodes) { gorigin } }
            CompositionLocalProvider(LocalGlassPortal provides portal, LocalGlassCtx provides gctx) {
            Box(Modifier.fillMaxSize().onGloballyPositioned { gorigin = it.positionInRoot() }) {
            Box(Modifier.fillMaxSize().then(if (portal.items.isNotEmpty()) Modifier.blurSource(gnodes) else Modifier).background(tg.bg)) {
                var creating by remember { mutableStateOf(0) }   // 1 চ্যানেল, 2 গ্রুপ
                var fabMenu by remember { mutableStateOf(false) }
                var quick by remember { mutableStateOf(0) }   // 1 কন্টাক্ট, 2 সিক্রেট চ্যাট
                if (creating != 0) CreateChatScreen(creating == 1, { id -> creating = 0; onOpen(id) }, { creating = 0 })
                else {
                    if (openChatId != 0L) ChatScreen(openChatId, onBack) else ChatListScreen(onOpen)
                    if (openChatId == 0L) Box(
                        Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = LocalNavInset.current + 16.dp).size(56.dp)
                            .clip(CircleShape).background(tg.accent).clickable { fabMenu = true },
                        contentAlignment = Alignment.Center
                    ) { LucideIcon(Lucide.Pencil, tint = Color.White) }
                    if (fabMenu) TgMsgMenu(emptyList(), {}, listOf(
                        TgMenuItem(Lucide.UserPlus, tr("Add Contacts", "কন্টাক্ট যোগ")) { fabMenu = false; quick = 1 },
                        TgMenuItem(Lucide.Users, tr("New Group", "নতুন গ্রুপ")) { fabMenu = false; creating = 2 },
                        TgMenuItem(Lucide.Megaphone, tr("New Channel", "নতুন চ্যানেল")) { fabMenu = false; creating = 1 },
                        TgMenuItem(Lucide.Lock, tr("Start an encrypted chat", "এনক্রিপ্টেড চ্যাট শুরু")) { fabMenu = false; quick = 2 }
                    )) { fabMenu = false }
                    if (quick != 0) QuickDialogs(quick, { quick = 0 }) { id -> quick = 0; onOpen(id) }
                }
            }
            portal.items.entries.toList().forEach { (k, v) -> androidx.compose.runtime.key(k) { v() } }
            }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatListScreen(onOpen: (Long) -> Unit) {
    val ctx0 = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { ChannelsRepo.initPins(ctx0); ChannelsRepo.ensureLoaded(); ChannelsRepo.refreshTgFolders() }
    val pins by ChannelsRepo.pins.collectAsState()
    val all by ChannelsRepo.chatList.collectAsState()
    val loading by ChannelsRepo.listLoading.collectAsState()
    val globalRes by ChannelsRepo.globalResults.collectAsState()
    var filter by remember { mutableStateOf<ChatKind?>(ChatKind.CHANNEL) }
    var searching by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    val folders by ChannelsRepo.folders.collectAsState()
    val tgF by ChannelsRepo.tgFolders.collectAsState()
    val allFolders = folders + tgF
    val drafts by ChannelsRepo.drafts.collectAsState()
    var folderSel by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var manageId by remember { mutableStateOf<String?>(null) }
    var renameId by remember { mutableStateOf<String?>(null) }
    var menuChat by remember { mutableStateOf<ChatItem?>(null) }
    var menuFolders by remember { mutableStateOf(false) }
    var selIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showArchive by remember { mutableStateOf(false) }
    var selMore by remember { mutableStateOf(false) }
    var leaveSel by remember { mutableStateOf(false) }
    var multiFolder by remember { mutableStateOf(false) }
    val lockedAll by ChannelsRepo.lockedList.collectAsState()
    val inLock = folderSel == "lock"
    BackHandler(enabled = selIds.isNotEmpty()) { selIds = emptySet() }
    BackHandler(enabled = showArchive && selIds.isEmpty()) { showArchive = false }
    LaunchedEffect(menuChat) { if (menuChat == null) menuFolders = false }
    var gq by remember { mutableStateOf("") }
    val sel = allFolders.firstOrNull { it.id == folderSel }

    LaunchedEffect(q, searching) { if (searching && q.trim().length >= 3) { kotlinx.coroutines.delay(400); ChannelsRepo.globalSearch(q.trim()) } else ChannelsRepo.globalResults.value = emptyList() }
    val archivedCount = all.count { it.archived }
    val shown = if (inLock) lockedAll.filter { q.isBlank() || it.title.contains(q, true) } else all.filter { (if (showArchive) it.archived else (!it.archived && (if (sel != null) it.id in sel.chatIds else (filter == null || it.kind == filter)))) && (q.isBlank() || it.title.contains(q, true)) }
        .sortedByDescending { it.id in pins }

    if (newFolder) NameDialog(tr("New folder", "নতুন ফোল্ডার"), "", { ChannelsRepo.addFolder(it); newFolder = false }, { newFolder = false })
    renameId?.let { rid ->
        val f = folders.firstOrNull { it.id == rid }
        if (f == null) renameId = null
        else NameDialog(tr("Rename", "নাম বদলান"), f.name, { ChannelsRepo.renameFolder(rid, it); renameId = null }, { renameId = null })
    }
    manageId?.let { mid ->
        val f = folders.firstOrNull { it.id == mid }
        if (f == null) manageId = null
        else GlassAlertDialog(
            onDismissRequest = { manageId = null },
            title = { Text(f.name) },
            text = {
                Column {
                    TextButton(onClick = { renameId = mid; manageId = null }) { Text(tr("Rename", "নাম বদলান")) }
                    TextButton(onClick = { ChannelsRepo.deleteFolder(mid); if (folderSel == mid) folderSel = null; manageId = null }) {
                        Text(tr("Delete folder", "ফোল্ডার মুছুন"), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { manageId = null }) { Text(tr("Close", "বন্ধ")) } }
        )
    }
    menuChat?.takeIf { !menuFolders }?.let { mc ->
        val leavable = mc.kind == ChatKind.CHANNEL || mc.kind == ChatKind.GROUP
        TgMsgMenu(emptyList(), {}, buildList {
            add(TgMenuItem(Lucide.Pin, if (mc.id in pins) tr("Unpin", "আনপিন") else tr("Pin", "পিন")) { ChannelsRepo.togglePin(mc.id); menuChat = null })
            add(TgMenuItem(if (mc.muted) Lucide.Bell else Lucide.BellOff, if (mc.muted) tr("Unmute", "আনমিউট") else tr("Mute", "মিউট")) { ChannelsRepo.setMute(mc.id, if (mc.muted) 0 else Int.MAX_VALUE); menuChat = null })
            add(TgMenuItem(Lucide.Plus, tr("Add to folder", "ফোল্ডারে যোগ")) { menuFolders = true })
            add(TgMenuItem(Lucide.Lock, if (inLock) tr("Unlock", "আনলক") else tr("Lock", "লক")) { ChannelsRepo.setLocked(listOf(mc.id), !inLock); menuChat = null })
            if (leavable) add(TgMenuItem(Lucide.LogOut, tr("Leave", "ছেড়ে যান"), true) { ChannelsRepo.leave(mc.id); menuChat = null })
        }) { menuChat = null }
    }
    menuChat?.takeIf { menuFolders }?.let { mc ->
        GlassAlertDialog(
            onDismissRequest = { menuChat = null },
            title = { Text(mc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = { ChannelsRepo.togglePin(mc.id) }) {
                        Text(if (mc.id in pins) tr("Unpin", "পিন সরান") else tr("Pin", "পিন করুন"))
                    }
                    TextButton(onClick = { ChannelsRepo.setMute(mc.id, if (mc.muted) 0 else Int.MAX_VALUE); menuChat = null }) {
                        Text(if (mc.muted) tr("Unmute", "আনমিউট") else tr("Mute", "মিউট"))
                    }
                    HorizontalDivider()
                    Text(tr("Local folders (this app only)", "লোকাল ফোল্ডার (শুধু এই অ্যাপে)"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                    if (folders.isEmpty()) Text(tr("No folders yet. Tap + above.", "কোনো ফোল্ডার নেই। ওপরে + চাপুন।"), fontSize = 14.sp)
                    folders.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable { ChannelsRepo.toggleInFolder(f.id, mc.id) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(mc.id in f.chatIds, { ChannelsRepo.toggleInFolder(f.id, mc.id) })
                            Text(f.name)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menuChat = null }) { Text(tr("Done", "শেষ")) } }
        )
    }

    if (selMore) TgMsgMenu(emptyList(), {}, buildList {
        add(TgMenuItem(Lucide.Plus, tr("Add to folder", "ফোল্ডারে যোগ")) { selMore = false; multiFolder = true })
        add(TgMenuItem(Lucide.LogOut, tr("Leave", "ছেড়ে যান"), true) { selMore = false; leaveSel = true })
    }) { selMore = false }
    if (multiFolder) GlassAlertDialog(
        onDismissRequest = { multiFolder = false },
        title = { Text(tr("Add ${selIds.size} chat(s) to folder", "${selIds.size}টি চ্যাট ফোল্ডারে যোগ")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (folders.isEmpty()) Text(tr("No folders yet. Tap + above.", "কোনো ফোল্ডার নেই। ওপরে + চাপুন।"), fontSize = 14.sp)
                folders.forEach { f ->
                    val allIn = selIds.isNotEmpty() && selIds.all { it in f.chatIds }
                    Row(Modifier.fillMaxWidth().clickable { ChannelsRepo.setInFolder(f.id, selIds.toList(), !allIn) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(allIn, { ChannelsRepo.setInFolder(f.id, selIds.toList(), !allIn) })
                        Text(f.name)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { multiFolder = false; selIds = emptySet() }) { Text(tr("Done", "শেষ")) } }
    )
    if (leaveSel) GlassAlertDialog(
        onDismissRequest = { leaveSel = false },
        title = { Text(tr("Leave ${selIds.size} chat(s)?", "${selIds.size}টি চ্যাট ছেড়ে যাবেন?")) },
        confirmButton = { TextButton(onClick = {
            all.filter { it.id in selIds && (it.kind == ChatKind.CHANNEL || it.kind == ChatKind.GROUP) }.forEach { ChannelsRepo.leave(it.id) }
            selIds = emptySet(); leaveSel = false
        }) { Text(tr("Leave", "ছেড়ে যান"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { leaveSel = false }) { Text(tr("Cancel", "বাতিল")) } }
    )

    val tg = tgPalette()
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().background(tg.header).statusBarsPadding()) {
            if (selIds.isNotEmpty()) Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val selItems = all.filter { it.id in selIds }
                TgIconButton(Lucide.X) { selIds = emptySet() }
                Text(selIds.size.toString(), Modifier.weight(1f).padding(start = 8.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                val allPinned = selIds.all { it in pins }
                TgIconButton(Lucide.Pin) { selIds.forEach { id -> if ((id in pins) == allPinned) ChannelsRepo.togglePin(id) } }
                val anyLoud = selItems.any { !it.muted }
                TgIconButton(if (anyLoud) Lucide.BellOff else Lucide.Bell) { selItems.forEach { ChannelsRepo.setMute(it.id, if (anyLoud) Int.MAX_VALUE else 0) }; selIds = emptySet() }
                TgIconButton(Lucide.Lock) { ChannelsRepo.setLocked(selIds.toList(), !inLock); selIds = emptySet() }
                TgIconButton(Lucide.CheckCheck) { selItems.forEach { ChannelsRepo.markRead(it.id) }; selIds = emptySet() }
                TgIconButton(if (showArchive) Lucide.ArrowUpToLine else Lucide.Archive) { selIds.forEach { ChannelsRepo.archive(it, !showArchive) }; selIds = emptySet() }
                TgIconButton(Lucide.MoreVertical) { selMore = true }
            } else if (searching) Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TgIconButton(Lucide.ArrowLeft) { searching = false; q = "" }
                val fr = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) { try { fr.requestFocus() } catch (_: Throwable) {} }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (q.isEmpty()) Text(tr("Search", "খুঁজুন"), color = tg.onHeaderSub, fontSize = 18.sp)
                    androidx.compose.foundation.text.BasicTextField(
                        q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(fr),
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 18.sp),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White)
                    )
                }
                if (q.isNotEmpty()) TgIconButton(Lucide.X) { q = "" }
            } else Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (showArchive) TgIconButton(Lucide.ArrowLeft) { showArchive = false }
                Text(if (showArchive) tr("Archived chats", "আর্কাইভ") else tr("Channels", "চ্যানেল"), Modifier.weight(1f).padding(start = if (showArchive) 8.dp else 16.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                TgIconButton(Lucide.Search) { searching = true }
            }
            if (!showArchive) Row(Modifier.horizontalScroll(rememberScrollState())) {
                TgTab(tr("Channels", "চ্যানেল"), sel == null && !inLock && filter == ChatKind.CHANNEL) { filter = ChatKind.CHANNEL; folderSel = null }
                TgTab(tr("Saved", "সেভড"), sel == null && !inLock && filter == ChatKind.SAVED) { filter = ChatKind.SAVED; folderSel = null }
                TgTab(tr("Groups", "গ্রুপ"), sel == null && !inLock && filter == ChatKind.GROUP) { filter = ChatKind.GROUP; folderSel = null }
                TgTab(tr("Chats", "চ্যাট"), sel == null && !inLock && filter == ChatKind.PRIVATE) { filter = ChatKind.PRIVATE; folderSel = null }
                TgTab(tr("All", "সব"), sel == null && !inLock && filter == null) { filter = null; folderSel = null }
                (tgF + folders).forEach { f ->
                    val synced = f.id.startsWith("tg:")
                    TgTab((if (synced) "☁ " else "") + f.name, sel?.id == f.id) { if (sel?.id == f.id) { if (!synced) manageId = f.id } else folderSel = f.id }
                }
                TgTab("+", false) { newFolder = true }
                TgTab(tr("Lock", "লক"), inLock) { folderSel = "lock"; showArchive = false }
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (loading && all.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (shown.isEmpty() && !(searching && globalRes.isNotEmpty())) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(tr("Nothing here", "কিছু নেই"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 0.dp, bottom = LocalNavInset.current)) {
                    if (!showArchive && !inLock && archivedCount > 0 && q.isBlank() && !searching) item(key = "arch") {
                        Row(Modifier.fillMaxWidth().clickable { showArchive = true }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(54.dp).clip(CircleShape).background(tg.sub.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) { LucideIcon(Lucide.Archive, iconSize = 26.dp, tint = Color.White) }
                            Text(tr("Archived chats", "আর্কাইভ"), Modifier.weight(1f).padding(start = 12.dp), fontWeight = FontWeight.Medium, fontSize = 16.sp, color = tg.text)
                            Text(archivedCount.toString(), fontSize = 14.sp, color = tg.sub)
                        }
                        androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 78.dp), thickness = 0.5.dp, color = tg.divider)
                    }
                    items(shown, key = { it.id }) { c ->
                        Row(
                            Modifier.fillMaxWidth().background(if (c.id in selIds) tg.accent.copy(alpha = 0.18f) else if (c.id in pins) tg.pinnedRow else Color.Transparent)
                                .combinedClickable(
                                    onClick = { if (selIds.isNotEmpty()) selIds = if (c.id in selIds) selIds - c.id else selIds + c.id else onOpen(c.id) },
                                    onLongClick = { selIds = if (c.id in selIds) selIds - c.id else selIds + c.id }).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box {
                                AvatarImage(c.photoFileId, c.title, 54)
                                if (c.id in selIds) Box(Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape).background(tg.accent).border(2.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) { LucideIcon(Lucide.Check, iconSize = 12.dp, tint = Color.White) }
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = tg.text, modifier = Modifier.weight(1f, fill = false))
                                    if (c.muted) { Spacer(Modifier.width(4.dp)); Text("🔇", fontSize = 12.sp) }
                                }
                                Spacer(Modifier.height(2.dp))
                                val dr = drafts[c.id]
                                if (dr != null) Row {
                                    Text(tr("Draft: ", "ড্রাফট: "), fontSize = 15.sp, color = MaterialTheme.colorScheme.error)
                                    Text(dr.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, color = tg.sub)
                                } else Text(
                                    c.preview.replace('\n', ' '), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontSize = 15.sp, lineHeight = 19.sp, color = tg.sub
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(timeLabel(c.date), fontSize = 12.sp, color = tg.sub)
                                if (c.unread == 0 && c.id in pins) {
                                    Spacer(Modifier.height(4.dp))
                                    LucideIcon(Lucide.Pin, iconSize = 16.dp, tint = tg.sub)
                                }
                                if (c.unread > 0) {
                                    Box(
                                        Modifier.padding(top = 4.dp).widthIn(min = 22.dp).height(22.dp).clip(RoundedCornerShape(11.dp))
                                            .background(if (c.muted) tg.badgeMuted else tg.accent).padding(horizontal = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) { Text(if (c.unread > 999) "999+" else c.unread.toString(), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White) }
                                }
                            }
                        }
                        androidx.compose.material3.HorizontalDivider(
                            Modifier.padding(start = 78.dp), thickness = 0.5.dp, color = tg.divider
                        )
                    }
                    val g = if (searching) globalRes.filter { gc -> shown.none { it.id == gc.id } } else emptyList()
                    if (g.isNotEmpty()) {
                        item(key = "gh") {
                            Text(tr("Global search", "গ্লোবাল সার্চ"), Modifier.fillMaxWidth().background(tg.gap).padding(horizontal = 16.dp, vertical = 8.dp),
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = tg.accent)
                        }
                        items(g, key = { "g" + it.id }) { c ->
                            Row(Modifier.fillMaxWidth().clickable { onOpen(c.id) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                AvatarImage(c.photoFileId, c.title, 54)
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = tg.text)
                                    Text(c.preview.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, color = tg.sub)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatScreen(chatId: Long, onBack: () -> Unit) {
    DisposableEffect(chatId) {
        ChannelsRepo.open(chatId)
        onDispose { ChannelsRepo.close(chatId) }
    }
    val chat = ChannelsRepo.chatById(chatId)
    val msgs by ChannelsRepo.messages.collectAsState()
    val pinnedMsg by ChannelsRepo.pinned.collectAsState()
    val loading by ChannelsRepo.msgLoading.collectAsState()
    val older by ChannelsRepo.hasOlder.collectAsState()
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf(ChannelsRepo.draftOf(chatId)) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val chatsAll by ChannelsRepo.chatList.collectAsState()
    var sheet by remember { mutableStateOf<Msg?>(null) }
    var replyTo by remember { mutableStateOf<Msg?>(null) }
    var editing by remember { mutableStateOf<Msg?>(null) }
    var fwd by remember { mutableStateOf<List<Msg>?>(null) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var showMedia by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var selText by remember { mutableStateOf<Msg?>(null) }
    var noQuoteText by remember { mutableStateOf<String?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var viewerStart by remember { mutableStateOf(0L) }
    var confirmDel by remember { mutableStateOf(false) }
    val jumped by ChannelsRepo.jumped.collectAsState()
    val jumpTarget by ChannelsRepo.jumpTarget.collectAsState()
    val lastRead by ChannelsRepo.lastRead.collectAsState()
    val unreadAtOpen by ChannelsRepo.unreadAtOpen.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(enabled = showSearch && selected.isEmpty()) { showSearch = false }
    val isChannel = chat?.kind == ChatKind.CHANNEL
    val tg = tgPalette()
    var info by remember(chatId) { mutableStateOf<ChannelsRepo.ChatInfo?>(null) }
    LaunchedEffect(chatId) { ChannelsRepo.loadInfo(chatId) { info = it } }
    LaunchedEffect(input, editing) { if (editing == null) ChannelsRepo.setDraft(chatId, input) }
    val prs by ChannelsRepo.postRights.collectAsState()
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { us ->
        if (us.isNotEmpty()) { ChannelsRepo.sendUris(ctx, us, replyTo?.id ?: 0L); replyTo = null }
    }
    var emojiOpen by remember { mutableStateOf(false) }
    var attachOpen by remember { mutableStateOf(false) }
    if (attachOpen) TgAttachSheet({ attachOpen = false }, { picker.launch(arrayOf("image/*", "video/*")) }, { picker.launch(arrayOf("*/*")) }, { picker.launch(arrayOf("audio/*")) })
    val canSendHere = ChannelsRepo.canSend(chatId)
    val byId = remember(msgs) { msgs.associateBy { it.id } }
    val albumOf: (Msg) -> List<Msg> = { x -> if (x.album != 0L) msgs.filter { it.album == x.album }.ifEmpty { listOf(x) } else listOf(x) }

    var headMenu by remember { mutableStateOf(false) }
    var leaveAsk by remember { mutableStateOf(false) }
    var folderAsk by remember { mutableStateOf(false) }
    val foldersAll by ChannelsRepo.folders.collectAsState()
    val pickDate: () -> Unit = {
        val c = java.util.Calendar.getInstance()
        android.app.DatePickerDialog(ctx, { _, y, mo, d ->
            val t = java.util.Calendar.getInstance().apply { clear(); set(y, mo, d, 0, 0, 0) }
            ChannelsRepo.jumpDate((t.timeInMillis / 1000L).toInt())
        }, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH)).show()
    }

    if (headMenu) {
        val ch = ChannelsRepo.chatById(chatId)
        val isCh = ch?.kind == ChatKind.CHANNEL
        TgMsgMenu(emptyList(), {}, buildList {
            if (ch != null) add(TgMenuItem(if (ch.muted) Lucide.Bell else Lucide.BellOff, if (ch.muted) tr("Unmute", "আনমিউট") else tr("Mute", "মিউট")) { ChannelsRepo.setMute(chatId, if (ch.muted) 0 else Int.MAX_VALUE); headMenu = false })
            add(TgMenuItem(Lucide.Search, tr("Search", "খুঁজুন")) { headMenu = false; showSearch = true })
            add(TgMenuItem(Lucide.Calendar, tr("Jump to date", "তারিখে যান")) { headMenu = false; pickDate() })
            add(TgMenuItem(Lucide.ArrowUpToLine, if (isCh) tr("View the earliest news", "সবচেয়ে পুরনো পোস্ট দেখুন") else tr("Go to first message", "প্রথম মেসেজে যান")) { headMenu = false; ChannelsRepo.jumpDate(1) })
            add(TgMenuItem(Lucide.FolderIcon, tr("Add to chat folder", "ফোল্ডারে যোগ করুন")) { headMenu = false; folderAsk = true })
            add(TgMenuItem(Lucide.Flag, tr("Report", "রিপোর্ট")) {
                headMenu = false
                ChannelsRepo.reportChat(chatId) { err -> android.widget.Toast.makeText(ctx, err ?: tr("Report sent", "রিপোর্ট পাঠানো হয়েছে"), android.widget.Toast.LENGTH_LONG).show() }
            })
            add(TgMenuItem(Lucide.Trash, tr("Clear cache", "ক্যাশ মুছুন")) {
                headMenu = false
                ChannelsRepo.clearChatCache(chatId) { android.widget.Toast.makeText(ctx, tr("Cache cleared", "ক্যাশ মোছা হয়েছে"), android.widget.Toast.LENGTH_SHORT).show() }
            })
            if (ch != null && (ch.kind == ChatKind.CHANNEL || ch.kind == ChatKind.GROUP)) add(TgMenuItem(Lucide.LogOut, if (isCh) tr("Leave channel", "চ্যানেল ছাড়ুন") else tr("Leave group", "গ্রুপ ছাড়ুন"), true) { headMenu = false; leaveAsk = true })
        }) { headMenu = false }
    }
    if (leaveAsk) GlassAlertDialog(
        onDismissRequest = { leaveAsk = false },
        title = { Text(tr("Leave?", "ছেড়ে যাবেন?")) },
        confirmButton = { TextButton(onClick = { leaveAsk = false; ChannelsRepo.leave(chatId); onBack() }) { Text(tr("Leave", "ছাড়ুন"), color = Color(0xFFE53935)) } },
        dismissButton = { TextButton(onClick = { leaveAsk = false }) { Text(tr("Cancel", "বাতিল")) } }
    )
    if (folderAsk) GlassAlertDialog(
        onDismissRequest = { folderAsk = false },
        title = { Text(tr("Add to chat folder", "ফোল্ডারে যোগ করুন")) },
        text = {
            Column {
                if (foldersAll.isEmpty()) Text(tr("No folders yet. Create one from the list's + tab.", "কোনো ফোল্ডার নেই। লিস্টের + ট্যাব থেকে বানান।"))
                foldersAll.forEach { f ->
                    Row(Modifier.fillMaxWidth().clickable { ChannelsRepo.toggleInFolder(f.id, chatId) }, verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(chatId in f.chatIds, { ChannelsRepo.toggleInFolder(f.id, chatId) })
                        Text(f.name)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { folderAsk = false }) { Text(tr("Done", "শেষ")) } }
    )

    // চ্যাটের ভেতরেই Telegram-স্টাইল সার্চ: কাউন্টার + উপর/নিচ তীর, চ্যাট দৃশ্যমান থাকে
    var sq by remember { mutableStateOf("") }
    var sIdx by remember { mutableStateOf(0) }
    val sres by ChannelsRepo.searchResults.collectAsState()
    val sFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(showSearch) {
        if (showSearch) { try { sFocus.requestFocus() } catch (_: Throwable) {} }
        else { sq = ""; sIdx = 0; ChannelsRepo.searchResults.value = emptyList() }
    }
    LaunchedEffect(sq, showSearch) { if (showSearch) { kotlinx.coroutines.delay(350); sIdx = 0; ChannelsRepo.searchChat(sq) } }
    val hitId = if (showSearch) sres.getOrNull(sIdx)?.id ?: 0L else 0L
    LaunchedEffect(hitId) { if (hitId != 0L) { if (byId.containsKey(hitId)) ChannelsRepo.jumpTarget.value = hitId else ChannelsRepo.jumpTo(hitId) } }

    sheet?.let { m ->
        var emojis by remember(m.id) { mutableStateOf<List<String>?>(null) }
        LaunchedEffect(m.id) { ChannelsRepo.availableReactions(m) { emojis = it } }
        fun clip(txt: String, toast: String) {
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("", txt))
            android.widget.Toast.makeText(ctx, toast, android.widget.Toast.LENGTH_SHORT).show()
        }
        val items = buildList {
            if (canSendHere) add(TgMenuItem(Lucide.Reply, tr("Reply", "রিপ্লাই")) { replyTo = m; editing = null; sheet = null })
            if (m.text.isNotBlank()) add(TgMenuItem(Lucide.Copy, tr("Copy", "কপি")) { clip(m.text, tr("Copied", "কপি হয়েছে")); sheet = null })
            add(TgMenuItem(Lucide.Pin, if (pinnedMsg?.id == m.id) tr("Unpin", "আনপিন") else tr("Pin", "পিন")) { ChannelsRepo.pin(m, pinnedMsg?.id != m.id); sheet = null })
            add(TgMenuItem(Lucide.LinkChain, tr("Copy link", "লিংক কপি")) {
                ChannelsRepo.messageLink(m) { l ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (l != null) clip(l, tr("Link copied", "লিংক কপি হয়েছে"))
                        else android.widget.Toast.makeText(ctx, tr("No link available", "লিংক পাওয়া যায়নি"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                sheet = null
            })
            if (m.text.isNotBlank()) add(TgMenuItem(Lucide.TextT, tr("Select text", "লেখা সিলেক্ট")) { selText = m; sheet = null })
            add(TgMenuItem(Lucide.CornerUpRight, tr("Forward", "ফরওয়ার্ড")) { fwd = albumOf(m); sheet = null })
            if (m.kind != MsgKind.TEXT) add(TgMenuItem(Lucide.Cloud, tr("Save to Drive", "ড্রাইভে সেভ")) { ChannelsRepo.saveToDrive(albumOf(m)); sheet = null })
            add(TgMenuItem(Lucide.CheckCircle, tr("Select", "সিলেক্ট")) { selected = albumOf(m).map { it.id }.toSet(); sheet = null })
            if (m.outgoing && canSendHere && m.kind != MsgKind.OTHER) add(TgMenuItem(Lucide.Pencil, tr("Edit", "এডিট")) { editing = m; replyTo = null; input = m.text; sheet = null })
            add(TgMenuItem(Lucide.Trash, tr("Delete", "ডিলিট"), true) { ChannelsRepo.deleteMsgs(listOf(m)); sheet = null })
        }
        TgMsgMenu(if (emojis?.isEmpty() == true) emptyList() else (emojis ?: listOf("👍", "❤️", "🔥", "🥰", "👏", "😁", "🎉")), { e -> ChannelsRepo.react(m, e); sheet = null }, items) { sheet = null }
    }
    if (confirmDel) GlassAlertDialog(
        onDismissRequest = { confirmDel = false },
        title = { Text(tr("Delete ${selected.size} message(s)?", "${selected.size}টি মেসেজ ডিলিট করবেন?")) },
        confirmButton = {
            TextButton(onClick = {
                ChannelsRepo.deleteMsgs(msgs.filter { it.id in selected }); selected = emptySet(); confirmDel = false
            }) { Text(tr("Delete", "ডিলিট"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmDel = false }) { Text(tr("Cancel", "বাতিল")) } }
    )
    fwd?.let { ms -> ForwardFlow(ms) { fwd = null; selected = emptySet() } }
    selText?.let { m ->
        SelectTextDialog(m, onForward = { fwd = listOf(m); selText = null }, onNoQuote = { t -> noQuoteText = t; selText = null }, onClose = { selText = null })
    }
    noQuoteText?.let { t ->
        val chatsAll2 = chatsAll
        GlassAlertDialog(
            onDismissRequest = { noQuoteText = null },
            title = { Text(tr("NoQuote Forward to", "নো-কোট ফরওয়ার্ড")) },
            text = {
                LazyColumn(Modifier.height(320.dp)) {
                    items(chatsAll2, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().clickable { ChannelsRepo.sendTextTo(c.id, t); noQuoteText = null }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            AvatarImage(c.photoFileId, c.title, 36); Spacer(Modifier.width(10.dp)); Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { noQuoteText = null }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }

    if (showEdit) { EditChatScreen(chatId, { showEdit = false }) { showEdit = false; showMedia = false; onBack() }; return }
    if (showMedia) { SharedMediaScreen(chatId, { showMedia = false }, { showMedia = false; showSearch = true }) { ChannelInfoHeader(chatId, { showMedia = false; showSearch = true }, { showMedia = false; onBack() }, { showEdit = true }) }; return }
    if (viewerStart != 0L) ChannelPhotoViewer(msgs.filter { it.kind == MsgKind.PHOTO }, viewerStart) { viewerStart = 0L }

    // reverseLayout: সূচক ০ = সবচেয়ে নতুন মেসেজ (নিচে)
    val entries = remember(msgs) { groupAlbums(msgs.asReversed()) }
    val nearTop by remember {
        androidx.compose.runtime.derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearTop, older, msgs.size) { if (nearTop && older && msgs.isNotEmpty()) ChannelsRepo.loadOlder() }
    val nearBottom by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex <= 2 } }
    LaunchedEffect(nearBottom, jumped, msgs.size) { if (nearBottom && jumped && msgs.isNotEmpty()) ChannelsRepo.loadNewer() }
    LaunchedEffect(msgs.lastOrNull()?.id) {
        if (!jumped && listState.firstVisibleItemIndex <= 1) listState.scrollToItem(0)
    }
    LaunchedEffect(jumpTarget, entries) {
        if (jumpTarget != 0L) {
            val idx = entries.indexOfFirst { g -> g.any { it.id == jumpTarget } }
            if (idx >= 0) { listState.scrollToItem(idx, -(listState.layoutInfo.viewportSize.height * 0.6f).toInt()); ChannelsRepo.jumpTarget.value = 0L }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        modifier = Modifier.imePadding(),
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets.navigationBars,
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(tg.surface).navigationBarsPadding()) {
              if (showSearch) {
                Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (sq.isBlank()) "" else if (sres.isEmpty()) tr("No results", "কিছু পাওয়া যায়নি") else tr("${sIdx + 1} of ${sres.size}", "${sres.size}টির মধ্যে ${sIdx + 1}"),
                        Modifier.weight(1f), fontSize = 15.sp, color = tg.sub
                    )
                    TgIconButtonTint(Lucide.ChevronUp, tg.accent) { if (sIdx < sres.size - 1) sIdx++ }
                    TgIconButtonTint(Lucide.ChevronDown, tg.accent) { if (sIdx > 0) sIdx-- }
                }
              } else if (selected.isNotEmpty()) {
                val selMs = msgs.filter { it.id in selected }
                Row(Modifier.fillMaxWidth()) {
                    Row(Modifier.weight(1f).height(52.dp).clickable { fwd = selMs }, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        LucideIcon(Lucide.CornerUpRight, tint = tg.accent)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Forward ${selMs.size}", "ফরওয়ার্ড ${selMs.size}"), color = tg.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Row(Modifier.weight(1f).height(52.dp).clickable { ChannelsRepo.saveToDrive(selMs); selected = emptySet() }, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        LucideIcon(Lucide.Cloud, tint = tg.accent)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Drive", "ড্রাইভ"), color = tg.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (canSendHere || selMs.all { it.outgoing }) Row(Modifier.weight(1f).height(52.dp).clickable { confirmDel = true }, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        LucideIcon(Lucide.Trash, tint = Color(0xFFE53935))
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Delete ${selMs.size}", "ডিলিট ${selMs.size}"), color = Color(0xFFE53935), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
              } else if (canSendHere) {
                val banner = editing ?: replyTo
                if (banner != null) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.dp).height(32.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (editing != null) tr("Edit message", "মেসেজ এডিট") else tr("Reply", "রিপ্লাই"),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text(snippet(banner), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { val wasEdit = editing != null; replyTo = null; editing = null; if (wasEdit) input = "" }) { LucideIcon(Lucide.X) }
                }
                Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable { emojiOpen = !emojiOpen }, contentAlignment = Alignment.Center) { LucideIcon(Lucide.Smile, tint = if (emojiOpen) tg.accent else tg.sub) }
                    Box(Modifier.weight(1f).heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                        if (input.isEmpty()) Text(tr("Message", "মেসেজ"), color = tg.sub, fontSize = 17.sp)
                        androidx.compose.foundation.text.BasicTextField(
                            input, { input = it }, modifier = Modifier.fillMaxWidth(), maxLines = 6,
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp, color = tg.text),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(tg.accent)
                        )
                    }
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable { attachOpen = true }, contentAlignment = Alignment.Center) { LucideIcon(Lucide.Plus, tint = tg.sub) }
                    Box(
                        Modifier.size(44.dp).clip(CircleShape)
                            .background(tg.accent.copy(alpha = if (input.isNotBlank()) 1f else 0.4f))
                            .clickable(enabled = input.isNotBlank()) {
                                val e = editing
                                if (e != null) ChannelsRepo.edit(e, input) else ChannelsRepo.sendText(input, replyTo?.id ?: 0L)
                                input = ""; editing = null; replyTo = null
                            },
                        contentAlignment = Alignment.Center
                    ) { LucideIcon(if (editing != null) Lucide.Check else Lucide.ArrowUp, tint = Color.White) }
                }
                if (emojiOpen) TgEmojiPanel { input += it }
              } else if (chat != null) {
                Box(Modifier.fillMaxWidth().height(48.dp).clickable { ChannelsRepo.setMute(chatId, if (chat.muted) 0 else Int.MAX_VALUE) }, contentAlignment = Alignment.Center) {
                    Text(if (chat.muted) tr("UNMUTE", "আনমিউট") else tr("MUTE", "মিউট"), color = tg.accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
              }
            }
        }
    ) { p ->
        Column(Modifier.padding(p).fillMaxSize()) {
        if (showSearch) TgHeaderBar {
            TgIconButton(Lucide.ArrowLeft) { showSearch = false }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (sq.isEmpty()) Text(tr("Search", "খুঁজুন"), color = tg.onHeaderSub, fontSize = 18.sp)
                androidx.compose.foundation.text.BasicTextField(
                    sq, { sq = it }, singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(sFocus),
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 18.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White)
                )
            }
            if (sq.isNotEmpty()) TgIconButton(Lucide.X) { sq = "" }
        } else TgHeaderBar {
            TgIconButton(if (selected.isNotEmpty()) Lucide.X else Lucide.ArrowLeft) { if (selected.isNotEmpty()) selected = emptySet() else onBack() }
            if (selected.isNotEmpty()) {
                Text(tr("${selected.size} selected", "${selected.size}টি সিলেক্টেড"), Modifier.weight(1f).padding(start = 8.dp), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                TgIconButton(Lucide.Download) { ChannelsRepo.saveMany(msgs.filter { it.id in selected }); selected = emptySet() }
                TgIconButton(Lucide.Copy) {
                    val txt = msgs.filter { it.id in selected && it.text.isNotBlank() }.sortedBy { it.id }.joinToString("\n\n") { it.text }
                    if (txt.isNotEmpty()) {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("", txt))
                        android.widget.Toast.makeText(ctx, tr("Copied", "কপি হয়েছে"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                    selected = emptySet()
                }
            } else {
                Row(Modifier.weight(1f).clickable { showMedia = true }.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (chat != null) AvatarImage(chat.photoFileId, chat.title, 40)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(chat?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        val mem = info?.members ?: 0
                        Text(
                            if (mem > 0) "%,d".format(mem).replace(',', ' ') + " " + (if (isChannel) tr("subscribers", "সাবস্ক্রাইবার") else tr("members", "সদস্য"))
                            else when (chat?.kind) {
                                ChatKind.CHANNEL -> tr("channel", "চ্যানেল")
                                ChatKind.GROUP -> tr("group", "গ্রুপ")
                                ChatKind.SAVED -> tr("saved messages", "সেভড মেসেজ")
                                else -> tr("chat", "চ্যাট")
                            }, fontSize = 13.sp, maxLines = 1, color = tg.onHeaderSub
                        )
                    }
                }
                TgIconButton(Lucide.MoreVertical) { headMenu = true }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(tg.wall)) {
            LazyColumn(
                Modifier.fillMaxSize(), state = listState, reverseLayout = true,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp + (if (pinnedMsg != null) 46.dp else 0.dp), bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(entries.size, key = { entries[it].first().id }) { i ->
                    val grp = entries[i]
                    val m = grp.firstOrNull { it.text.isNotBlank() } ?: grp.first()
                    val next = entries.getOrNull(i + 1)?.last()   // সময়ে আগের মেসেজ
                    val ids = grp.map { it.id }
                    Column {
                        if (next == null || dayKey(next.date) != dayKey(grp.first().date)) DateChip(grp.first().date) { pickDate() }
                        if (unreadAtOpen > 0 && grp.first().id > lastRead && (next == null || next.id <= lastRead)) UnreadDivider(unreadAtOpen)
                        val pick = { selected = if (ids.all { it in selected }) selected - ids.toSet() else selected + ids }
                        Bubble(m, isChannel, byId[m.replyTo], { if (selected.isEmpty()) sheet = m else pick() }, { e -> ChannelsRepo.react(m, e) },
                            selecting = selected.isNotEmpty(), picked = ids.all { it in selected } || (hitId != 0L && hitId in ids), onPick = pick,
                            album = grp, onOpenMedia = { x -> viewerStart = x.id },
                            onSwipeReply = if (canSendHere) ({ replyTo = m; editing = null }) else null, onForward = { fwd = grp },
                            onReplyClick = { id -> if (byId.containsKey(id)) ChannelsRepo.jumpTarget.value = id else ChannelsRepo.jumpTo(id) })
                    }
                }
                if (loading && msgs.isNotEmpty()) item { Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp)) } }
            }
            if (loading && msgs.isEmpty()) CircularProgressIndicator(Modifier.align(Alignment.Center))
            pinnedMsg?.let { pm ->
                Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().background(tg.surface)
                        .clickable { if (byId.containsKey(pm.id)) ChannelsRepo.jumpTarget.value = pm.id else ChannelsRepo.jumpTo(pm.id) }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.width(3.dp).height(30.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(tr("Pinned message", "পিন করা মেসেজ"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text(snippet(pm), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                    }
                }
            }
            // সর্বশেষে যাওয়ার বাটন (অপঠিত সংখ্যাসহ)
            val awayFromEnd by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex > 3 } }
            if (jumped || awayFromEnd) Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp).size(46.dp).clip(CircleShape)
                    .background(tg.surface).border(1.dp, if (LocalIsDark.current) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.1f), CircleShape)
                    .clickable { if (jumped) ChannelsRepo.open(chatId, false) else scope.launch { listState.animateScrollToItem(0) } },
                contentAlignment = Alignment.Center
            ) {
                LucideIcon(Lucide.ArrowDown)
                if (unreadAtOpen > 0 && !jumped) Text(
                    unreadAtOpen.toString(), fontSize = 10.sp, color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.TopEnd).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
        }
    }
}

@Composable
private fun ForwardFlow(ms: List<Msg>, onDone: () -> Unit) {
    val chatsAll by ChannelsRepo.chatList.collectAsState()
    var targets by remember { mutableStateOf(listOf<ChatItem>()) }
    var step2 by remember { mutableStateOf(false) }
    var hideSender by remember { mutableStateOf(false) }
    var hideCaption by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    if (!step2) {
        GlassAlertDialog(
            onDismissRequest = onDone,
            title = { Text(tr("Forward to", "এখানে ফরওয়ার্ড করুন")) },
            text = {
                Column {
                    OutlinedTextField(q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), placeholder = { Text(tr("Search", "খুঁজুন")) })
                    LazyColumn(Modifier.height(320.dp)) {
                        items(chatsAll.filter { q.isBlank() || it.title.contains(q, true) }, key = { it.id }) { c ->
                            val on = targets.any { it.id == c.id }
                            Row(
                                Modifier.fillMaxWidth().background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                                    .clickable { targets = if (on) targets.filter { it.id != c.id } else targets + c }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AvatarImage(c.photoFileId, c.title, 36)
                                Spacer(Modifier.width(10.dp))
                                Text(c.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (on) LucideIcon(Lucide.Check, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { step2 = true }, enabled = targets.isNotEmpty()) { Text(tr("Next (${targets.size})", "পরবর্তী (${targets.size})")) } },
            dismissButton = { TextButton(onClick = onDone) { Text(tr("Cancel", "বাতিল")) } }
        )
    } else {
        GlassAlertDialog(
            onDismissRequest = onDone,
            title = { Text(targets.joinToString(", ") { it.title }, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 16.sp) },
            text = {
                Column {
                    Text(tr("${ms.size} message(s)", "${ms.size}টি মেসেজ") + if (ms.size > 100) tr(" — sent in batches automatically", " — নিজে থেকে ভেঙে পাঠানো হবে") else "",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Hide sender name", "সেন্ডারের নাম লুকান"), Modifier.weight(1f))
                        androidx.compose.material3.Switch(hideSender || hideCaption, { hideSender = it; if (!it) hideCaption = false })
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Hide caption", "ক্যাপশন লুকান"), Modifier.weight(1f))
                        androidx.compose.material3.Switch(hideCaption, { hideCaption = it; if (it) hideSender = true })
                    }
                    ActionRow(tr("Change recipient", "প্রাপক বদলান")) { step2 = false }
                }
            },
            confirmButton = {
                TextButton(onClick = { ChannelsRepo.forward(ms, targets.map { it.id }, hideSender, hideCaption); onDone() }) { Text(tr("Apply changes & send", "পরিবর্তন প্রয়োগ করে পাঠান")) }
            },
            dismissButton = { TextButton(onClick = onDone) { Text(tr("Cancel", "বাতিল")) } }
        )
    }
}

/** লেখা সিলেক্ট: Copy / Save / Forward / NoQuote Forward */
@Composable
private fun SelectTextDialog(m: Msg, onForward: () -> Unit, onNoQuote: (String) -> Unit, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var copyCb by remember { mutableStateOf<(() -> Unit)?>(null) }
    val bar = remember {
        object : androidx.compose.ui.platform.TextToolbar {
            override var status = androidx.compose.ui.platform.TextToolbarStatus.Hidden
            override fun hide() { status = androidx.compose.ui.platform.TextToolbarStatus.Hidden; copyCb = null }
            override fun showMenu(rect: androidx.compose.ui.geometry.Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
                status = androidx.compose.ui.platform.TextToolbarStatus.Shown; copyCb = onCopyRequested
            }
        }
    }
    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    fun picked(): String {
        val cb = copyCb ?: return m.text
        val old = cm.primaryClip
        cb()
        val t = cm.primaryClip?.getItemAt(0)?.text?.toString()
        if (old != null) cm.setPrimaryClip(old)
        return if (t.isNullOrBlank()) m.text else t
    }
    GlassAlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("Select text", "লেখা সিলেক্ট")) },
        text = {
            Column {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalTextToolbar provides bar) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(m.text, fontSize = 16.sp, modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf<Pair<String, () -> Unit>>(
                        tr("Copy", "কপি") to { val t = picked(); cm.setPrimaryClip(android.content.ClipData.newPlainText("", t)); android.widget.Toast.makeText(ctx, tr("Copied", "কপি হয়েছে"), android.widget.Toast.LENGTH_SHORT).show() },
                        tr("Save", "সেভ") to { ChannelsRepo.saveTextToSaved(picked()) },
                        tr("Forward", "ফরওয়ার্ড") to { onForward() },
                        tr("NoQuote Forward", "নো-কোট ফরওয়ার্ড") to { onNoQuote(picked()) }
                    ).forEach { (l, a) ->
                        Text(l, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)).clickable { a() }.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                }
                Text(tr("Tip: long-press text to select a part; no selection = whole message", "টিপ: অংশ বেছে নিতে লেখায় চেপে ধরুন; কিছু না বাছলে পুরো মেসেজ"),
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("Close", "বন্ধ")) } }
    )
}

@Composable
private fun ChannelInfoHeader(chatId: Long, onSearch: () -> Unit, onLeave: () -> Unit, onEdit: () -> Unit) {
    val manageSet by ChannelsRepo.manage.collectAsState()
    var info by remember(chatId) { mutableStateOf<ChannelsRepo.ChatInfo?>(null) }
    LaunchedEffect(chatId) { ChannelsRepo.loadInfo(chatId) { info = it } }
    val i = info
    val chatsTick by ChannelsRepo.chatList.collectAsState()
    var notifDlg by remember { mutableStateOf(false) }
    val ns = remember(chatsTick) { ChannelsRepo.notifOf(chatId) }
    if (notifDlg && ns != null) GlassAlertDialog(
        onDismissRequest = { notifDlg = false },
        title = { Text(tr("Notifications", "নোটিফিকেশন")) },
        text = {
            Column {
                ActionRow(tr("Unmute", "আনমিউট")) { ChannelsRepo.setMute(chatId, 0) }
                ActionRow(tr("Mute for 1 hour", "১ ঘণ্টা মিউট")) { ChannelsRepo.setMute(chatId, 3600) }
                ActionRow(tr("Mute for 8 hours", "৮ ঘণ্টা মিউট")) { ChannelsRepo.setMute(chatId, 8 * 3600) }
                ActionRow(tr("Mute for 2 days", "২ দিন মিউট")) { ChannelsRepo.setMute(chatId, 2 * 86400) }
                ActionRow(tr("Mute forever", "চিরতরে মিউট")) { ChannelsRepo.setMute(chatId, 366 * 86400) }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Show message preview", "মেসেজ প্রিভিউ দেখান"), Modifier.weight(1f))
                    androidx.compose.material3.Switch(ns.showPreview || ns.useDefaultShowPreview, { ChannelsRepo.setShowPreview(chatId, it) })
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Mute pinned message alerts", "পিন করা মেসেজের নোটিফিকেশন বন্ধ"), Modifier.weight(1f))
                    androidx.compose.material3.Switch(!ns.useDefaultDisablePinnedMessageNotifications && ns.disablePinnedMessageNotifications, { ChannelsRepo.setMutePinned(chatId, it) })
                }
            }
        },
        confirmButton = { TextButton(onClick = { notifDlg = false }) { Text(tr("Close", "বন্ধ")) } }
    )
    val tg = tgPalette()
    val ctxP = androidx.compose.ui.platform.LocalContext.current
    val chatNow = ChannelsRepo.chatById(chatId)
    val muted = chatNow?.muted ?: false
    var leaveDlg by remember { mutableStateOf(false) }
    if (leaveDlg) GlassAlertDialog(
        onDismissRequest = { leaveDlg = false },
        title = { Text(tr("Leave?", "ছেড়ে যাবেন?")) },
        confirmButton = { TextButton(onClick = { leaveDlg = false; ChannelsRepo.leave(chatId); onLeave() }) { Text(tr("Leave", "ছাড়ুন"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { leaveDlg = false }) { Text(tr("Cancel", "বাতিল")) } }
    )
    fun copy(txt: String) {
        val cm = ctxP.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("", txt))
        android.widget.Toast.makeText(ctxP, tr("Copied", "কপি হয়েছে"), android.widget.Toast.LENGTH_SHORT).show()
    }
    Column(Modifier.fillMaxWidth().background(tg.surface)) {
        Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (i != null) {
                var bigPic by remember { mutableStateOf(false) }
                if (bigPic) ProfilePhotoViewer(chatId, i.title) { bigPic = false }
                Box(Modifier.clip(CircleShape).clickable { if (ChannelsRepo.bigPhotoId(chatId) != 0) bigPic = true }) { AvatarImage(i.photoFileId, i.title, 96) }
                Text(i.title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = tg.text, modifier = Modifier.padding(top = 10.dp, start = 16.dp, end = 16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (i.members > 0) Text(
                    "%,d".format(i.members).replace(',', ' ') + " " + (if (i.kind == ChatKind.CHANNEL) tr("subscribers", "সাবস্ক্রাইবার") else tr("members", "সদস্য")),
                    fontSize = 14.sp, color = tg.sub
                )
            } else CircularProgressIndicator(Modifier.size(24.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TgAction(if (muted) Lucide.Bell else Lucide.BellOff, if (muted) tr("Unmute", "আনমিউট") else tr("Mute", "মিউট")) { ChannelsRepo.setMute(chatId, if (muted) 0 else Int.MAX_VALUE) }
            if (chatId in manageSet) TgAction(Lucide.Pencil, tr("Edit", "এডিট")) { onEdit() }
            TgAction(Lucide.Search, tr("Search", "খুঁজুন")) { onSearch() }
            if (i != null && i.link.isNotBlank()) TgAction(Lucide.Share, tr("Share", "শেয়ার")) {
                try {
                    val it2 = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, "https://t.me/" + i.link)
                    ctxP.startActivity(android.content.Intent.createChooser(it2, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Throwable) {}
            }
            if (i != null && (i.kind == ChatKind.CHANNEL || i.kind == ChatKind.GROUP)) TgAction(Lucide.LogOut, tr("Leave", "ছাড়ুন")) { leaveDlg = true }
        }
        Spacer(Modifier.height(8.dp))
        if (i != null && i.desc.isNotBlank()) TgInfo(tr("About", "বিবরণ"), i.desc) { copy(i.desc) }
        if (i != null && i.link.isNotBlank()) TgInfo(tr("Link", "লিংক"), "t.me/" + i.link) { copy("https://t.me/" + i.link) }
        TgInfo(tr("Notifications", "নোটিফিকেশন"), if ((ns?.muteFor ?: 0) > 0) tr("Muted", "মিউট") else tr("On", "চালু")) { notifDlg = true }
    }
    Box(Modifier.fillMaxWidth().height(8.dp).background(tg.gap))
}

private fun dayKey(sec: Int): Int = (sec + java.util.TimeZone.getDefault().getOffset(sec * 1000L) / 1000) / 86400

@Composable
private fun DateChip(sec: Int, onClick: () -> Unit = {}) {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(sec * 1000L)),
            fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color.White,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x66000000)).clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}

private fun snippet(m: Msg): String = m.text.ifBlank {
    when (m.kind) {
        MsgKind.PHOTO -> "📷 Photo"
        MsgKind.VIDEO -> "🎥 Video"
        MsgKind.AUDIO -> "🎵 Audio"
        MsgKind.DOC -> "📄 " + m.fileName
        else -> "Message"
    }
}.replace('\n', ' ')

@Composable
private fun ActionRow(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label, fontSize = 16.sp,
        color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 4.dp)
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: Msg, isChannel: Boolean, reply: Msg?, onLong: () -> Unit, onReact: (String) -> Unit,
                   selecting: Boolean = false, picked: Boolean = false, onPick: () -> Unit = {},
                   album: List<Msg> = emptyList(), onOpenMedia: (Msg) -> Unit = {}, onReplyClick: (Long) -> Unit = {},
                   onSwipeReply: (() -> Unit)? = null, onForward: () -> Unit = {}) {
    val mine = m.outgoing && !isChannel
    var dragX by remember { mutableStateOf(0f) }
    val ctxB = androidx.compose.ui.platform.LocalContext.current
    var linkSheet by remember { mutableStateOf<String?>(null) }
    linkSheet?.let { url ->
        GlassAlertDialog(
            onDismissRequest = { linkSheet = null },
            title = { Text(url, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp) },
            text = {
                Column {
                    ActionRow(tr("Open link", "লিংক খুলুন")) {
                        try {
                            val u = if (url.startsWith("http")) url else "https://$url"
                            ctxB.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Throwable) {}
                        linkSheet = null
                    }
                    ActionRow(tr("Copy link", "লিংক কপি")) {
                        val cm = ctxB.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("", url))
                        android.widget.Toast.makeText(ctxB, tr("Link copied", "লিংক কপি হয়েছে"), android.widget.Toast.LENGTH_SHORT).show()
                        linkSheet = null
                    }
                }
            },
            confirmButton = { TextButton(onClick = { linkSheet = null }) { Text(tr("Close", "বন্ধ")) } }
        )
    }
    val tg = tgPalette()
    val tailShape = remember(mine) { TgBubbleShape(if (mine) 1 else -1) }
    val cardBg = if (mine) tg.bubbleOut else tg.bubbleIn
    Box(Modifier.fillMaxWidth()) {
    Row(
        Modifier.fillMaxWidth().background(if (picked) tg.accent.copy(alpha = 0.18f) else Color.Transparent).padding(start = if (selecting) 34.dp else 0.dp)
            .then(if (onSwipeReply != null && !selecting) Modifier.pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = { if (dragX < -70f) onSwipeReply(); dragX = 0f },
                    onDragCancel = { dragX = 0f }
                ) { change, dx ->
                    change.consume()
                    dragX = (dragX + dx).coerceIn(-110f, 0f)
                }
            } else Modifier)
            .offset { androidx.compose.ui.unit.IntOffset(dragX.toInt(), 0) },
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Column(
            Modifier.then(if (isChannel) Modifier.weight(1f, fill = false) else Modifier).padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp).widthIn(max = 320.dp).background(cardBg, tailShape).clip(RoundedCornerShape(14.dp))
                .combinedClickable(onLongClick = onLong, onDoubleClick = { if (!selecting) onReact("👍") }, onClick = {}).padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            if (m.sender.isNotEmpty()) Text(m.sender, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            if (m.replyTo != 0L) Row(
                Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                    .clickable { onReplyClick(m.replyTo) }.height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            ) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                Column(Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
                    val rs = reply?.sender.orEmpty()
                    if (rs.isNotEmpty()) Text(rs, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(reply?.let { snippet(it) } ?: tr("Message", "মেসেজ"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            when (m.kind) {
                MsgKind.PHOTO, MsgKind.VIDEO ->
                    if (album.size > 1) {
                        AlbumBlock(album, onOpenMedia, isChannel)
                        if (m.text.isNotBlank()) LinkText(m.text, androidx.compose.ui.text.TextStyle(fontSize = 15.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface), Modifier.padding(top = 4.dp), onLong, { linkSheet = it }, m.links)
                    } else MediaBlock(m, isChannel, onLong, onOpenMedia) { linkSheet = it }   // ক্যাপশনসহ
                MsgKind.AUDIO, MsgKind.DOC -> FileBlock(m, onLong)
                MsgKind.OTHER -> Text(tr("Unsupported message", "এই মেসেজ সমর্থিত নয়"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> {}
            }
            if (m.text.isNotBlank() && m.kind != MsgKind.PHOTO && m.kind != MsgKind.VIDEO) LinkText(m.text, androidx.compose.ui.text.TextStyle(fontSize = 15.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface), Modifier, onLong, { linkSheet = it }, m.links)
            m.buttons.forEach { row ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { (label, url) ->
                        Text(label, Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                            .clickable {
                                try {
                                    val u = if (url.startsWith("http") || url.contains("://")) url else "https://$url"
                                    ctxB.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (_: Throwable) {}
                            }.padding(vertical = 9.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (m.lpUrl.isNotEmpty() && m.kind == MsgKind.TEXT) LinkCard(m)
            if (m.reactions.isNotEmpty()) Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                m.reactions.forEach { r ->
                    Text(
                        tgEmoji(r.emoji) + " " + r.count, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (r.chosen) Color.White else tg.accent,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(if (r.chosen) tg.accent else tg.accent.copy(alpha = 0.15f))
                            .clickable { onReact(r.emoji) }.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            val tc = if (mine) tg.timeOut else tg.timeIn
            Row(Modifier.align(Alignment.End).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (m.views > 0) {
                    LucideIcon(Lucide.Eye, iconSize = 13.dp, tint = tc)
                    Spacer(Modifier.width(3.dp))
                    Text(fmtViews(m.views), fontSize = 11.sp, lineHeight = 13.sp, color = tc)
                    Spacer(Modifier.width(8.dp))
                }
                Text((if (m.edited) tr("edited ", "এডিটেড ") else "") + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(m.date * 1000L)) + (if (mine) " ✓" else ""), fontSize = 11.sp, lineHeight = 13.sp, color = tc)
            }
        }
            if (!selecting) TgForwardButton(onForward, Modifier.align(Alignment.Bottom).padding(start = 4.dp, end = 4.dp, bottom = 2.dp))
    }
    if (selecting) Box(
        Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(22.dp).clip(CircleShape)
            .background(if (picked) tg.accent else Color.Transparent).border(2.dp, if (picked) tg.accent else tg.sub, CircleShape),
        contentAlignment = Alignment.Center
    ) { if (picked) LucideIcon(Lucide.Check, iconSize = 14.dp, tint = Color.White) }
    if (selecting) Box(Modifier.matchParentSize().combinedClickable(onLongClick = onPick, onClick = onPick))
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MediaBlock(m: Msg, isChannel: Boolean, onLong: () -> Unit, onOpen: (Msg) -> Unit, onLink: (String) -> Unit) {
    // আসল অনুপাত অনুযায়ী আকার; আগের (প্রস্থভরা × ১৮০dp) ঘরের ক্ষেত্রফলের ২/৩ অংশ
    val ratio = if (m.w > 0 && m.h > 0) (m.w.toFloat() / m.h).coerceIn(0.4f, 2.5f) else 1.58f
    var mw = kotlin.math.sqrt(34000f * ratio)
    var mh = mw / ratio
    if (mw > 230f) { mw = 230f; mh = mw / ratio }
    if (mh > 240f) { mh = 240f; mw = mh * ratio }
    if (mw < 96f) { mw = 96f; mh = mw / ratio }
    val text = m.text.trim()
    if (text.isEmpty()) { MediaBox(m, isChannel, onLong, onOpen, mw.dp, mh.dp); return }
    androidx.compose.foundation.layout.BoxWithConstraints {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val style = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface)
        val gap = 8.dp
        // লেখা সবসময় ডানে বসানোর জন্য দরকারে ছবির প্রস্থ কমানো হয় (ডানে অন্তত ১১০dp)
        var w2 = mw
        var h2 = mh
        val capW = maxWidth.value - 8f - 110f
        if (w2 > capW && capW >= 80f) { w2 = capW; h2 = w2 / ratio }
        val rightDp = maxWidth - w2.dp - gap
        // ডান পাশে যতটুকু লেখা ছবির উচ্চতায় ধরে সেটুকু; বাকিটা ছবির নিচে পুরো প্রস্থে
        val split = remember(m.id, text, w2, h2, maxWidth) {
            if (rightDp < 60.dp) 0 to text.length
            else {
                val res = measurer.measure(androidx.compose.ui.text.AnnotatedString(text), style,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = with(density) { rightDp.roundToPx() }))
                val hPx = with(density) { h2.dp.toPx() }
                var fit = 0
                while (fit < res.lineCount && res.getLineBottom(fit) <= hPx) fit++
                if (fit >= res.lineCount) text.length to text.length
                else if (fit == 0) 0 to text.length
                else res.getLineEnd(fit - 1) to text.length
            }
        }
        val rightText = text.substring(0, split.first).trimEnd()
        val belowText = text.substring(split.first).trimStart()
        Column {
            Row(verticalAlignment = Alignment.Top) {
                MediaBox(m, isChannel, onLong, onOpen, w2.dp, h2.dp)
                if (rightText.isNotEmpty()) {
                    Spacer(Modifier.width(gap))
                    LinkText(rightText, style, Modifier.weight(1f), onLong, onLink)
                }
            }
            if (belowText.isNotEmpty()) LinkText(belowText, style, Modifier.padding(top = 4.dp), onLong, onLink)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MediaBox(m: Msg, isChannel: Boolean, onLong: () -> Unit, onOpen: (Msg) -> Unit, mw: androidx.compose.ui.unit.Dp, mh: androidx.compose.ui.unit.Dp) {
    val auto = isChannel && m.kind == MsgKind.VIDEO && m.duration in 1..10 && m.fileId != 0
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(m.thumbFileId) { ChannelsRepo.requestSmall(m.thumbFileId) }
    DisposableEffect(m.thumbFileId) { onDispose { ChannelsRepo.cancelSmall(m.thumbFileId) } }
    val paths by ChannelsRepo.paths.collectAsState()
    val prog by ChannelsRepo.progress.collectAsState()
    val path = paths[m.thumbFileId]
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(ThumbCache.peek(path), path) {
        value = if (path == null) null else ThumbCache.load(path, 600)
    }
    val mini = remember(m.id) { m.mini?.let { ThumbCache.decodeMini(it) } }
    Box(
        Modifier.size(mw, mh).clip(RoundedCornerShape(15.dp)).background(Color(0x22000000))
            .combinedClickable(onLongClick = onLong) {
                if (m.kind == MsgKind.VIDEO && m.fileId != 0) {
                    InlinePlayer.play(ctx, m)   // মেসেজের জায়গাতেই চলবে
                } else if (m.kind == MsgKind.PHOTO) onOpen(m) else ChannelsRepo.downloadAndOpen(m)
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = img
        if (bmp == null && mini != null) Image(mini, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        val inline = m.kind == MsgKind.VIDEO && InlinePlayer.current?.id == m.id
        if (inline) { Box(Modifier.fillMaxSize().background(Color.Black)); InlineVideo(m) } else {
        if (auto) AutoPreview(m.fileId)
        val pr = prog[m.fileId]
        if (pr != null) CircularProgressIndicator(progress = { pr }, modifier = Modifier.size(40.dp))
        else if (m.kind == MsgKind.VIDEO && !auto) LucideIcon(Lucide.Play, iconSize = 40.dp, tint = Color.White)
        if (m.kind == MsgKind.VIDEO && m.duration > 0) {
            Text(
                fmtDuration(m.duration * 1000L) + if (m.size > 0) " • " + formatSize(m.size) else "", fontSize = 11.sp, color = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
        // এক ট্যাপে গ্যালারিতে সেভ
        if (m.fileId != 0) Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp).clip(CircleShape).background(Color(0x99000000))
                .clickable { ChannelsRepo.saveGallery(listOf(m)) },
            contentAlignment = Alignment.Center
        ) { LucideIcon(Lucide.Download, iconSize = 16.dp, tint = Color.White) }
        }
    }
}

/** একই অ্যালবামের ছবি/ভিডিও গ্রিডে */
@Composable
private fun AlbumBlock(items: List<Msg>, onOpen: (Msg) -> Unit, wide: Boolean = false) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cols = if (items.size <= 4) 2 else 3
    Column(if (wide) Modifier.fillMaxWidth() else Modifier.width(if (cols == 2) 210.dp else 270.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                row.forEach { x ->
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp))) {
                        MediaCell(x, 4) {
                            if (x.kind == MsgKind.VIDEO && x.fileId != 0) InlinePlayer.play(ctx, x)
                            else onOpen(x)
                        }
                        if (x.kind == MsgKind.VIDEO && InlinePlayer.current?.id == x.id)
                            Box(Modifier.matchParentSize().background(Color.Black)) { InlineVideo(x) }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** টেক্সট মেসেজের লিংক প্রিভিউ কার্ড */
@Composable
private fun LinkCard(m: Msg) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(m.thumbFileId) { ChannelsRepo.requestSmall(m.thumbFileId) }
    DisposableEffect(m.thumbFileId) { onDispose { ChannelsRepo.cancelSmall(m.thumbFileId) } }
    val pathsState = ChannelsRepo.paths.collectAsState()
    val path by remember(m.thumbFileId) { androidx.compose.runtime.derivedStateOf { pathsState.value[m.thumbFileId] } }
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(ThumbCache.peek(path), path) {
        value = if (path == null) null else ThumbCache.load(path!!, 500)
    }
    val mini = remember(m.id) { m.mini?.let { ThumbCache.decodeMini(it) } }
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.08f))
            .clickable {
                try {
                    val u = if (m.lpUrl.startsWith("http")) m.lpUrl else "https://${m.lpUrl}"
                    ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Throwable) {}
            }.height(androidx.compose.foundation.layout.IntrinsicSize.Min)
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
        Column(Modifier.weight(1f).padding(8.dp)) {
            if (m.lpSite.isNotEmpty()) Text(m.lpSite, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (m.lpTitle.isNotEmpty()) Text(m.lpTitle, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (m.lpDesc.isNotEmpty()) Text(m.lpDesc, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val bmp = img ?: mini
            if (bmp != null) Image(bmp, null, Modifier.padding(top = 6.dp).fillMaxWidth().height(130.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
        }
    }
}

/** টেক্সটের লিংক নীল রঙে; লিংকে ট্যাপ করলে onLink, অন্য জায়গায় লং-প্রেস করলে onLong */
@Composable
private fun LinkText(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, onLong: () -> Unit, onLink: (String) -> Unit, links: List<Triple<Int, Int, String>> = emptyList()) {
    val blue = if (LocalIsDark.current) Color(0xFF6AB3FF) else Color(0xFF1F6FEB)
    val ranges = remember(text, links) {
        val auto = urlRe.findAll(text).map { r ->
            var end = r.range.last + 1
            while (end > r.range.first && text[end - 1] in ".,;:!?)]}'\"") end--
            Triple(r.range.first, end, text.substring(r.range.first, end))
        }.filter { it.second > it.first && links.none { l -> it.first < l.second && l.first < it.second } }.toList()
        (links + auto).sortedBy { it.first }
    }
    val annotated = remember(text, blue) {
        androidx.compose.ui.text.buildAnnotatedString {
            append(text)
            ranges.forEach { (a, b, _) -> addStyle(androidx.compose.ui.text.SpanStyle(color = blue, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), a, b) }
        }
    }
    var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    Text(
        annotated, style = style, onTextLayout = { layout = it },
        modifier = modifier.pointerInput(text) {
            detectTapGestures(
                onLongPress = { onLong() },
                onTap = { pos ->
                    val off = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                    ranges.firstOrNull { off >= it.first && off < it.second }?.let { onLink(it.third) }
                }
            )
        }
    )
}

@Composable
private fun UnreadDivider(n: Int) {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(tr("$n new message(s)", "$n টি নতুন মেসেজ"), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    }
}

private fun groupAlbums(rev: List<Msg>): List<List<Msg>> {
    val out = ArrayList<List<Msg>>()
    var cur = ArrayList<Msg>()
    for (m in rev) {   // rev = নতুন থেকে পুরনো
        val media = m.kind == MsgKind.PHOTO || m.kind == MsgKind.VIDEO
        if (cur.isNotEmpty() && media && m.album != 0L && cur.first().album == m.album) { cur.add(m); continue }
        if (cur.isNotEmpty()) { cur.reverse(); out.add(cur) }
        cur = arrayListOf(m)
    }
    if (cur.isNotEmpty()) { cur.reverse(); out.add(cur) }
    return out
}

/** চ্যানেলের ভেতরে খোঁজা */
@Composable
private fun ChannelSearchScreen(onClose: () -> Unit, onPick: (Msg) -> Unit) {
    val tg = tgPalette()
    BackHandler { onClose() }
    var q by remember { mutableStateOf("") }
    val results by ChannelsRepo.searchResults.collectAsState()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { ChannelsRepo.searchResults.value = emptyList(); try { focus.requestFocus() } catch (_: Throwable) {} }
    LaunchedEffect(q) { kotlinx.coroutines.delay(350); ChannelsRepo.searchChat(q) }
    fun hl(text: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
        val needle = q.trim()
        var i = 0
        while (needle.isNotEmpty()) {
            val k = text.indexOf(needle, i, ignoreCase = true)
            if (k < 0) break
            append(text.substring(i, k))
            pushStyle(androidx.compose.ui.text.SpanStyle(color = tg.accent, fontWeight = FontWeight.Bold))
            append(text.substring(k, k + needle.length)); pop()
            i = k + needle.length
        }
        append(text.substring(i))
    }
    Column(Modifier.fillMaxSize().background(tg.bg)) {
        TgHeaderBar {
            TgIconButton(Lucide.ArrowLeft) { onClose() }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (q.isEmpty()) Text(tr("Search", "খুঁজুন"), color = tg.onHeaderSub, fontSize = 18.sp)
                androidx.compose.foundation.text.BasicTextField(
                    q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 18.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White)
                )
            }
            if (q.isNotEmpty()) TgIconButton(Lucide.X) { q = "" }
        }
        if (q.isNotBlank() && results.isNotEmpty()) Text(
            tr("${results.size} messages found", "${results.size}টি মেসেজ পাওয়া গেছে"),
            Modifier.fillMaxWidth().background(tg.gap).padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = tg.accent
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalNavInset.current)) {
            items(results, key = { it.id }) { m ->
                Column(Modifier.fillMaxWidth().clickable { onPick(m) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(timeLabel(m.date), fontSize = 13.sp, color = tg.sub, modifier = Modifier.weight(1f))
                    }
                    Text(hl(snippet(m)), maxLines = 3, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, lineHeight = 19.sp, color = tg.text)
                }
                androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = tg.divider)
            }
            if (results.isEmpty() && q.isNotBlank()) item {
                Text(tr("No results", "কিছু পাওয়া যায়নি"), Modifier.fillMaxWidth().padding(24.dp), color = tg.sub)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FileBlock(m: Msg, onLong: () -> Unit) {
    val prog by ChannelsRepo.progress.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Row(Modifier.combinedClickable(onLongClick = onLong) { openFileMsg(ctx, m) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            val pr = prog[m.fileId]
            if (pr != null) CircularProgressIndicator(progress = { pr }, modifier = Modifier.size(30.dp), color = MaterialTheme.colorScheme.onPrimary)
            else LucideIcon(if (m.kind == MsgKind.AUDIO) Lucide.FileAudio else Lucide.File, tint = MaterialTheme.colorScheme.onPrimary)
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(m.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(formatSize(m.size), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** চ্যানেলের ১০ সেকেন্ডের ছোট ভিডিও: নিঃশব্দে লুপে নিজে থেকে চলে (প্রিভিউ) */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun AutoPreview(fileId: Int) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val player = remember(fileId) {
        androidx.media3.exoplayer.ExoPlayer.Builder(ctx).build().apply {
            volume = 0f
            repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
            setMediaSource(
                androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
                    androidx.media3.datasource.DataSource.Factory { TdDataSource() },
                    androidx.media3.extractor.DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
                ).createMediaSource(androidx.media3.common.MediaItem.fromUri(android.net.Uri.parse("td://file/$fileId")))
            )
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release(); if (InlinePlayer.current?.fileId != fileId) TdManager.stopStreaming(fileId) } }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { c ->
            androidx.media3.ui.PlayerView(c).apply {
                useController = false
                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                this.player = player
            }
        },
        // স্ক্রিনের বাইরে যাওয়ার কিছুটা আগেই (৭০%-এর কম দেখা গেলে) থেমে যায়, ফিরে এলে আবার চলে
        modifier = Modifier.fillMaxSize().onGloballyPositioned { c ->
            val h = c.size.height
            val vis = h > 0 && c.boundsInWindow().height >= h * 0.7f
            if (player.playWhenReady != vis) player.playWhenReady = vis
        }
    )
}

// ============================================================ Shared media

private val urlRe = Regex("""https?://\S+|www\.\S+""")

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SharedMediaScreen(chatId: Long, onClose: () -> Unit, onSearch: () -> Unit = {}, header: @Composable () -> Unit = {}) {
    val tg = tgPalette()
    var sel by remember { mutableStateOf(setOf<Long>()) }
    var fwdMs by remember { mutableStateOf<List<Msg>?>(null) }
    BackHandler { onClose() }
    BackHandler(enabled = sel.isNotEmpty()) { sel = emptySet() }
    var kind by remember { mutableStateOf(ChannelsRepo.SharedKind.PHOTO) }
    val items by ChannelsRepo.shared.collectAsState()
    val loading by ChannelsRepo.sharedLoading.collectAsState()
    val more by ChannelsRepo.sharedMore.collectAsState()
    LaunchedEffect(kind) { ChannelsRepo.loadShared(chatId, kind, true) }
    var viewerStart by remember { mutableStateOf(0L) }
    val shown = remember(items, kind) {
        items.filter {
            when (kind) {
                ChannelsRepo.SharedKind.PHOTO -> it.kind == MsgKind.PHOTO
                ChannelsRepo.SharedKind.VIDEO -> it.kind == MsgKind.VIDEO
                ChannelsRepo.SharedKind.FILE -> it.kind == MsgKind.DOC
                ChannelsRepo.SharedKind.AUDIO -> it.kind == MsgKind.AUDIO
                ChannelsRepo.SharedKind.LINK -> urlRe.containsMatchIn(it.text)
            }
        }
    }
    fwdMs?.let { ms -> ForwardFlow(ms) { fwdMs = null; sel = emptySet() } }
    var confirmDelMedia by remember { mutableStateOf(false) }
    if (confirmDelMedia) GlassAlertDialog(
        onDismissRequest = { confirmDelMedia = false },
        title = { Text(tr("Delete ${sel.size} item(s)?", "${sel.size}টি আইটেম ডিলিট করবেন?")) },
        confirmButton = {
            TextButton(onClick = { ChannelsRepo.deleteMsgs(shown.filter { it.id in sel }); sel = emptySet(); confirmDelMedia = false }) {
                Text(tr("Delete", "ডিলিট"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmDelMedia = false }) { Text(tr("Cancel", "বাতিল")) } }
    )
    val toggle: (Long) -> Unit = { id -> sel = if (id in sel) sel - id else sel + id }
    Column(Modifier.fillMaxSize()) {
    TgHeaderBar {
        TgIconButton(if (sel.isNotEmpty()) Lucide.X else Lucide.ArrowLeft) { if (sel.isNotEmpty()) sel = emptySet() else onClose() }
        Text(if (sel.isNotEmpty()) tr("${sel.size} selected", "${sel.size}টি সিলেক্টেড") else tr("Channel info", "চ্যানেল ইনফো"),
            Modifier.weight(1f).padding(start = 8.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (sel.isNotEmpty()) {
            TgIconButton(Lucide.Check) { sel = shown.map { it.id }.toSet() }
            TgIconButton(Lucide.Share) { fwdMs = shown.filter { it.id in sel } }
            TgIconButton(Lucide.Download) { ChannelsRepo.saveMany(shown.filter { it.id in sel }); sel = emptySet() }
            TgIconButton(Lucide.Cloud) { ChannelsRepo.saveToDrive(shown.filter { it.id in sel }); sel = emptySet() }
            TgIconButton(Lucide.Trash) { confirmDelMedia = true }
        } else TgIconButton(Lucide.Search) { onSearch() }
    }
    Row(Modifier.fillMaxWidth().background(tg.header).horizontalScroll(rememberScrollState())) {
        listOf(
            ChannelsRepo.SharedKind.PHOTO to tr("Photos", "ছবি"),
            ChannelsRepo.SharedKind.VIDEO to tr("Videos", "ভিডিও"),
            ChannelsRepo.SharedKind.FILE to tr("Files", "ফাইল"),
            ChannelsRepo.SharedKind.AUDIO to tr("Audio", "অডিও"),
            ChannelsRepo.SharedKind.LINK to tr("Links", "লিংক")
        ).forEach { (k, l) -> TgTab(l, kind == k) { kind = k } }
    }
    Box(Modifier.weight(1f).fillMaxWidth().background(tg.bg)) {
        Box(Modifier.fillMaxSize()) {
            val pad = PaddingValues(top = 0.dp, bottom = LocalNavInset.current)
            if (kind == ChannelsRepo.SharedKind.PHOTO || kind == ChannelsRepo.SharedKind.VIDEO) {
                val gs = rememberLazyGridState()
                var pinchTarget by remember { mutableStateOf(1f) }
                val end by remember { androidx.compose.runtime.derivedStateOf {
                    (gs.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= gs.layoutInfo.totalItemsCount - 45
                } }
                LaunchedEffect(end, items.size) { if (end && more && items.isNotEmpty()) ChannelsRepo.loadShared(chatId, kind, false) }
                // পিঞ্চ জুম: প্রতি সারিতে ৩–১০টি; জুম-ইন = কম কলাম (বড় ঘর)
                var cols by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(3) }
                val pinch = remember { androidx.compose.animation.core.Animatable(1f) }
                // আগাম লোড: দেখা অংশের পরের ~৬ সারির থাম্বনেইল কম অগ্রাধিকারে আগেই নামানো হয়
                LaunchedEffect(gs, shown.size, cols) {
                    androidx.compose.runtime.snapshotFlow { gs.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
                        val to = minOf(last + cols * 6, shown.lastIndex)
                        for (i in (last + 1)..to) ChannelsRepo.requestSmall(shown[i].thumbFileId, 0)
                    }
                }
                LazyVerticalGrid(
                    GridCells.Fixed(cols),
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var acc = 1f
                                do {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    if (ev.changes.size >= 2) {
                                        val z = ev.calculateZoom()
                                        if (z != 1f) {
                                            acc *= z
                                            if (acc > 1.35f && cols > 3) { cols--; acc = 1f }
                                            else if (acc < 0.74f && cols < 10) { cols++; acc = 1f }
                                            pinchTarget = acc.coerceIn(0.8f, 1.25f)
                                            ev.changes.forEach { it.consume() }
                                        }
                                    }
                                } while (ev.changes.any { it.pressed })
                                pinchTarget = 1f
                            }
                        }
                        .graphicsLayer { scaleX = pinch.value; scaleY = pinch.value },
                    gs, contentPadding = pad,
                    horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) { header() }
                    gridItems(shown, key = { it.id }, contentType = { 0 }) { m ->
                        MediaCell(m, cols, if (m.kind == MsgKind.PHOTO) ({ viewerStart = m.id }) else null,
                            selecting = sel.isNotEmpty(), picked = m.id in sel, onToggle = { toggle(m.id) })
                    }
                }
                LaunchedEffect(pinchTarget) { pinch.animateTo(pinchTarget, androidx.compose.animation.core.spring(stiffness = 400f)) }
                if (viewerStart != 0L) ChannelPhotoViewer(shown.filter { it.kind == MsgKind.PHOTO }, viewerStart) { viewerStart = 0L }
            } else {
                val ls = rememberLazyListState()
                val end by remember { androidx.compose.runtime.derivedStateOf {
                    (ls.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= ls.layoutInfo.totalItemsCount - 6
                } }
                LaunchedEffect(end, items.size) { if (end && more && items.isNotEmpty()) ChannelsRepo.loadShared(chatId, kind, false) }
                LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pad) {
                    item { header() }
                    items(shown, key = { it.id }) { m ->
                        if (kind == ChannelsRepo.SharedKind.FILE || kind == ChannelsRepo.SharedKind.AUDIO) Box(
                            Modifier.background(if (m.id in sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent).padding(horizontal = 16.dp, vertical = 4.dp)
                        ) {
                            FileBlock(m) { toggle(m.id) }
                            if (sel.isNotEmpty()) Box(Modifier.matchParentSize().clickable { toggle(m.id) })
                        }
                        else LinkRow(m)
                    }
                }
            }
            if (shown.isEmpty()) {
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
                else Text(tr("Nothing here", "কিছু নেই"), Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MediaCell(m: Msg, cols: Int = 3, onClick: (() -> Unit)? = null, selecting: Boolean = false, picked: Boolean = false, onToggle: () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(m.thumbFileId) { ChannelsRepo.requestSmall(m.thumbFileId) }
    DisposableEffect(m.thumbFileId) { onDispose { ChannelsRepo.cancelSmall(m.thumbFileId) } }
    // শুধু নিজের ফাইলের পাথ বদলালেই এই ঘর রিকম্পোজ হয় (পুরো ম্যাপ বদলালে নয়)
    val pathsState = ChannelsRepo.paths.collectAsState()
    val path by remember(m.thumbFileId) { androidx.compose.runtime.derivedStateOf { pathsState.value[m.thumbFileId] } }
    val px = if (cols <= 4) 400 else if (cols <= 7) 240 else 160
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(ThumbCache.peek(path), path) {
        value = if (path == null) null else ThumbCache.load(path!!, px)
    }
    // তাৎক্ষণিক ঝাপসা প্রিভিউ: আসল ছবি আসার আগে ঘর কখনো ফাঁকা দেখায় না
    val mini = remember(m.id) { m.mini?.let { ThumbCache.decodeMini(it) } }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).background(Color(0x22000000)).combinedClickable(onLongClick = onToggle) {
            if (selecting) onToggle()
            else if (onClick != null) onClick()
            else if (m.kind == MsgKind.VIDEO && m.fileId != 0) launchPlayer(ctx, CloudFile(0L, m.fileId, m.fileName, m.size, m.date, Kind.MEDIA))
            else openFileMsg(ctx, m)
        },
        contentAlignment = Alignment.Center
    ) {
        val bmp = img
        if (bmp == null && mini != null) Image(mini, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (picked) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)), contentAlignment = Alignment.TopEnd) {
            LucideIcon(Lucide.Check, iconSize = 22.dp, tint = Color.White, modifier = Modifier.padding(4.dp))
        }
        if (m.kind == MsgKind.VIDEO) {
            LucideIcon(Lucide.Play, iconSize = 28.dp, tint = Color.White)
            if (m.duration > 0) Text(
                fmtDuration(m.duration * 1000L), fontSize = 11.sp, color = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
    }
}

@Composable
private fun LinkRow(m: Msg) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val url = urlRe.find(m.text)?.value ?: return
    Column(
        Modifier.fillMaxWidth().clickable {
            try {
                val u = if (url.startsWith("http")) url else "https://$url"
                ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Throwable) {}
        }.padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(url, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
        val rest = m.text.replace(url, "").trim()
        if (rest.isNotEmpty()) Text(rest, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(timeLabel(m.date), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
}

private val STREAM_VIDEO_EXT = setOf("mp4", "mkv", "webm", "mov", "m4v", "3gp", "avi", "ts", "flv", "mpg", "mpeg")

/** ফাইল (ডকুমেন্ট) হিসেবে পাঠানো ভিডিও পুরো ডাউনলোড না করে সরাসরি স্ট্রিম হয়ে চলে; বাকি ফাইল আগের মতো নামে */
private fun openFileMsg(ctx: android.content.Context, m: Msg) {
    if (m.fileId != 0 && m.fileName.substringAfterLast('.', "").lowercase() in STREAM_VIDEO_EXT)
        launchPlayer(ctx, CloudFile(0L, m.fileId, m.fileName, m.size, m.date, Kind.MEDIA))
    else ChannelsRepo.downloadAndOpen(m)
}
