// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import android.view.Surface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import java.nio.ByteBuffer

/**
 * Encodeur H.264 profil de base (pas d'images B : les temps restent croissants pour [Mp4Writer]),
 * nourri d'images [I420] en mémoire, ou, avec [surfaceInput], d'images dessinées par la carte
 * graphique sur [inputSurface]. Les images codées partent directement dans [out].
 */
class H264Encoder(
    private val width: Int, private val height: Int, bps: Int, private val out: Mp4Writer, fps: Int = VideoFormat.FPS_MAX,
    private val surfaceInput: Boolean = false
) : AutoCloseable {
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var configured = false

    /** Surface où la carte graphique dessine les images (mode [surfaceInput]). */
    val inputSurface: Surface?

    init {
        // Niveau 3.1 si possible ; sinon le même format sans niveau (removeKey n'existe qu'à partir d'Android 10).
        fun format(withLevel: Boolean) = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                if (surfaceInput) MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface else MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            if (withLevel) setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
        }
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        var format = format(withLevel = true)
        val name = list.findEncoderForFormat(format)
            ?: list.findEncoderForFormat(format(withLevel = false).also { format = it })
            ?: throw IllegalStateException("aucun encodeur H.264")
        codec = MediaCodec.createByCodecName(name)
        // Le débit demandé est ramené dans la plage de l'encodeur (sinon il refuserait le format).
        val type = codec.codecInfo.getCapabilitiesForType(MIME)
        format.setInteger(MediaFormat.KEY_BIT_RATE, type.videoCapabilities.bitrateRange.clamp(bps))
        // Débit constant si l'encodeur le permet : la taille finale suit mieux la cible.
        val caps = type.encoderCapabilities
        if (caps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)) {
            format.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = if (surfaceInput) codec.createInputSurface() else null
        codec.start()
    }

    /** Récupère les images déjà codées, sans attendre (mode [surfaceInput]). */
    fun pump() = drain(false)

    /** Code [frame] au temps [ptsUs]. */
    fun encode(frame: I420, ptsUs: Long) {
        val index = dequeueInput()
        val image = codec.getInputImage(index) ?: throw IllegalStateException("entrée d'encodeur sans image")
        val p = image.planes
        frame.writeTo(Plane(p[0].buffer, p[0].rowStride, p[0].pixelStride), Plane(p[1].buffer, p[1].rowStride, p[1].pixelStride), Plane(p[2].buffer, p[2].rowStride, p[2].pixelStride))
        codec.queueInputBuffer(index, 0, width * height * 3 / 2, ptsUs, 0)
        drain(false)
    }

    /** Fin du flux : vide l'encodeur. */
    fun finish() {
        if (surfaceInput) {
            codec.signalEndOfInputStream()
            return drain(true)
        }
        val index = dequeueInput()
        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(true)
    }

    private fun dequeueInput(): Int {
        while (true) {
            val i = codec.dequeueInputBuffer(TIMEOUT_US)
            if (i >= 0) return i
            drain(false)
        }
    }

    private fun drain(untilEnd: Boolean) {
        while (true) {
            val i = codec.dequeueOutputBuffer(info, if (untilEnd) TIMEOUT_US else 0)
            when {
                i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEnd) return
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    out.videoConfig(bytes(f.getByteBuffer("csd-0")!!), bytes(f.getByteBuffer("csd-1")!!))
                    configured = true
                }
                i >= 0 -> {
                    val buf = codec.getOutputBuffer(i)!!
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0) {
                        check(configured) { "image codée avant la configuration" }
                        val data = ByteArray(info.size)
                        buf.position(info.offset); buf.get(data)
                        out.addVideo(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                    }
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(i, false)
                    if (end) return
                }
            }
        }
    }

    override fun close() {
        runCatching { codec.stop() }
        inputSurface?.release()
        codec.release()
    }

    private companion object {
        const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        const val TIMEOUT_US = 10_000L
        fun bytes(b: ByteBuffer): ByteArray = ByteArray(b.remaining()).also { b.duplicate().get(it) }
    }
}
