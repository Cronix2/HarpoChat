// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import androidx.core.graphics.createBitmap
import app.calc.scientific.media.Face
import app.calc.scientific.media.MaskGeometry
import app.calc.scientific.media.voice.AacCodec
import app.calc.scientific.media.voice.VoiceMorph
import app.calc.scientific.security.Incidents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Anonymisation d'une vidéo : traitement processeur ([VideoTranscoder]) ou graphique ([GpuVideoTranscoder]). */
interface Transcoder {
    /** [videoBps] : débit imposé (tests) ; null, il est estimé d'après la durée ([VideoFormat.bitrateFor]). */
    suspend fun run(input: VideoInput, onProgress: (Float) -> Unit, videoBps: Int? = null): VideoResult
}

/**
 * Anonymisation d'une vidéo sur la carte graphique, en un seul décodage (décision du porteur du
 * projet, 2026-12-06 ; note 2026-12-06-v1.1-design.md).
 *
 * - Le décodeur dessine chaque image dans une texture ; elle est tournée et réduite dans une
 *   réserve de [SLOTS] cases ([FrameRenderer]).
 * - Toutes les 100 ms, une case est relue et passée à la détection des visages, à la taille de
 *   sortie, comme dans le traitement processeur.
 * - Une image ne sort de la réserve qu'une fois connues toutes les détections à ±0,4 s autour d'elle
 *   (même règle que [MaskTimeline]) : ses ovales sont alors dessinés en noir et l'image part à
 *   l'encodeur par sa surface.
 * - Le son est traité comme dans [VideoTranscoder]. Le débit est estimé d'après la durée : le
 *   réencodage à 70 % ne sert plus qu'en secours.
 *
 * Aucune image n'est écrite hors de la mémoire ; les cases sont effacées à la fin comme à l'abandon.
 */
class GpuVideoTranscoder(
    private val detect: (Bitmap) -> List<Face>,
    private val onAttempt: (Int) -> Unit = {}
) : Transcoder {
    override suspend fun run(input: VideoInput, onProgress: (Float) -> Unit, videoBps: Int?): VideoResult {
        val ctx = coroutineContext
        val probe = VideoDecoder.probe(input)
        val maxUs = VideoFormat.MAX_US
        val trimmed = probe.durationUs > maxUs
        val spanUs = minOf(probe.durationUs.takeIf { it > 0 } ?: maxUs, maxUs)
        val (ow, oh) = VideoFormat.outputSize(probe.width, probe.height, probe.rotation)
        var adts: ByteArray? = null
        try {
            adts = VideoDecoder.audio(input, maxUs) { ctx.ensureActive() }?.let { pcm ->
                val mono = AudioPrep.toMono16k(pcm.samples, pcm.rate, pcm.channels).also { pcm.samples.fill(0) }
                val morphed = VoiceMorph.transform(mono).also { mono.fill(0) }
                AacCodec.encode(morphed).also { morphed.fill(0) }
            }
            ctx.ensureActive()
            onProgress(0.05f)
            var bps = videoBps ?: VideoFormat.bitrateFor(spanUs, adts?.size ?: 0)
            repeat(2) {
                onAttempt(bps)
                val (mp4, lastUs) = pass(ctx, input, probe.rotation, ow, oh, bps, adts, spanUs.toFloat(), onProgress)
                if (mp4.size <= VideoFormat.MAX_BYTES) {
                    return VideoResult(mp4, (lastUs / 1000).toInt().coerceIn(1, VideoFormat.MAX_US.toInt() / 1000), ow, oh, trimmed)
                }
                mp4.fill(0)
                bps = (bps * 0.7).toInt()
            }
            throw TooLargeException()
        } finally {
            adts?.fill(0)
        }
    }

    /** Un passage complet : décodage, masques, codage. Rend le MP4 et la durée couverte. */
    private fun pass(
        ctx: CoroutineContext, input: VideoInput, rotation: Int, ow: Int, oh: Int, bps: Int,
        adts: ByteArray?, spanUs: Float, onProgress: (Float) -> Unit
    ): Pair<ByteArray, Long> {
        val writer = Mp4Writer(ow, oh)
        val timeline = MaskTimeline(WINDOW_US)
        val pixels = ByteBuffer.allocateDirect(ow * oh * 4).order(ByteOrder.nativeOrder())
        val bitmap = createBitmap(ow, oh)
        var last = -1L
        var step = MIN_STEP_US
        try {
            H264Encoder(ow, oh, bps, writer, surfaceInput = true).use { enc ->
                EglCore(enc.inputSurface!!).use { egl ->
                    FrameRenderer(ow, oh, rotation, SLOTS).use { r ->
                        DecodedFrames(r.externalTexture).use { frames ->
                            val ring = ArrayDeque<Pair<Int, Long>>()
                            val free = ArrayDeque((0 until SLOTS).toList())
                            var nextDetect = 0L
                            var lastAccepted = -1L

                            fun facesOf(slot: Int): List<Face> {
                                r.read(slot, pixels)
                                bitmap.copyPixelsFromBuffer(pixels)
                                return detect(bitmap)
                            }

                            /** Sort l'image la plus ancienne. [early] : sa fenêtre n'est pas complète, elle est détectée elle-même. */
                            fun emit(early: Boolean = false) {
                                val (slot, pts) = ring.removeFirst()
                                val masks = timeline.at(pts, ow, oh) +
                                    if (early) facesOf(slot).map(MaskGeometry::faceEllipse) else emptyList()
                                r.drawToScreen(slot, masks)
                                egl.present(pts)
                                enc.pump()
                                free.addLast(slot)
                                if (last >= 0) step = pts - last
                                last = pts
                            }

                            decodeToSurface(input, VideoFormat.MAX_US, frames.surface, accept = { pts ->
                                // 30 images par seconde au plus.
                                (lastAccepted < 0 || pts - lastAccepted >= MIN_STEP_US * 9 / 10).also { if (it) lastAccepted = pts }
                            }) { pts ->
                                ctx.ensureActive()
                                frames.await()
                                if (free.isEmpty()) emit(early = true)
                                val slot = free.removeFirst()
                                r.drawToSlot(slot, frames.matrix)
                                if (pts >= nextDetect) {
                                    nextDetect = pts + DETECT_EVERY_US
                                    timeline.add(pts, facesOf(slot))
                                }
                                ring.addLast(slot to pts)
                                // Toutes les détections jusqu'à pts sont faites : les images plus anciennes
                                // que pts − fenêtre ont leurs masques définitifs.
                                while (ring.isNotEmpty() && pts > ring.first().second + WINDOW_US) emit()
                                onProgress(0.05f + 0.95f * (pts / spanUs).coerceIn(0f, 1f))
                            }
                            while (ring.isNotEmpty()) emit()
                            enc.finish()
                        }
                    }
                }
            }
            adts?.let { AudioPrep.writeAac(writer, it) }
            return writer.finish() to (last + step)
        } finally {
            pixels.clear()
            while (pixels.hasRemaining()) pixels.put(0)
            bitmap.eraseColor(0)
            bitmap.recycle()
        }
    }

    /**
     * Décode la piste vidéo jusqu'à [maxUs] vers [surface]. Pour chaque image, [accept] décide si elle
     * est rendue ; si oui, elle est envoyée à la surface puis [onFrame] est appelé avec son temps.
     */
    private fun decodeToSurface(input: VideoInput, maxUs: Long, surface: Surface, accept: (Long) -> Boolean, onFrame: (Long) -> Unit) {
        val ex = VideoDecoder.open(input)
        var codec: MediaCodec? = null
        try {
            val v = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: throw IllegalArgumentException("pas de piste vidéo")
            val format = ex.getTrackFormat(v)
            ex.selectTrack(v)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, surface, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var base = -1L
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (base < 0 && n >= 0) base = ex.sampleTime
                        if (n < 0 || ex.sampleTime - base >= maxUs) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o >= 0) {
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val pts = info.presentationTimeUs - maxOf(base, 0)
                    val render = info.size > 0 && pts < maxUs && accept(pts)
                    c.releaseOutputBuffer(o, render)
                    if (render) onFrame(pts)
                    if (end) return
                }
            }
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            ex.release()
        }
    }

    companion object {
        private const val TIMEOUT_US = 10_000L
        const val DETECT_EVERY_US = 100_000L
        const val WINDOW_US = 400_000L
        private const val MIN_STEP_US = 1_000_000L / VideoFormat.FPS_MAX
        /** Fenêtre de 0,4 s à 30 images par seconde, plus l'image en cours et une marge. */
        const val SLOTS = 16

        /**
         * Traitement graphique, ou processeur si la carte graphique échoue (pilote, contexte refusé…).
         * Trop lourd et annulation remontent tels quels.
         */
        suspend fun runWithFallback(detect: (Bitmap) -> List<Face>, input: () -> VideoInput, onProgress: (Float) -> Unit): VideoResult =
            try {
                GpuVideoTranscoder(detect).run(input(), onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TooLargeException) {
                throw e
            } catch (t: Throwable) {
                Incidents.record("vidéo sur la carte graphique", t)
                onProgress(0f)
                VideoTranscoder(detect).run(input(), onProgress)
            }
    }
}
