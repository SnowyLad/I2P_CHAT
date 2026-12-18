package org.i2pchat

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Records short AAC voice notes (mono 16 kHz, 24 kbit/s: about 180 KB per minute). */
class VoiceRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    fun start(): Boolean {
        val f = File(ctx.cacheDir, "rec_${System.nanoTime()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(24_000)
            r.setAudioSamplingRate(16_000)
            r.setAudioChannels(1)
            r.setOutputFile(f.absolutePath)
            r.prepare(); r.start()
            rec = r; file = f; startedAt = System.currentTimeMillis(); true
        } catch (e: Exception) { runCatching { r.release() }; f.delete(); false }
    }

    /** Stops and returns (file, durationMs), or null if it failed or was too short. */
    fun stop(): Pair<File, Long>? {
        val r = rec ?: return null
        rec = null
        val dur = System.currentTimeMillis() - startedAt
        val f = file
        return try { r.stop(); r.release(); if (f != null && dur >= 800) f to dur else { f?.delete(); null } }
        catch (e: RuntimeException) { runCatching { r.release() }; f?.delete(); null }
    }

    fun cancel() { val r = rec ?: return; rec = null; runCatching { r.stop() }; runCatching { r.release() }; file?.delete() }
}

object VoicePlayer {
    /** Message id currently playing, and playback position as 0..1. */
    val playing = MutableStateFlow<Long?>(null)
    val position = MutableStateFlow(0f)
    private var mp: MediaPlayer? = null

    fun toggle(msgId: Long, path: String) {
        if (playing.value == msgId) { stop(); return }
        stop()
        val p = MediaPlayer()
        try {
            p.setDataSource(path); p.prepare()
            p.setOnCompletionListener { stop() }
            p.start()
            mp = p; playing.value = msgId
        } catch (e: Exception) { runCatching { p.release() }; return }
        Thread {
            while (playing.value == msgId) {
                val cur = mp ?: break
                val d = runCatching { cur.duration }.getOrDefault(0)
                if (d > 0) position.value = runCatching { cur.currentPosition }.getOrDefault(0).toFloat() / d
                Thread.sleep(100)
            }
        }.start()
    }

    fun stop() {
        runCatching { mp?.stop() }; runCatching { mp?.release() }
        mp = null; playing.value = null; position.value = 0f
    }
}
