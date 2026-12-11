package com.unofficial.unlimcloud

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
    val muted: Boolean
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
    val mini: ByteArray? = null     // টেলিগ্রামের বিল্ট-ইন ক্ষুদ্র ঝাপসা ছবি (মেসেজের সাথেই আসে, তাৎক্ষণিক)
)

data class Reaction(val emoji: String, val count: Int, val chosen: Boolean)

// ============================================================ ডেটা লেয়ার (সাধারণ, এনক্রিপ্ট নয়)

object ChannelsRepo {
    private val exec = Executors.newFixedThreadPool(4)
    private val chats = ConcurrentHashMap<Long, TdApi.Chat>()
    private val userNames = ConcurrentHashMap<Long, String>()
    private val requested = ConcurrentHashMap.newKeySet<Int>()
    private val trackedDownloads = ConcurrentHashMap.newKeySet<Int>()

    val chatList = MutableStateFlow<List<ChatItem>>(emptyList())
    val listLoading = MutableStateFlow(false)
    val messages = MutableStateFlow<List<Msg>>(emptyList())
    val msgLoading = MutableStateFlow(false)
    val hasOlder = MutableStateFlow(true)
    val paths = MutableStateFlow<Map<Int, String>>(emptyMap())      // ডাউনলোড হওয়া ফাইলের পাথ
    val progress = MutableStateFlow<Map<Int, Float>>(emptyMap())    // চলমান ডাউনলোডের অগ্রগতি

    // Shared media (ছবি/ভিডিও/ফাইল/লিংক)
    enum class SharedKind { PHOTO, VIDEO, FILE, LINK }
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

    fun chatById(id: Long): ChatItem? = chatList.value.firstOrNull { it.id == id }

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
            .filter { !it.title.startsWith("🔐 Unlim Vault") }       // এনক্রিপ্টেড ভল্ট এখানে দেখাবে না
            .map { c ->
                ChatItem(
                    id = c.id,
                    title = if (kindOf(c) == ChatKind.SAVED) tr("Saved Messages", "সংরক্ষিত মেসেজ") else c.title,
                    kind = kindOf(c),
                    photoFileId = c.photo?.small?.id ?: 0,
                    preview = c.lastMessage?.let { previewOf(it.content) } ?: "",
                    date = c.lastMessage?.date ?: 0,
                    unread = c.unreadCount,
                    muted = c.notificationSettings?.muteFor?.let { it > 0 } ?: false
                )
            }
            .sortedByDescending { it.date }
        chatList.value = list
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
            is TdApi.UpdateNewChat -> { chats[obj.chat.id] = obj.chat; if (loaded) publish() }
            is TdApi.UpdateChatTitle -> chats[obj.chatId]?.let { it.title = obj.title; publish() }
            is TdApi.UpdateChatPhoto -> chats[obj.chatId]?.let { it.photo = obj.photo; publish() }
            is TdApi.UpdateChatLastMessage -> chats[obj.chatId]?.let { it.lastMessage = obj.lastMessage; publish() }
            is TdApi.UpdateChatReadInbox -> chats[obj.chatId]?.let { it.unreadCount = obj.unreadCount; publish() }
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
                messages.update { l -> l.map { if (it.id == id) it.copy(reactions = rs) else it } }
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
        toMsgBase(m)?.copy(replyTo = replyIdOf(m), reactions = reactionsOf(m.interactionInfo), edited = m.editDate > 0)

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

    fun open(chatId: Long) {
        openId = chatId
        jumped.value = false
        jumpTarget.value = 0L
        chats[chatId]?.let { lastRead.value = it.lastReadInboxMessageId; unreadAtOpen.value = it.unreadCount } ?: run { lastRead.value = 0L; unreadAtOpen.value = 0 }
        messages.value = emptyList()
        hasOlder.value = true
        msgLoading.value = true
        exec.execute {
            TdManager.callBlocking(TdApi.OpenChat().apply { this.chatId = chatId })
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

    fun forward(ms: List<Msg>, toChat: Long) {
        val cid = openId
        if (cid == 0L || ms.isEmpty()) return
        TdManager.send(TdApi.ForwardMessages().apply { chatId = toChat; fromChatId = cid; messageIds = ms.map { it.id }.sorted().toLongArray() })
    }

    fun deleteMsgs(ms: List<Msg>) {
        val cid = openId
        if (cid == 0L || ms.isEmpty()) return
        val ids = ms.map { it.id }.toLongArray()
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

    fun canSend(chatId: Long): Boolean = chatById(chatId)?.kind.let { it == ChatKind.GROUP || it == ChatKind.PRIVATE || it == ChatKind.SAVED }
}

// ============================================================ UI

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
private fun AvatarImage(fileId: Int, title: String, size: Int = 52) {
    LaunchedEffect(fileId) { ChannelsRepo.requestSmall(fileId) }
    val paths by ChannelsRepo.paths.collectAsState()
    val path = paths[fileId]
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(ThumbCache.peek(path), path) {
        value = if (path == null) null else ThumbCache.load(path, 200)
    }
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        val bmp = img
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(title.trim().take(1).uppercase(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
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
    if (openChatId != 0L) ChatScreen(openChatId, onBack)
    else ChatListScreen(onOpen)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatListScreen(onOpen: (Long) -> Unit) {
    val ctx0 = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { ChannelsRepo.initPins(ctx0); ChannelsRepo.ensureLoaded() }
    val pins by ChannelsRepo.pins.collectAsState()
    val all by ChannelsRepo.chatList.collectAsState()
    val loading by ChannelsRepo.listLoading.collectAsState()
    var filter by remember { mutableStateOf<ChatKind?>(ChatKind.CHANNEL) }
    var searching by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    val folders by ChannelsRepo.folders.collectAsState()
    val drafts by ChannelsRepo.drafts.collectAsState()
    var folderSel by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var manageId by remember { mutableStateOf<String?>(null) }
    var renameId by remember { mutableStateOf<String?>(null) }
    var menuChat by remember { mutableStateOf<ChatItem?>(null) }
    val sel = folders.firstOrNull { it.id == folderSel }

    val shown = all.filter { (if (sel != null) it.id in sel.chatIds else (filter == null || it.kind == filter)) && (q.isBlank() || it.title.contains(q, true)) }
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
    menuChat?.let { mc ->
        GlassAlertDialog(
            onDismissRequest = { menuChat = null },
            title = { Text(mc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = { ChannelsRepo.togglePin(mc.id) }) {
                        Text(if (mc.id in pins) tr("Unpin", "পিন সরান") else tr("Pin", "পিন করুন"))
                    }
                    HorizontalDivider()
                    Text(tr("Folders", "ফোল্ডার"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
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

    BlurHeader(
        header = {
            Column {
        if (searching) PillSearchBar(q, { q = it }, tr("Search", "খুঁজুন"), onClose = { searching = false; q = "" }) else GlassTopBar(
            title = {
                if (searching) OutlinedTextField(q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(tr("Search", "খুঁজুন")) })
                else Text(tr("Channels", "চ্যানেল"))
            },
            actions = {
                GlassIconButton(onClick = { searching = !searching; if (!searching) q = "" }) {
                    LucideIcon(if (searching) Lucide.X else Lucide.Search)
                }
            }
        )
            }
        },
        pinned = {
            Column {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillChip(sel == null && filter == ChatKind.CHANNEL, { filter = ChatKind.CHANNEL; folderSel = null }, { Text(tr("Channels", "চ্যানেল")) })
                PillChip(sel == null && filter == ChatKind.SAVED, { filter = ChatKind.SAVED; folderSel = null }, { Text(tr("Saved", "সেভড")) })
                PillChip(sel == null && filter == ChatKind.GROUP, { filter = ChatKind.GROUP; folderSel = null }, { Text(tr("Groups", "গ্রুপ")) })
                PillChip(sel == null && filter == ChatKind.PRIVATE, { filter = ChatKind.PRIVATE; folderSel = null }, { Text(tr("Chats", "চ্যাট")) })
                PillChip(sel == null && filter == null, { filter = null; folderSel = null }, { Text(tr("All", "সব")) })
                folders.forEach { f ->
                    PillChip(sel?.id == f.id, { if (sel?.id == f.id) manageId = f.id else folderSel = f.id }, { Text(f.name) })
                }
                PillChip(false, { newFolder = true }, { Text("+") })
            }
}
        }
    ) {
        Column(Modifier.fillMaxSize()) {
            if (loading && all.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(tr("Nothing here", "কিছু নেই"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = LocalTopInset.current, bottom = LocalNavInset.current)) {
                    items(shown, key = { it.id }) { c ->
                        Row(
                            Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(c.id) }, onLongClick = { menuChat = c }).padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AvatarImage(c.photoFileId, c.title)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (c.id in pins) { LucideIcon(Lucide.Pin, iconSize = 14.dp, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(4.dp)) }
                                    Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                }
                                val dr = drafts[c.id]
                                if (dr != null) Row {
                                    Text(tr("Draft: ", "ড্রাফট: "), fontSize = 14.sp, color = MaterialTheme.colorScheme.error)
                                    Text(dr.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else Text(
                                    c.preview.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(timeLabel(c.date), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (c.unread > 0) {
                                    Spacer(Modifier.height(4.dp))
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50))
                                            .background(if (c.muted) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary)
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    ) { Text(c.unread.toString(), fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimary) }
                                }
                            }
                        }
                        androidx.compose.material3.HorizontalDivider(
                            Modifier.padding(start = 76.dp), thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        )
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
    var showSearch by remember { mutableStateOf(false) }
    var viewerStart by remember { mutableStateOf(0L) }
    var confirmDel by remember { mutableStateOf(false) }
    val jumped by ChannelsRepo.jumped.collectAsState()
    val jumpTarget by ChannelsRepo.jumpTarget.collectAsState()
    val lastRead by ChannelsRepo.lastRead.collectAsState()
    val unreadAtOpen by ChannelsRepo.unreadAtOpen.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    val isChannel = chat?.kind == ChatKind.CHANNEL
    LaunchedEffect(input, editing) { if (editing == null) ChannelsRepo.setDraft(chatId, input) }
    val canSendHere = ChannelsRepo.canSend(chatId)
    val byId = remember(msgs) { msgs.associateBy { it.id } }

    sheet?.let { m ->
        GlassAlertDialog(
            onDismissRequest = { sheet = null },
            title = {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("👍", "❤️", "🔥", "😂", "😮", "😢").forEach { e ->
                        Text(e, fontSize = 28.sp, modifier = Modifier.clickable { ChannelsRepo.react(m, e); sheet = null }.padding(6.dp))
                    }
                }
            },
            text = {
                Column {
                    if (canSendHere) ActionRow(tr("Reply", "রিপ্লাই")) { replyTo = m; editing = null; sheet = null }
                    if (m.text.isNotBlank()) ActionRow(tr("Copy", "কপি")) {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("", m.text))
                        android.widget.Toast.makeText(ctx, tr("Copied", "কপি হয়েছে"), android.widget.Toast.LENGTH_SHORT).show()
                        sheet = null
                    }
                    ActionRow(tr("Forward", "ফরওয়ার্ড")) { fwd = listOf(m); sheet = null }
                    ActionRow(tr("Select", "সিলেক্ট")) { selected = setOf(m.id); sheet = null }
                    if (m.outgoing && canSendHere && m.kind != MsgKind.OTHER) ActionRow(tr("Edit", "এডিট")) {
                        editing = m; replyTo = null; input = m.text; sheet = null
                    }
                    ActionRow(tr("Delete", "ডিলিট"), danger = true) { ChannelsRepo.deleteMsgs(listOf(m)); sheet = null }
                }
            },
            confirmButton = { TextButton(onClick = { sheet = null }) { Text(tr("Close", "বন্ধ")) } }
        )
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
    fwd?.let { ms ->
        GlassAlertDialog(
            onDismissRequest = { fwd = null },
            title = { Text(tr("Forward to", "এখানে ফরওয়ার্ড করুন")) },
            text = {
                LazyColumn(Modifier.height(360.dp)) {
                    items(chatsAll, key = { it.id }) { c ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                ChannelsRepo.forward(ms, c.id)
                                selected = emptySet()
                                android.widget.Toast.makeText(ctx, tr("Forwarded", "ফরওয়ার্ড হয়েছে"), android.widget.Toast.LENGTH_SHORT).show()
                                fwd = null
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AvatarImage(c.photoFileId, c.title, 36)
                            Spacer(Modifier.width(10.dp))
                            Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { fwd = null }) { Text(tr("Cancel", "বাতিল")) } }
        )
    }

    if (showMedia) { SharedMediaScreen(chatId) { showMedia = false }; return }
    if (showSearch) { ChannelSearchScreen({ showSearch = false }) { m -> showSearch = false; ChannelsRepo.jumpTo(m.id) }; return }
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
    LaunchedEffect(msgs.lastOrNull()?.id) {
        if (!jumped && listState.firstVisibleItemIndex <= 1) listState.scrollToItem(0)
    }
    LaunchedEffect(jumpTarget, entries) {
        if (jumpTarget != 0L) {
            val idx = entries.indexOfFirst { g -> g.any { it.id == jumpTarget } }
            if (idx >= 0) { listState.scrollToItem(idx); ChannelsRepo.jumpTarget.value = 0L }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        modifier = Modifier.imePadding(),
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets.navigationBars,
        bottomBar = {
            if (canSendHere) {
              Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                val banner = editing ?: replyTo
                if (banner != null) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (editing != null) tr("Edit message", "মেসেজ এডিট") else tr("Reply", "রিপ্লাই"),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text(snippet(banner), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { val wasEdit = editing != null; replyTo = null; editing = null; if (wasEdit) input = "" }) { LucideIcon(Lucide.X) }
                }
                Row(
                    Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        input, { input = it }, modifier = Modifier.weight(1f), maxLines = 4,
                        placeholder = { Text(tr("Message", "মেসেজ")) }, shape = RoundedCornerShape(24.dp)
                    )
                    IconButton(onClick = {
                        val e = editing
                        if (e != null) ChannelsRepo.edit(e, input) else ChannelsRepo.sendText(input, replyTo?.id ?: 0L)
                        input = ""; editing = null; replyTo = null
                    }, enabled = input.isNotBlank()) {
                        LucideIcon(Lucide.ArrowUp)
                    }
                }
              }
            }
        }
    ) { p ->
        Box(Modifier.padding(p).fillMaxSize()) {
        BlurHeader(header = {
            GlassTopBar(
                title = {
                    if (selected.isNotEmpty()) Text(tr("${selected.size} selected", "${selected.size}টি সিলেক্টেড"), fontSize = 18.sp)
                    else Row(verticalAlignment = Alignment.CenterVertically) {
                        if (chat != null) AvatarImage(chat.photoFileId, chat.title, 36)
                        Spacer(Modifier.size(10.dp))
                        Text(chat?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 18.sp)
                    }
                },
                navigationIcon = {
                    if (selected.isNotEmpty()) GlassIconButton(onClick = { selected = emptySet() }) { LucideIcon(Lucide.X) }
                    else GlassIconButton(onClick = onBack) { LucideIcon(Lucide.ArrowLeft) }
                },
                actions = {
                    if (selected.isNotEmpty()) {
                        GlassIconButton(onClick = { ChannelsRepo.saveMany(msgs.filter { it.id in selected }); selected = emptySet() }) { LucideIcon(Lucide.Download) }
                        GlassIconButton(onClick = { fwd = msgs.filter { it.id in selected } }) { LucideIcon(Lucide.Share) }
                        GlassIconButton(onClick = { confirmDel = true }) { LucideIcon(Lucide.Trash) }
                    } else {
                        GlassIconButton(onClick = { showSearch = true }) { LucideIcon(Lucide.Search) }
                        GlassIconButton(onClick = {
                            val c = java.util.Calendar.getInstance()
                            android.app.DatePickerDialog(ctx, { _, y, mo, d ->
                                val t = java.util.Calendar.getInstance().apply { clear(); set(y, mo, d, 0, 0, 0) }
                                ChannelsRepo.jumpDate((t.timeInMillis / 1000L).toInt())
                            }, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH)).show()
                        }) { LucideIcon(Lucide.Calendar) }
                        GlassIconButton(onClick = { showMedia = true }) { LucideIcon(Lucide.Image) }
                    }
                }
            )
        }) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize(), state = listState, reverseLayout = true,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp + LocalTopInset.current, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(entries.size, key = { entries[it].first().id }) { i ->
                    val grp = entries[i]
                    val m = grp.firstOrNull { it.text.isNotBlank() } ?: grp.first()
                    val next = entries.getOrNull(i + 1)?.last()   // সময়ে আগের মেসেজ
                    val ids = grp.map { it.id }
                    Column {
                        if (next == null || dayKey(next.date) != dayKey(grp.first().date)) DateChip(grp.first().date)
                        if (unreadAtOpen > 0 && !jumped && grp.first().id > lastRead && (next == null || next.id <= lastRead)) UnreadDivider(unreadAtOpen)
                        val pick = { selected = if (ids.all { it in selected }) selected - ids.toSet() else selected + ids }
                        Bubble(m, isChannel, byId[m.replyTo], { if (selected.isEmpty()) sheet = m else pick() }, { e -> ChannelsRepo.react(m, e) },
                            selecting = selected.isNotEmpty(), picked = ids.all { it in selected }, onPick = pick,
                            album = grp, onOpenMedia = { x -> viewerStart = x.id })
                    }
                }
                if (loading && msgs.isNotEmpty()) item { Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp)) } }
            }
            if (loading && msgs.isEmpty()) CircularProgressIndicator(Modifier.align(Alignment.Center))
            // সর্বশেষে যাওয়ার বাটন (অপঠিত সংখ্যাসহ)
            val awayFromEnd by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex > 3 } }
            if (jumped || awayFromEnd) Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp).size(46.dp).clip(CircleShape)
                    .background(solidCardColor()).border(1.dp, if (LocalIsDark.current) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.1f), CircleShape)
                    .clickable { if (jumped) ChannelsRepo.open(chatId) else scope.launch { listState.animateScrollToItem(0) } },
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
}

private fun dayKey(sec: Int): Int = (sec + java.util.TimeZone.getDefault().getOffset(sec * 1000L) / 1000) / 86400

@Composable
private fun DateChip(sec: Int) {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(sec * 1000L)),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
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
                   album: List<Msg> = emptyList(), onOpenMedia: (Msg) -> Unit = {}) {
    val mine = m.outgoing && !isChannel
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
    // অ্যাপের বাকি অংশের (More ট্যাব ইত্যাদি) মতোই সলিড কার্ড + হালকা বর্ডার; নিজের মেসেজে হালকা প্রাইমারি আভা
    val cardShape = RoundedCornerShape(22.dp)
    val cardBg = solidCardColor()
    val tintBg = if (mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent
    val borderColor = if (LocalIsDark.current) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.07f)
    Box(Modifier.fillMaxWidth()) {
    Row(
        Modifier.fillMaxWidth().background(if (picked) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Column(
            Modifier.padding(vertical = 3.dp).then(if (isChannel) Modifier.fillMaxWidth() else Modifier.widthIn(max = 300.dp)).clip(cardShape).background(cardBg).background(tintBg)
                .border(1.dp, borderColor, cardShape).combinedClickable(onLongClick = onLong, onClick = {}).padding(8.dp)
        ) {
            if (m.sender.isNotEmpty()) Text(m.sender, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            if (m.replyTo != 0L) Box(
                Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(reply?.let { snippet(it) } ?: tr("Message", "মেসেজ"), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
            when (m.kind) {
                MsgKind.PHOTO, MsgKind.VIDEO ->
                    if (album.size > 1) {
                        AlbumBlock(album, onOpenMedia, isChannel)
                        if (m.text.isNotBlank()) LinkText(m.text, androidx.compose.ui.text.TextStyle(fontSize = 15.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface), Modifier.padding(top = 4.dp), onLong, { linkSheet = it })
                    } else MediaBlock(m, isChannel, onLong, onOpenMedia) { linkSheet = it }   // ক্যাপশনসহ
                MsgKind.AUDIO, MsgKind.DOC -> FileBlock(m, onLong)
                MsgKind.OTHER -> Text(tr("Unsupported message", "এই মেসেজ সমর্থিত নয়"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> {}
            }
            if (m.text.isNotBlank() && m.kind != MsgKind.PHOTO && m.kind != MsgKind.VIDEO) LinkText(m.text, androidx.compose.ui.text.TextStyle(fontSize = 15.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface), Modifier, onLong, { linkSheet = it })
            if (m.lpUrl.isNotEmpty() && m.kind == MsgKind.TEXT) LinkCard(m)
            if (m.reactions.isNotEmpty()) Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                m.reactions.forEach { r ->
                    Text(
                        r.emoji + " " + r.count, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(if (r.chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.3f) else Color(0x22000000))
                            .clickable { onReact(r.emoji) }.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(
                (if (m.edited) tr("edited ", "এডিটেড ") else "") + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(m.date * 1000L)),
                fontSize = 11.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.End).padding(top = 2.dp)
            )
        }
    }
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
private fun LinkText(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, onLong: () -> Unit, onLink: (String) -> Unit) {
    val blue = if (LocalIsDark.current) Color(0xFF6AB3FF) else Color(0xFF1F6FEB)
    val ranges = remember(text) {
        urlRe.findAll(text).map { r ->
            var end = r.range.last + 1
            while (end > r.range.first && text[end - 1] in ".,;:!?)]}'\"") end--
            r.range.first to end
        }.filter { it.second > it.first }.toList()
    }
    val annotated = remember(text, blue) {
        androidx.compose.ui.text.buildAnnotatedString {
            append(text)
            ranges.forEach { (a, b) -> addStyle(androidx.compose.ui.text.SpanStyle(color = blue, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), a, b) }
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
                    ranges.firstOrNull { off >= it.first && off < it.second }?.let { onLink(text.substring(it.first, it.second)) }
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
    BackHandler { onClose() }
    var q by remember { mutableStateOf("") }
    val results by ChannelsRepo.searchResults.collectAsState()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { ChannelsRepo.searchResults.value = emptyList(); try { focus.requestFocus() } catch (_: Throwable) {} }
    LaunchedEffect(q) { kotlinx.coroutines.delay(350); ChannelsRepo.searchChat(q) }
    BlurHeader(header = {
        GlassTopBar(
            title = {
                androidx.compose.foundation.text.BasicTextField(
                    q, { q = it }, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    decorationBox = { inner ->
                        if (q.isEmpty()) Text(tr("Search in this channel", "এই চ্যানেলে খুঁজুন"), fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    }
                )
            },
            navigationIcon = { GlassIconButton(onClick = onClose) { LucideIcon(Lucide.ArrowLeft) } }
        )
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = LocalTopInset.current + 4.dp, bottom = LocalNavInset.current)) {
            items(results, key = { it.id }) { m ->
                Column(Modifier.fillMaxWidth().clickable { onPick(m) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(snippet(m), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 18.sp)
                    Text(timeLabel(m.date), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            }
            if (results.isEmpty() && q.isNotBlank()) item {
                Text(tr("No results", "কিছু পাওয়া যায়নি"), Modifier.fillMaxWidth().padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FileBlock(m: Msg, onLong: () -> Unit) {
    val prog by ChannelsRepo.progress.collectAsState()
    Row(Modifier.combinedClickable(onLongClick = onLong) { ChannelsRepo.downloadAndOpen(m) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
private fun SharedMediaScreen(chatId: Long, onClose: () -> Unit) {
    BackHandler { onClose() }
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
                ChannelsRepo.SharedKind.LINK -> urlRe.containsMatchIn(it.text)
            }
        }
    }
    BlurHeader(header = {
        Column {
            GlassTopBar(
                title = { Text(tr("Shared media", "শেয়ার্ড মিডিয়া")) },
                navigationIcon = { GlassIconButton(onClick = onClose) { LucideIcon(Lucide.ArrowLeft) } }
            )
        }
    }, pinned = {
        Column {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ChannelsRepo.SharedKind.PHOTO to tr("Photos", "ছবি"),
                    ChannelsRepo.SharedKind.VIDEO to tr("Videos", "ভিডিও"),
                    ChannelsRepo.SharedKind.FILE to tr("Files", "ফাইল"),
                    ChannelsRepo.SharedKind.LINK to tr("Links", "লিংক")
                ).forEach { (k, l) -> PillChip(kind == k, { kind = k }, { Text(l) }) }
            }
        }
    }) {
        Box(Modifier.fillMaxSize()) {
            val pad = PaddingValues(top = LocalTopInset.current + 4.dp, bottom = LocalNavInset.current)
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
                ) { gridItems(shown, key = { it.id }, contentType = { 0 }) { m -> MediaCell(m, cols, if (m.kind == MsgKind.PHOTO) ({ viewerStart = m.id }) else null) } }
                LaunchedEffect(pinchTarget) { pinch.animateTo(pinchTarget, androidx.compose.animation.core.spring(stiffness = 400f)) }
                if (viewerStart != 0L) ChannelPhotoViewer(shown.filter { it.kind == MsgKind.PHOTO }, viewerStart) { viewerStart = 0L }
            } else {
                val ls = rememberLazyListState()
                val end by remember { androidx.compose.runtime.derivedStateOf {
                    (ls.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= ls.layoutInfo.totalItemsCount - 6
                } }
                LaunchedEffect(end, items.size) { if (end && more && items.isNotEmpty()) ChannelsRepo.loadShared(chatId, kind, false) }
                LazyColumn(Modifier.fillMaxSize(), ls, contentPadding = pad) {
                    items(shown, key = { it.id }) { m ->
                        if (kind == ChannelsRepo.SharedKind.FILE) Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { FileBlock(m) {} }
                        else LinkRow(m)
                    }
                }
            }
            if (shown.isEmpty()) {
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
                else Text(tr("Nothing here", "কিছু নেই"), Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MediaCell(m: Msg, cols: Int = 3, onClick: (() -> Unit)? = null) {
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
        Modifier.fillMaxWidth().aspectRatio(1f).background(Color(0x22000000)).clickable {
            if (onClick != null) onClick()
            else if (m.kind == MsgKind.VIDEO && m.fileId != 0) launchPlayer(ctx, CloudFile(0L, m.fileId, m.fileName, m.size, m.date, Kind.MEDIA))
            else ChannelsRepo.downloadAndOpen(m)
        },
        contentAlignment = Alignment.Center
    ) {
        val bmp = img
        if (bmp == null && mini != null) Image(mini, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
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
