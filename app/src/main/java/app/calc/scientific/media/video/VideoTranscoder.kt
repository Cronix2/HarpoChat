// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import app.calc.scientific.media.Face
import app.calc.scientific.media.voice.AacCodec
import app.calc.scientific.media.voice.VoiceMorph
import kotlinx.coroutines.ensureActive
import java.security.SecureRandom
import kotlin.coroutines.coroutineContext
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/** Vidéo anonymisée, prête à partir. [trimmed] : la source dépassait 30 secondes. */
class VideoResult(val mp4: ByteArray, val durationMs: Int, val width: Int, val height: Int, val trimmed: Boolean)

/** La vidéo dépasse 4 Mio même après un réencodage à débit réduit. */
class TooLargeException : Exception("vidéo trop lourde")

/**
 * Anonymisation d'une vidéo en deux passes (note 2026-12-05-video-anonymisee-design.md).
 *
 * 1. Détection des visages sur une image toutes les 100 ms, réduite au format de sortie.
 * 2. Son : mono 16 kHz, voix transformée par [VoiceMorph], codé en AAC.
 * 3. Seconde lecture : chaque image est réduite, tournée, masquée selon la [MaskTimeline] puis codée.
 *    Au-delà de 4 Mio, un réencodage à 70 % du débit, puis [TooLargeException].
 *
 * Tout reste en mémoire. Les tampons sont effacés à la fin comme à l'abandon (annulation comprise).
 * [onAttempt] reçoit le débit de chaque essai d'encodage (pour les tests).
 */
class VideoTranscoder(
    private val detect: (Bitmap) -> List<Face>,
    private val rnd: Random = SecureRandom().asKotlinRandom(),
    private val onAttempt: (Int) -> Unit = {}
) {
    suspend fun run(input: VideoInput, onProgress: (Float) -> Unit, videoBps: Int = VideoFormat.VIDEO_BPS): VideoResult {
        val ctx = coroutineContext
        val probe = VideoDecoder.probe(input)
        val maxUs = VideoFormat.MAX_US
        val trimmed = probe.durationUs > maxUs
        val spanUs = minOf(probe.durationUs.takeIf { it > 0 } ?: maxUs, maxUs).toFloat()
        val (ow, oh) = VideoFormat.outputSize(probe.width, probe.height, probe.rotation)
        val frame = I420(ow, oh)
        val bitmap = createBitmap(ow, oh)
        val timeline = MaskTimeline()
        var adts: ByteArray? = null
        try {
            // 1. Détection.
            var nextDetect = 0L
            VideoDecoder.frames(input, maxUs) { image, pts, sw, sh ->
                ctx.ensureActive()
                if (pts >= nextDetect) {
                    nextDetect = pts + DETECT_EVERY_US
                    frame.sample(sw, sh, planeOf(image.planes[0]), planeOf(image.planes[1]), planeOf(image.planes[2]), probe.rotation)
                    val px = frame.toArgb()
                    bitmap.setPixels(px, 0, ow, 0, 0, ow, oh)
                    px.fill(0)
                    timeline.add(pts, detect(bitmap))
                }
                onProgress(0.45f * (pts / spanUs).coerceIn(0f, 1f))
            }
            // 2. Son.
            adts = VideoDecoder.audio(input, maxUs) { ctx.ensureActive() }?.let { pcm ->
                val mono = AudioPrep.toMono16k(pcm.samples, pcm.rate, pcm.channels).also { pcm.samples.fill(0) }
                val morphed = VoiceMorph.transform(mono).also { mono.fill(0) }
                AacCodec.encode(morphed).also { morphed.fill(0) }
            }
            ctx.ensureActive()
            onProgress(0.5f)
            // 3. Gravure et codage, deux essais au plus.
            val grid = NoiseGrid(ow, oh, rnd)
            var bps = videoBps
            repeat(2) {
                onAttempt(bps)
                val (mp4, lastUs) = encode(input, probe.rotation, ow, oh, bps, timeline, grid, frame, adts, spanUs, onProgress)
                if (mp4.size <= VideoFormat.MAX_BYTES) {
                    return VideoResult(mp4, (lastUs / 1000).toInt().coerceIn(1, VideoFormat.MAX_US.toInt() / 1000), ow, oh, trimmed)
                }
                mp4.fill(0)
                bps = (bps * 0.7).toInt()
            }
            throw TooLargeException()
        } finally {
            frame.wipe()
            bitmap.eraseColor(0)
            bitmap.recycle()
            adts?.fill(0)
        }
    }

    /** Une passe de codage. Rend le MP4 et la durée couverte (fin de la dernière image). */
    private suspend fun encode(
        input: VideoInput, rotation: Int, ow: Int, oh: Int, bps: Int, timeline: MaskTimeline, grid: NoiseGrid,
        frame: I420, adts: ByteArray?, spanUs: Float, onProgress: (Float) -> Unit
    ): Pair<ByteArray, Long> {
        val ctx = coroutineContext
        val writer = Mp4Writer(ow, oh)
        var last = -1L
        var step = MIN_STEP_US
        H264Encoder(ow, oh, bps, writer).use { enc ->
            VideoDecoder.frames(input, VideoFormat.MAX_US) { image, pts, sw, sh ->
                ctx.ensureActive()
                // 30 images par seconde au plus.
                if (last >= 0 && pts - last < MIN_STEP_US * 9 / 10) return@frames
                frame.sample(sw, sh, planeOf(image.planes[0]), planeOf(image.planes[1]), planeOf(image.planes[2]), rotation)
                frame.bake(timeline.at(pts, ow, oh), grid)
                enc.encode(frame, pts)
                if (last >= 0) step = pts - last
                last = pts
                onProgress(0.5f + 0.5f * (pts / spanUs).coerceIn(0f, 1f))
            }
            enc.finish()
        }
        adts?.let { AudioPrep.writeAac(writer, it) }
        return writer.finish() to (last + step)
    }

    private fun planeOf(p: android.media.Image.Plane) = Plane(p.buffer, p.rowStride, p.pixelStride)

    private companion object {
        const val DETECT_EVERY_US = 100_000L
        const val MIN_STEP_US = 1_000_000L / VideoFormat.FPS_MAX
    }
}
