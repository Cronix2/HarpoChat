// SPDX-License-Identifier: MIT
package app.calc.scientific.media.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Lecture d'un son en mémoire (mono 16 kHz). Un seul son à la fois ; [stop] libère tout. */
class VoicePlayer(private val scope: CoroutineScope) {
    private val _position = MutableStateFlow(0f)
    /** Avancement de la lecture en cours (0 à 1). */
    val position: StateFlow<Float> = _position
    private val _playing = MutableStateFlow<String?>(null)
    /** Clé du son en cours de lecture, ou null. */
    val playing: StateFlow<String?> = _playing

    private var track: AudioTrack? = null
    private var ticker: Job? = null

    /** Joue [pcm] sous la clé [key] (un message, ou l'aperçu) ; arrête la lecture précédente. */
    fun play(key: String, pcm: ShortArray, onEnd: () -> Unit = {}) {
        stop()
        if (pcm.isEmpty()) return
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(VoiceMorph.FS).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
        }.getOrNull() ?: return
        if (t.write(pcm, 0, pcm.size) < 0) { t.release(); return }
        track = t
        _playing.value = key
        _position.value = 0f
        t.play()
        ticker = scope.launch {
            while (isActive) {
                val head = runCatching { t.playbackHeadPosition }.getOrDefault(pcm.size)
                _position.value = (head.toFloat() / pcm.size).coerceIn(0f, 1f)
                if (head >= pcm.size) break
                delay(40)
            }
            ticker = null
            release()
            onEnd()
        }
    }

    fun stop() {
        ticker?.cancel()
        ticker = null
        release()
    }

    private fun release() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
        _playing.value = null
        _position.value = 0f
    }
}
