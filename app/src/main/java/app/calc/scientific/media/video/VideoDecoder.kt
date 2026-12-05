// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import android.media.AudioFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.FileDescriptor
import java.nio.ByteOrder

/** Vidéo à traiter : un fichier de la galerie (lu sans copie) ou un MP4 en mémoire (caméra de l'app). */
sealed class VideoInput {
    class File(val fd: FileDescriptor) : VideoInput()
    class Memory(val mp4: ByteArray) : VideoInput()
}

/** Ce qu'on sait d'une vidéo avant de la décoder. */
class VideoProbe(val width: Int, val height: Int, val rotation: Int, val durationUs: Long, val hasAudio: Boolean)

/** Son décodé : PCM 16 bits entrelacé. */
class Pcm(val samples: ShortArray, val rate: Int, val channels: Int)

/** Décodage image par image et décodage du son, avec les codecs intégrés d'Android. */
object VideoDecoder {
    private const val TIMEOUT_US = 10_000L

    fun open(input: VideoInput): MediaExtractor = MediaExtractor().apply {
        when (input) {
            is VideoInput.File -> setDataSource(input.fd)
            is VideoInput.Memory -> setDataSource(MemorySource(input.mp4))
        }
    }

    private fun track(ex: MediaExtractor, prefix: String): Int? =
        (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true }

    fun probe(input: VideoInput): VideoProbe {
        val ex = open(input)
        try {
            val v = track(ex, "video/") ?: throw IllegalArgumentException("pas de piste vidéo")
            val f = ex.getTrackFormat(v)
            val rotation = if (f.containsKey(MediaFormat.KEY_ROTATION)) f.getInteger(MediaFormat.KEY_ROTATION) else 0
            val duration = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
            return VideoProbe(f.getInteger(MediaFormat.KEY_WIDTH), f.getInteger(MediaFormat.KEY_HEIGHT), ((rotation % 360) + 360) % 360, duration, track(ex, "audio/") != null)
        } finally {
            ex.release()
        }
    }

    /**
     * Décode la piste vidéo jusqu'à [maxUs] (exclu) et passe chaque image à [onFrame] avec son temps
     * (depuis le début) et ses dimensions codées. L'image n'est valable que pendant l'appel.
     * Une exception levée par [onFrame] (annulation comprise) arrête tout ; les codecs sont libérés.
     */
    fun frames(input: VideoInput, maxUs: Long, onFrame: (Image, Long, Int, Int) -> Unit): Int {
        val ex = open(input)
        var codec: MediaCodec? = null
        try {
            val v = track(ex, "video/") ?: throw IllegalArgumentException("pas de piste vidéo")
            val format = ex.getTrackFormat(v)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            ex.selectTrack(v)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var base = -1L
            var inputDone = false
            var count = 0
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
                    if (info.size > 0 && pts < maxUs) {
                        val image = c.getOutputImage(o)
                        if (image != null) {
                            try {
                                onFrame(image, pts, image.cropRect.width(), image.cropRect.height())
                                count++
                            } finally {
                                image.close()
                            }
                        }
                    }
                    c.releaseOutputBuffer(o, false)
                    if (end) return count
                }
            }
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            ex.release()
        }
    }

    /** Son de la vidéo jusqu'à [maxUs], ou null sans piste son. [check] est appelé à chaque tampon. */
    fun audio(input: VideoInput, maxUs: Long, check: () -> Unit = {}): Pcm? {
        val ex = open(input)
        var codec: MediaCodec? = null
        try {
            val a = track(ex, "audio/") ?: return null
            val format = ex.getTrackFormat(a)
            ex.selectTrack(a)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            var out = ShortArray(rate * channels * 2)
            var size = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var base = -1L
            while (true) {
                check()
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (base < 0 && n >= 0) base = ex.sampleTime
                        if (n < 0 || ex.sampleTime - base >= maxUs) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buf = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val cap = (maxUs * rate / 1_000_000L * channels).toInt()
                    val n = if (float) info.size / 4 else info.size / 2
                    if (size + n > out.size) out = out.copyOf(maxOf(out.size * 2, size + n)).also { out.fill(0) }
                    if (float) { val fb = buf.asFloatBuffer(); for (k in 0 until n) out[size + k] = (fb.get(k).coerceIn(-1f, 1f) * 32767).toInt().toShort() }
                    else buf.asShortBuffer().get(out, size, n)
                    size = minOf(size + n, cap)
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    c.releaseOutputBuffer(o, false)
                    if (end || size >= cap) return Pcm(out.copyOf(size).also { out.fill(0) }, rate, channels)
                }
            }
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            ex.release()
        }
    }
}
