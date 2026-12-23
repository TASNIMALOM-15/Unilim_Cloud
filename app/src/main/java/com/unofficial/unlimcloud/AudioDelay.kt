package com.unofficial.unlimcloud

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * অডিও ডিলে: ধনাত্মক মান = অডিও দেরিতে (শুরুতে নীরবতা যোগ),
 * ঋণাত্মক মান = অডিও আগে (শুরুর অংশ বাদ)। চলতি অবস্থাতেও বদলানো যায়।
 * শুধু PCM অডিতে কাজ করে (HDMI passthrough-এ নয়)।
 */
@UnstableApi
class AudioDelayProcessor : BaseAudioProcessor() {
    @Volatile private var targetMs = 0
    private var applied = 0L
    private var rate = 0
    private var frameSize = 0

    fun setDelayMs(ms: Int) { targetMs = ms }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        rate = inputAudioFormat.sampleRate
        frameSize = inputAudioFormat.bytesPerFrame
        return inputAudioFormat
    }

    override fun onFlush() {
        applied = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (frameSize <= 0) {
            val out = replaceOutputBuffer(inputBuffer.remaining())
            out.put(inputBuffer)
            out.flip()
            return
        }
        val inFrames = inputBuffer.remaining() / frameSize
        val target = targetMs.toLong() * rate / 1000L
        val delta = target - applied
        var silence = 0
        var skip = 0
        if (delta > 0) silence = delta.coerceAtMost(Int.MAX_VALUE.toLong() / 16).toInt()
        else if (delta < 0) skip = minOf(-delta, inFrames.toLong()).toInt()
        applied += silence.toLong() - skip.toLong()
        inputBuffer.position(inputBuffer.position() + skip * frameSize)
        val out = replaceOutputBuffer(silence * frameSize + inputBuffer.remaining())
        if (silence > 0) out.put(ByteArray(silence * frameSize))
        out.put(inputBuffer)
        out.flip()
    }
}
