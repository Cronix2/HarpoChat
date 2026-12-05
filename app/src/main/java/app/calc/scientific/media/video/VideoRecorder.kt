// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import app.calc.scientific.media.voice.AacCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Enregistrement de la caméra de l'app, en mémoire seulement (note 2026-12-05-video-anonymisee-design.md).
 *
 * Chaque image de la caméra est réduite au format de sortie et codée en H.264 à haut débit ;
 * l'orientation est notée dans le MP4 (la seconde passe du transcodeur la reporte sur les pixels).
 * Le son (PCM 16 kHz, fourni à l'arrêt) est codé dans le même MP4. Rien n'est écrit sur le disque :
 * ce MP4 brut reste en mémoire jusqu'à son traitement, puis l'appelant l'efface.
 *
 * Les méthodes sont synchronisées : la caméra appelle [onFrame] sur son fil, l'écran appelle [stop].
 */
class VideoRecorder(private val maxUs: Long = VideoFormat.MAX_US, private val onLimit: () -> Unit = {}) {
    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs

    private var writer: Mp4Writer? = null
    private var encoder: H264Encoder? = null
    private var frame: I420? = null
    private var firstNs = -1L
    private var lastUs = -1L
    private var closed = false
    private var limited = false

    /** Image de [srcW]×[srcH] tournée de [rotation], prise à [timestampNs]. False si l'enregistrement est fini. */
    @Synchronized
    fun onFrame(srcW: Int, srcH: Int, y: Plane, u: Plane, v: Plane, rotation: Int, timestampNs: Long): Boolean {
        if (closed || limited) return false
        if (firstNs < 0) {
            firstNs = timestampNs
            // Format de sortie sans rotation : les pixels gardent l'orientation du capteur.
            val (w, h) = VideoFormat.outputSize(srcW, srcH, 0)
            val out = Mp4Writer(w, h, rotation)
            writer = out
            frame = I420(w, h)
            encoder = H264Encoder(w, h, RECORD_BPS, out)
        }
        val pts = (timestampNs - firstNs) / 1000
        if (pts <= lastUs) return true
        if (pts >= maxUs) {
            limited = true
            onLimit()
            return false
        }
        val f = frame!!
        f.sample(srcW, srcH, y, u, v, 0)
        encoder!!.encode(f, pts)
        lastUs = pts
        _elapsedMs.value = pts / 1000
        return true
    }

    /** Fin de l'enregistrement : MP4 en mémoire (avec [pcm16k] comme son, s'il est fourni), ou null sans image. */
    @Synchronized
    fun stop(pcm16k: ShortArray?): ByteArray? {
        if (closed) return null
        closed = true
        val enc = encoder ?: return null
        val out = writer!!
        try {
            enc.finish()
            if (pcm16k != null && pcm16k.isNotEmpty()) {
                val adts = AacCodec.encode(pcm16k)
                AudioPrep.writeAac(out, adts)
                adts.fill(0)
            }
            return out.finish()
        } finally {
            release()
        }
    }

    /** Abandon : tout est libéré et effacé. */
    @Synchronized
    fun wipe() {
        closed = true
        release()
    }

    private fun release() {
        runCatching { encoder?.close() }
        encoder = null
        writer = null
        frame?.wipe()
        frame = null
    }

    companion object {
        /** Débit de l'enregistrement brut, réencodé ensuite à 900 kbit/s : environ 11 Mo pour 30 s. */
        const val RECORD_BPS = 3_000_000
    }
}
