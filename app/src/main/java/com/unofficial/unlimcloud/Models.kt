package com.unofficial.unlimcloud

// অ্যাপের ডেটা মডেল, enum ও ফোল্ডার-ক্যাপশন হেল্পার (আগে TdManager.kt-তে ছিল)

enum class Auth { NeedCredentials, Starting, WaitPhone, WaitCode, WaitPassword, Ready, Unsupported }

enum class Filter { ALL, DOCS, MEDIA, AUDIO }

enum class Kind { DOC, MEDIA, AUDIO }

enum class SortMode(private val en: String, private val bn: String) {
    DATE_DESC("Newest first", tr("Newest first", "নতুন আগে")),
    DATE_ASC("Oldest first", tr("Oldest first", "পুরনো আগে")),
    NAME_ASC("Name A → Z", tr("Name A → Z", "নাম A → Z")),
    NAME_DESC("Name Z → A", tr("Name Z → A", "নাম Z → A")),
    SIZE_DESC("Largest first", tr("Largest first", "বড় আগে")),
    SIZE_ASC("Smallest first", tr("Smallest first", "ছোট আগে"));

    val label: String get() = tr(en, bn)
}

/** ডাউনলোড শেষে কী করা হবে */
enum class DownloadAction { SAVE, OPEN, SHARE, VIEW }

/** একটি ট্রান্সফারের অবস্থা: চলছে / সারিতে অপেক্ষায় / বিরতিতে */
enum class TState { ACTIVE, QUEUED, PAUSED }

/** ডাউনলোড শেষ হলে UI-কে ফাইল খুলতে/শেয়ার করতে বলার অনুরোধ */
data class FileAction(val path: String, val name: String, val share: Boolean)

data class CloudFile(
    val messageId: Long,
    val fileId: Int,
    val name: String,
    val size: Long,
    val date: Int,
    val kind: Kind,
    val mini: ByteArray? = null,     // মেসেজের সাথেই আসা অতি ছোট (কম রেজোলিউশনের) প্রিভিউ
    val thumbFileId: Int = 0,        // আসল থাম্বনেইল ফাইলের আইডি (০ = নেই)
    val thumbPath: String = "",      // থাম্বনেইল আগে থেকেই নামানো থাকলে তার পাথ
    val caption: String = "",        // মেসেজের ক্যাপশন (প্রথম লাইনে "📁 ফোল্ডার" থাকতে পারে)
    val folder: String = "",         // ক্যাপশন থেকে পাওয়া ফোল্ডারের নাম ("" = ফোল্ডারহীন)
    val enc: Boolean = false         // true = এনক্রিপ্টেড ভল্টের ফাইল (ডাউনলোডের পর ডিক্রিপ্ট লাগে)
)

data class Transfer(
    val fileId: Int,
    val name: String,
    val progress: Float,
    val upload: Boolean,
    val messageId: Long = 0L,      // আপলোডের ক্ষেত্রে অস্থায়ী মেসেজ আইডি
    val preparing: Boolean = false, // true হলে ফাইল এখনো ক্যাশে কপি হচ্ছে/অপেক্ষায়
    val state: TState = TState.ACTIVE,
    val total: Long = 0L,           // মোট সাইজ (বাইট)
    val speed: Long = 0L            // বর্তমান গতি (বাইট/সেকেন্ড)
)

data class FailedUpload(val id: Long, val name: String, val dirPath: String, val folder: String = "")

data class FailedDownload(val file: CloudFile, val action: DownloadAction)

data class DoneItem(val name: String, val upload: Boolean, val time: Long)

const val FOLDER_MARK = "📁"

/**
 * অ্যাপের নিজস্ব ফোল্ডার-চিহ্ন: অদৃশ্য দুটি U+2063 + 📁। টেলিগ্রামে শুধু 📁 দেখায়,
 * কিন্তু মানুষের লেখা ক্যাপশনে এটা থাকে না — তাই শুধু 📁 দিয়ে শুরু হলেই আর ফোল্ডার হয় না।
 */
const val FOLDER_TAG = "\u2063\u2063$FOLDER_MARK"

/** পুরনো ভার্সনের "📁 নাম" ক্যাপশন → নতুন চিহ্নসহ ক্যাপশন (একবারের মাইগ্রেশনের জন্য); পুরনো না হলে null */
fun migrateLegacyCaption(caption: String): String? {
    val lines = caption.lines()
    val first = lines.firstOrNull()?.trim() ?: return null
    if (caption.startsWith(FOLDER_TAG) || !first.startsWith(FOLDER_MARK)) return null
    val name = first.removePrefix(FOLDER_MARK).trim()
    if (name.isEmpty()) return null
    val rest = lines.drop(1).joinToString("\n").trim()
    return if (rest.isEmpty()) "$FOLDER_TAG $name" else "$FOLDER_TAG $name\n$rest"
}

/** ক্যাপশনের প্রথম লাইন অ্যাপের ফোল্ডার-চিহ্ন হলে নামটি ফেরত দেয়। */
fun parseFolder(caption: String): String {
    val first = caption.lineSequence().firstOrNull() ?: return ""
    return if (first.startsWith(FOLDER_TAG)) first.removePrefix(FOLDER_TAG).trim() else ""
}

/** ক্যাপশন থেকে ফোল্ডারের লাইনটি বাদ দেয়। */
fun stripFolder(caption: String): String {
    val lines = caption.lines()
    if (lines.isNotEmpty() && lines[0].startsWith(FOLDER_TAG)) return lines.drop(1).joinToString("\n").trim()
    return caption.trim()
}

fun withFolder(caption: String, folder: String): String {
    val rest = stripFolder(caption)
    return when {
        folder.isEmpty() -> rest
        rest.isEmpty() -> "$FOLDER_TAG $folder"
        else -> "$FOLDER_TAG $folder\n$rest"
    }
}
