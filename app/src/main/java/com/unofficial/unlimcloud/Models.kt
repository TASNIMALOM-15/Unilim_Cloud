package com.unofficial.unlimcloud

// অ্যাপের ডেটা মডেল, enum ও ফোল্ডার-ক্যাপশন হেল্পার (আগে TdManager.kt-তে ছিল)

enum class Auth { NeedCredentials, Starting, WaitPhone, WaitCode, WaitPassword, Ready, Unsupported }

enum class Filter { ALL, DOCS, MEDIA, AUDIO }

enum class Kind { DOC, MEDIA, AUDIO }

enum class SortMode(val label: String) {
    DATE_DESC("নতুন আগে"),
    DATE_ASC("পুরনো আগে"),
    NAME_ASC("নাম A → Z"),
    NAME_DESC("নাম Z → A"),
    SIZE_DESC("বড় আগে"),
    SIZE_ASC("ছোট আগে")
}

/** ডাউনলোড শেষে কী করা হবে */
enum class DownloadAction { SAVE, OPEN, SHARE }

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
    val folder: String = ""          // ক্যাপশন থেকে পাওয়া ফোল্ডারের নাম ("" = ফোল্ডারহীন)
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

/** ক্যাপশনের প্রথম লাইন "📁 নাম" হলে নামটি ফেরত দেয়। */
fun parseFolder(caption: String): String {
    val first = caption.lineSequence().firstOrNull()?.trim() ?: return ""
    return if (first.startsWith(FOLDER_MARK)) first.removePrefix(FOLDER_MARK).trim() else ""
}

/** ক্যাপশন থেকে ফোল্ডারের লাইনটি বাদ দেয়। */
fun stripFolder(caption: String): String {
    val lines = caption.lines()
    return if (lines.isNotEmpty() && lines[0].trim().startsWith(FOLDER_MARK)) {
        lines.drop(1).joinToString("\n").trim()
    } else {
        caption.trim()
    }
}

fun withFolder(caption: String, folder: String): String {
    val rest = stripFolder(caption)
    return when {
        folder.isEmpty() -> rest
        rest.isEmpty() -> "$FOLDER_MARK $folder"
        else -> "$FOLDER_MARK $folder\n$rest"
    }
}
