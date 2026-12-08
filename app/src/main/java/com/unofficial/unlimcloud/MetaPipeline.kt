package com.unofficial.unlimcloud

import android.os.Process
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** একটি আপলোডের সাথে চলা প্রিভিউ/মেটাডাটা তৈরির কাজ */
class MetaJob(
    val dir: File,        // আপলোডের অস্থায়ী ফোল্ডার
    val file: File,       // কপি করা মূল ফাইল
    val name: String,
    val prep: PrepInfo?
) {
    @Volatile var cancelled = false
    @Volatile var built: File? = null
    @Volatile var buildDone = false
    @Volatile var mainId = 0L
    @Volatile var settled = false
}

/**
 * মূল ফাইল আপলোডের সাথে সাথেই (প্যারালাল, কম অগ্রাধিকারে) ভারী কাজ চলে।
 * মূল ফাইল পাঠানো শেষ + তৈরি শেষ — দুটোই হলে ছোট একটি "সাইডকার" ফাইল (UC-<আইডি>.ucm) পাঠানো হয়।
 * সাইডকার ব্যর্থ হলেও মূল আপলোড কখনো ব্যর্থ হয় না।
 */
object MetaPipeline {
    private val jobs = ConcurrentHashMap<Long, MetaJob>()

    private val pool = Executors.newFixedThreadPool(2) { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "uc-meta")
    }

    fun start(tempId: Long, job: MetaJob) {
        jobs[tempId] = job
        pool.execute {
            try {
                job.built = MediaPrep.buildSidecar(job)
            } catch (e: Throwable) {
                job.built = null
            }
            job.buildDone = true
            settle(job)
        }
    }

    fun has(tempId: Long): Boolean = jobs.containsKey(tempId)

    /** মূল ফাইল সফলভাবে পাঠানো হলে ডাকা হয় */
    fun onMainSent(tempId: Long, newMessageId: Long) {
        val job = jobs.remove(tempId) ?: return
        job.mainId = newMessageId
        settle(job)
    }

    /** আপলোড ব্যর্থ/বাতিল হলে */
    fun cancel(tempId: Long) {
        jobs.remove(tempId)?.cancelled = true
    }

    private fun settle(job: MetaJob) {
        synchronized(job) {
            if (job.settled || !job.buildDone || job.mainId == 0L) return
            job.settled = true
        }
        try {
            job.file.delete()    // মূল কপি আর লাগবে না, জায়গা ফিরিয়ে দিই
        } catch (_: Exception) {
        }
        val built = job.built
        if (built == null) {
            job.dir.deleteRecursively()
            return
        }
        TdManager.sendSidecar(job.mainId, built, job.dir)
    }
}
