package com.unofficial.unlimcloud

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * অ্যাপ ক্র্যাশ করলে কারণটি ফোনের ভেতরে `files/logs/crash.log`-এ লিখে রাখে,
 * যাতে Menu থেকে সেটি শেয়ার করে সমস্যা ধরা যায়।
 */
object CrashLogger {
    private const val MAX_BYTES = 200 * 1024L

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                write(app, thread, error)
            } catch (_: Throwable) {
                // লগ লিখতে না পারলেও ক্র্যাশ হ্যান্ডলিং থামানো যাবে না
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun file(context: Context): File = File(File(context.filesDir, "logs"), "crash.log")

    fun hasLog(context: Context): Boolean = file(context).let { it.exists() && it.length() > 0 }

    fun clear(context: Context) {
        file(context).delete()
    }

    private fun write(context: Context, thread: Thread, error: Throwable) {
        val f = file(context)
        f.parentFile?.mkdirs()
        if (f.exists() && f.length() > MAX_BYTES) f.delete()   // ফাইল যেন বড় না হয়
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (_: Throwable) {
            "?"
        }
        f.appendText(
            "==== $time | v$version | Android ${android.os.Build.VERSION.SDK_INT} | " +
                "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} | thread=${thread.name}\n" +
                android.util.Log.getStackTraceString(error) + "\n"
        )
    }
}
