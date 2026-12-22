package com.unofficial.unlimcloud

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * চলমান আপলোডের অবস্থা ডিস্কে রাখে: অ্যাপ বন্ধ/ক্র্যাশ/প্রসেস কিল হলেও পরের বার
 * যেখানে থেমেছিল সেখান থেকে আবার চালু করা যায়। (হালকা: প্রতি ফাইলে ৩-৪ বার ছোট JSON লেখা)
 */
internal object UploadJournal {
    const val COPY = "COPY"       // ক্যাশে কপি চলছিল
    const val QUEUED = "QUEUED"   // কপি শেষ, পাঠানোর অপেক্ষায়
    const val SENT = "SENT"       // TDLib-এ আপলোড চলছিল (TDLib নিজেই বাকি অংশ থেকে চালায়)
    const val META = "META"       // মূল ফাইল গেছে; প্রিভিউ (সাইডকার) পাঠানো বাকি
    const val FAILED = "FAILED"   // ব্যর্থ; পরের বার আবার চেষ্টা হবে

    class Entry(
        val dir: String, val name: String, val folder: String, val uri: String,
        var state: String, var msgId: Long
    )

    private var prefs: SharedPreferences? = null
    private val map = LinkedHashMap<String, Entry>()

    @Synchronized
    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.getSharedPreferences("unlim_uploads", Context.MODE_PRIVATE)
        prefs = p
        try {
            val arr = JSONArray(p.getString("j", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val e = Entry(
                    o.getString("d"), o.getString("n"), o.optString("f"), o.optString("u"),
                    o.optString("s", QUEUED), o.optLong("m")
                )
                map[e.dir] = e
            }
        } catch (_: Exception) {
            map.clear()
        }
    }

    @Synchronized fun put(e: Entry) { map[e.dir] = e; save() }

    @Synchronized
    fun setState(dir: String, state: String, msgId: Long = 0L) {
        val e = map[dir] ?: return
        e.state = state
        e.msgId = msgId
        save()
    }

    @Synchronized fun remove(dir: String) { if (map.remove(dir) != null) save() }

    @Synchronized fun clear() { map.clear(); save() }

    @Synchronized fun all(): List<Entry> = map.values.toList()

    private fun save() {
        val arr = JSONArray()
        map.values.forEach {
            arr.put(JSONObject().put("d", it.dir).put("n", it.name).put("f", it.folder)
                .put("u", it.uri).put("s", it.state).put("m", it.msgId))
        }
        prefs?.edit()?.putString("j", arr.toString())?.apply()
    }
}
