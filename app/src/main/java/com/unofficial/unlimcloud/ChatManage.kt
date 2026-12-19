package com.unofficial.unlimcloud

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun TgField(label: String, value: String, onChange: (String) -> Unit, singleLine: Boolean = true, prefix: String = "") {
    val tg = tgPalette()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(label, fontSize = 13.sp, color = tg.accent, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (prefix.isNotEmpty()) Text(prefix, fontSize = 17.sp, color = tg.sub)
            BasicTextField(
                value, onChange, singleLine = singleLine, modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                textStyle = TextStyle(fontSize = 17.sp, color = tg.text), cursorBrush = SolidColor(tg.accent)
            )
        }
        HorizontalDivider(color = tg.divider)
    }
}

/** গোল ছবি-নির্বাচক: ট্যাপ করলে গ্যালারি খোলে, বাছা ছবি প্রিভিউ দেখায় */
@Composable
private fun PhotoPick(photo: Uri?, onPhoto: (Uri) -> Unit, current: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) onPhoto(u) }
    val bmp = remember(photo) {
        photo?.let {
            try {
                ctx.contentResolver.openInputStream(it)?.use { s -> BitmapFactory.decodeStream(s, null, BitmapFactory.Options().apply { inSampleSize = 4 }) }?.asImageBitmap()
            } catch (_: Throwable) { null }
        }
    }
    Box(Modifier.size(96.dp).clip(CircleShape).clickable { picker.launch("image/*") }, contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else current()
    }
}

private fun toast(ctx: android.content.Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()

/** নতুন চ্যানেল / গ্রুপ তৈরি */
@Composable
fun CreateChatScreen(isChannel: Boolean, onDone: (Long) -> Unit, onClose: () -> Unit) {
    val tg = tgPalette()
    val ctx = LocalContext.current
    BackHandler { onClose() }
    var title by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(tg.bg)) {
        TgHeaderBar {
            TgIconButton(Lucide.ArrowLeft) { onClose() }
            Text(if (isChannel) tr("New channel", "নতুন চ্যানেল") else tr("New group", "নতুন গ্রুপ"), Modifier.weight(1f).padding(start = 8.dp),
                color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (busy) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), color = Color.White, strokeWidth = 2.dp)
            else if (title.isNotBlank()) TgIconButton(Lucide.Check) {
                busy = true
                ChannelsRepo.createChat(ctx, isChannel, title.trim(), desc.trim(), photo, user.trim().removePrefix("@")) { id, err ->
                    busy = false
                    if (err != null) toast(ctx, err)
                    if (id != null) onDone(id)
                }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                PhotoPick(photo, { photo = it }) {
                    Box(Modifier.fillMaxSize().background(tg.accent), contentAlignment = Alignment.Center) { LucideIcon(Lucide.Plus, tint = Color.White) }
                }
            }
            TgField(if (isChannel) tr("Channel name", "চ্যানেলের নাম") else tr("Group name", "গ্রুপের নাম"), title, { title = it })
            TgField(tr("Description (optional)", "বিবরণ (ঐচ্ছিক)"), desc, { desc = it }, singleLine = false)
            TgField(tr("Public link (optional)", "পাবলিক লিংক (ঐচ্ছিক)"), user, { user = it.trim() }, prefix = "t.me/")
            Text(tr("With a public link anyone can find and join. Leave empty for a private one.", "পাবলিক লিংক দিলে যে কেউ খুঁজে জয়েন করতে পারবে। ফাঁকা রাখলে প্রাইভেট থাকবে।"),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = tg.sub)
        }
    }
}

/** চ্যানেল/গ্রুপ এডিট: ছবি, নাম, বিবরণ, লিংক, মেম্বার, অ্যাডমিন, ইনভাইট লিংক, ডিলিট */
@Composable
fun EditChatScreen(chatId: Long, onClose: () -> Unit, onDeleted: () -> Unit) {
    val tg = tgPalette()
    val ctx = LocalContext.current
    val chat = ChannelsRepo.chatById(chatId)
    var info by remember { mutableStateOf<ChannelsRepo.ChatInfo?>(null) }
    LaunchedEffect(chatId) { ChannelsRepo.loadInfo(chatId) { info = it } }
    val owners by ChannelsRepo.owner.collectAsState()
    var sub by remember { mutableStateOf(0) }   // 1 মেম্বার, 2 অ্যাডমিন
    if (sub != 0) { MembersScreen(chatId, sub == 2, sub == 1) { sub = 0 }; return }
    BackHandler { onClose() }
    val t0 = info?.title ?: chat?.title ?: ""
    val d0 = info?.desc ?: ""
    val u0 = info?.link ?: ""
    var title by remember(info) { mutableStateOf(t0) }
    var desc by remember(info) { mutableStateOf(d0) }
    var user by remember(info) { mutableStateOf(u0) }
    var photo by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var delDlg by remember { mutableStateOf(false) }
    val isChannel = (info?.kind ?: chat?.kind) == ChatKind.CHANNEL
    if (delDlg) AlertDialog(
        onDismissRequest = { delDlg = false },
        title = { Text(if (isChannel) tr("Delete channel?", "চ্যানেল ডিলিট করবেন?") else tr("Delete group?", "গ্রুপ ডিলিট করবেন?")) },
        text = { Text(tr("This cannot be undone.", "এটি আর ফেরানো যাবে না।")) },
        confirmButton = { TextButton(onClick = { delDlg = false; ChannelsRepo.deleteChat(chatId); onDeleted() }) { Text(tr("Delete", "ডিলিট"), color = Color(0xFFE53935)) } },
        dismissButton = { TextButton(onClick = { delDlg = false }) { Text(tr("Cancel", "বাতিল")) } }
    )
    Column(Modifier.fillMaxSize().background(tg.bg)) {
        TgHeaderBar {
            TgIconButton(Lucide.ArrowLeft) { onClose() }
            Text(tr("Edit", "এডিট"), Modifier.weight(1f).padding(start = 8.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (busy) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), color = Color.White, strokeWidth = 2.dp)
            else TgIconButton(Lucide.Check) {
                busy = true
                ChannelsRepo.editChat(
                    ctx, chatId,
                    title.trim().takeIf { it.isNotEmpty() && it != t0 }, desc.trim().takeIf { it != d0 }, photo,
                    user.trim().removePrefix("@").takeIf { it != u0 }
                ) { err -> busy = false; if (err != null) toast(ctx, err) else onClose() }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                PhotoPick(photo, { photo = it }) { if (chat != null) AvatarImage(chat.photoFileId, chat.title, 96) }
            }
            TgField(tr("Name", "নাম"), title, { title = it })
            TgField(tr("Description", "বিবরণ"), desc, { desc = it }, singleLine = false)
            TgField(tr("Public link", "পাবলিক লিংক"), user, { user = it.trim() }, prefix = "t.me/")
            Box(Modifier.fillMaxWidth().height(8.dp).background(tg.gap))
            TgInfo(tr("Invite link", "ইনভাইট লিংক"), tr("Tap to copy", "কপি করতে চাপুন")) {
                ChannelsRepo.inviteLink(chatId) { l -> if (l != null) {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("", l)); toast(ctx, tr("Link copied", "লিংক কপি হয়েছে"))
                } else toast(ctx, tr("Could not create link", "লিংক তৈরি হয়নি")) }
            }
            TgInfo(tr("Members", "মেম্বার"), (info?.members ?: 0).toString()) { sub = 1 }
            TgInfo(tr("Administrators", "অ্যাডমিন"), tr("View list", "তালিকা দেখুন")) { sub = 2 }
            if (chatId in owners) {
                Box(Modifier.fillMaxWidth().height(8.dp).background(tg.gap))
                Text(if (isChannel) tr("Delete channel", "চ্যানেল ডিলিট") else tr("Delete group", "গ্রুপ ডিলিট"),
                    Modifier.fillMaxWidth().clickable { delDlg = true }.padding(16.dp), color = Color(0xFFE53935), fontSize = 16.sp)
            }
        }
    }
}

@Composable
fun MembersScreen(chatId: Long, admins: Boolean, canAdd: Boolean, onClose: () -> Unit) {
    val tg = tgPalette()
    val ctx = LocalContext.current
    BackHandler { onClose() }
    var list by remember { mutableStateOf<List<Triple<Long, String, String>>?>(null) }
    var reload by remember { mutableStateOf(0) }
    var addDlg by remember { mutableStateOf(false) }
    var uname by remember { mutableStateOf("") }
    LaunchedEffect(chatId, admins, reload) { ChannelsRepo.loadMembers(chatId, admins) { list = it } }
    if (addDlg) AlertDialog(
        onDismissRequest = { addDlg = false },
        title = { Text(tr("Add member", "মেম্বার যোগ")) },
        text = { OutlinedTextField(uname, { uname = it }, singleLine = true, placeholder = { Text("@username") }) },
        confirmButton = {
            TextButton(onClick = {
                val u = uname.trim().removePrefix("@"); addDlg = false; uname = ""
                if (u.isNotEmpty()) ChannelsRepo.addMember(chatId, u) { err -> if (err != null) toast(ctx, err) else { toast(ctx, tr("Added", "যোগ হয়েছে")); reload++ } }
            }) { Text(tr("Add", "যোগ")) }
        },
        dismissButton = { TextButton(onClick = { addDlg = false }) { Text(tr("Cancel", "বাতিল")) } }
    )
    Column(Modifier.fillMaxSize().background(tg.bg)) {
        TgHeaderBar {
            TgIconButton(Lucide.ArrowLeft) { onClose() }
            Text(if (admins) tr("Administrators", "অ্যাডমিন") else tr("Members", "মেম্বার"), Modifier.weight(1f).padding(start = 8.dp),
                color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (canAdd) TgIconButton(Lucide.Plus) { addDlg = true }
        }
        val l = list
        if (l == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else LazyColumn(Modifier.fillMaxSize()) {
            items(l, key = { it.first }) { (_, name, role) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(tgAvatarColor(name)), contentAlignment = Alignment.Center) {
                        Text(name.trim().take(1).uppercase(), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(name, Modifier.weight(1f), fontSize = 16.sp, color = tg.text, maxLines = 1)
                    if (role.isNotEmpty()) Text(if (role == "owner") tr("owner", "মালিক") else tr("admin", "অ্যাডমিন"), fontSize = 13.sp, color = tg.accent)
                }
            }
        }
    }
}
