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
    val prep: PrepInfo?,
    val keys: VaultCrypto.Keys? = null   // শুধু এনক্রিপ্টেড ভল্টের কাজে থাকে; থাকলে সাইডকার এনক্রিপ্ট হয়ে ভল্টে যায়
) {
    @Volatile var cancelled = false
    @Volatile var built: File? = null
    @Volatile var buildDone = false
    @Volatile var mainId = 0L
    @Volatile var settled = false
    @Volatile var tempId = 0L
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
        job.tempId = tempId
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
    fun holdsSlot(tempId: Long): Boolean = jobs[tempId]?.keys == null

    /** মূল ফাইল সফলভাবে পাঠানো হলে ডাকা হয় */
    fun onMainSent(tempId: Long, newMessageId: Long) {
        val job = jobs.remove(tempId) ?: return
        job.mainId = newMessageId
        UploadJournal.setState(job.dir.absolutePath, UploadJournal.META, newMessageId)   // কিল হলেও প্রিভিউ ফিরে আসবে
        settle(job)
    }

    /** অ্যাপ কিলের পর বাকি প্রিভিউ আবার তৈরি করে পাঠানো */
    fun resume(mainId: Long, job: MetaJob) {
        job.mainId = mainId
        pool.execute {
            try { job.built = MediaPrep.buildSidecar(job) } catch (e: Throwable) { job.built = null }
            job.buildDone = true
            settle(job)
        }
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
        if (job.keys != null) {
            // ভল্ট: থাম্বনেইল আর সাইডকার — দুটোই এনক্রিপ্ট করে ভল্ট-চ্যানেলে যায় (সাইডকার না হলেও থাম্বনেইল যাবে)
            EncVault.sendSidecars(job.mainId, built, job)
            return
        }
        if (built == null) {
            UploadJournal.remove(job.dir.absolutePath)
            job.dir.deleteRecursively()
            TdManager.releaseMetaSlot(job.tempId)
            return
        }
        TdManager.sendSidecar(job.mainId, built, job.dir, job.tempId)
    }
}
