// SPDX-License-Identifier: MIT
package app.calc.scientific.media.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.sqrt

/**
 * Enregistrement du micro en mémoire seulement (mono 16 kHz, 16 bits), [MAX_MS] au plus.
 * [stop] rend une copie et efface la mémoire interne ; l'appelant efface cette copie après usage.
 */
class VoiceRecorder(private val onLimit: () -> Unit = {}) {
    private val _level = MutableStateFlow(0f)
    /** Niveau du son (0 à 1), pour l'indicateur pendant l'enregistrement. */
    val level: StateFlow<Float> = _level
    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs

    private val lock = Any()
    private var buffer = ShortArray(RATE * 10)
    private var size = 0
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    /** Démarre l'enregistrement ; false sans permission micro ou si le micro est indisponible. */
    @SuppressLint("MissingPermission") // vérifiée par l'écran avant l'appel ; un refus lève SecurityException
    fun start(): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val r = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, READ * 4))
        }.getOrNull() ?: return false
        if (r.state != AudioRecord.STATE_INITIALIZED || runCatching { r.startRecording() }.isFailure) {
            r.release()
            return false
        }
        record = r
        running = true
        thread = Thread({ loop(r) }, "voice-record").apply { start() }
        return true
    }

    private fun loop(r: AudioRecord) {
        val chunk = ShortArray(READ)
        while (running) {
            val n = r.read(chunk, 0, chunk.size)
            if (n <= 0) continue
            val limitReached: Boolean
            synchronized(lock) {
                val room = MAX_SAMPLES - size
                val take = minOf(n, room)
                if (size + take > buffer.size) {
                    val bigger = buffer.copyOf(minOf(MAX_SAMPLES, buffer.size * 2))
                    buffer.fill(0)
                    buffer = bigger
                }
                chunk.copyInto(buffer, size, 0, take)
                size += take
                limitReached = size >= MAX_SAMPLES
            }
            var sum = 0.0
            for (i in 0 until n) sum += chunk[i].toDouble() * chunk[i]
            _level.value = (sqrt(sum / n) / 8000.0).coerceIn(0.0, 1.0).toFloat()
            _elapsedMs.value = size * 1000L / RATE
            if (limitReached) {
                running = false
                onLimit()
            }
        }
        chunk.fill(0)
    }

    /** Arrête l'enregistrement et rend le son enregistré ; la mémoire interne est effacée. */
    fun stop(): ShortArray {
        halt()
        synchronized(lock) {
            val out = buffer.copyOf(size)
            buffer.fill(0)
            size = 0
            return out
        }
    }

    /** Arrête tout et efface le son enregistré (sortie de l'écran, verrouillage). */
    fun wipe() {
        halt()
        synchronized(lock) { buffer.fill(0); size = 0 }
        _elapsedMs.value = 0
        _level.value = 0f
    }

    private fun halt() {
        running = false
        thread?.takeIf { it != Thread.currentThread() }?.join(500)
        thread = null
        record?.let { runCatching { it.stop() }; it.release() }
        record = null
        _level.value = 0f
    }

    companion object {
        const val RATE = VoiceMorph.FS
        const val MAX_MS = 120_000L
        private const val MAX_SAMPLES = (RATE * MAX_MS / 1000).toInt()
        private const val READ = RATE / 10
    }
}
