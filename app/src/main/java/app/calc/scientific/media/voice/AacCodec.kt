// SPDX-License-Identifier: MIT
package app.calc.scientific.media.voice

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * AAC-LC mono 16 kHz à 24 kbit/s, en flux ADTS, entièrement en mémoire : rien n'est écrit sur le
 * disque (un conteneur MP4 exigerait un fichier). Encodeur et décodeur intégrés d'Android.
 */
object AacCodec {
    private const val MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    private const val RATE = VoiceMorph.FS
    private const val BIT_RATE = 24_000
    private const val FREQ_INDEX = 8 // 16 kHz dans la table ADTS
    private const val HEADER = 7
    private const val TIMEOUT_US = 10_000L
    private const val CHUNK = 2048
    /** Retard en tête de l'encodeur logiciel d'Android (FDK, AAC-LC) : retiré au décodage. */
    const val ENCODER_DELAY = 2048
    private const val MAX_SAMPLES = (VoiceRecorder.MAX_MS * RATE / 1000).toInt()

    /** Encode [pcm] (mono 16 kHz) en trames AAC précédées chacune d'un en-tête ADTS. */
    fun encode(pcm: ShortArray): ByteArray {
        val format = MediaFormat.createAudioFormat(MIME, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 2)
        }
        val codec = softwareEncoder()?.let { MediaCodec.createByCodecName(it) } ?: MediaCodec.createEncoderByType(MIME)
        val out = ByteArrayOutputStream(pcm.size / 4)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var fed = 0
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.clear()
                        val count = minOf(CHUNK, pcm.size - fed, buf.capacity() / 2)
                        for (k in 0 until count) buf.putShort(pcm[fed + k])
                        val time = fed * 1_000_000L / RATE
                        fed += count
                        inputDone = fed >= pcm.size
                        codec.queueInputBuffer(i, 0, count * 2, time, if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    }
                }
                val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o >= 0) {
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0) {
                        val buf = codec.getOutputBuffer(o)!!
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        out.write(header(info.size + HEADER))
                        val frame = ByteArray(info.size).also { buf.get(it) }
                        out.write(frame)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
        return out.toByteArray()
    }

    /**
     * Décode un flux ADTS produit par [encode], sans le retard de l'encodeur, coupé à [samples]
     * s'il est connu (durée annoncée) ; null s'il ne contient aucune trame valide.
     */
    fun decode(adts: ByteArray, samples: Int? = null): ShortArray? {
        val frames = frames(adts)
        if (frames.isEmpty()) return null
        val format = MediaFormat.createAudioFormat(MIME, RATE, 1).apply {
            // AudioSpecificConfig : AAC-LC, 16 kHz, mono.
            setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0x14, 0x08)))
        }
        val codec = runCatching { MediaCodec.createDecoderByType(MIME) }.getOrNull() ?: return null
        // Jamais plus que la durée annoncée, ni que la durée maximale d'un vocal : un flux forgé
        // fait de trames minuscules ne peut pas se déployer en mémoire.
        val cap = ENCODER_DELAY + minOf(samples ?: MAX_SAMPLES, MAX_SAMPLES)
        val pcm = ShortArrayBuilder(minOf(frames.size * 1024, cap))
        var channels = 1
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var next = 0
            var inputDone = false
            var idle = 0
            while (idle < 200 && pcm.size < cap) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        buf.clear()
                        if (next < frames.size) {
                            val (from, len) = frames[next++]
                            buf.put(adts, from, len)
                            codec.queueInputBuffer(i, 0, len, next * 1024L * 1_000_000L / RATE, 0)
                        } else {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    o >= 0 -> {
                        idle = 0
                        val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val shorts = buf.asShortBuffer()
                        // Sortie stéréo éventuelle : on garde la moyenne des deux voies.
                        if (channels == 2) {
                            while (shorts.remaining() >= 2 && pcm.size < cap) pcm.add(((shorts.get() + shorts.get()) / 2).toShort())
                        } else {
                            while (shorts.hasRemaining() && pcm.size < cap) pcm.add(shorts.get())
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    else -> idle++
                }
            }
        } catch (e: Exception) {
            if (pcm.size == 0) return null
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
        val all = pcm.toArray()
        if (all.size <= ENCODER_DELAY) return null
        val end = minOf(all.size, ENCODER_DELAY + (samples ?: all.size))
        return all.copyOfRange(ENCODER_DELAY, end).also { all.fill(0) }
    }

    /** Encodeur logiciel d'Android : son retard est connu ([ENCODER_DELAY]), sur tous les appareils. */
    private fun softwareEncoder(): String? = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
        info.isEncoder && info.supportedTypes.any { it.equals(MIME, ignoreCase = true) } &&
            (info.name.startsWith("c2.android.") || info.name.startsWith("OMX.google."))
    }?.name

    /** Position et longueur des trames AAC (sans en-tête) ; s'arrête au premier en-tête invalide. */
    internal fun frames(adts: ByteArray): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var p = 0
        while (p + HEADER <= adts.size) {
            val b0 = adts[p].toInt() and 0xff
            val b1 = adts[p + 1].toInt() and 0xff
            val b2 = adts[p + 2].toInt() and 0xff
            val b3 = adts[p + 3].toInt() and 0xff
            val b4 = adts[p + 4].toInt() and 0xff
            val b5 = adts[p + 5].toInt() and 0xff
            // Synchro, MPEG-4 sans CRC, AAC-LC, 16 kHz, mono : sinon ce n'est pas notre flux.
            if (b0 != 0xFF || b1 != 0xF1 || b2 != 0x60 || (b3 shr 6) != 1) break
            val len = ((b3 and 0x03) shl 11) or (b4 shl 3) or (b5 shr 5)
            if (len <= HEADER || p + len > adts.size) break
            out += (p + HEADER) to (len - HEADER)
            p += len
        }
        return out
    }

    private fun header(frameLength: Int): ByteArray = byteArrayOf(
        0xFF.toByte(),
        0xF1.toByte(),
        ((1 shl 6) or (FREQ_INDEX shl 2)).toByte(),
        ((1 shl 6) or (frameLength shr 11)).toByte(),
        ((frameLength shr 3) and 0xFF).toByte(),
        (((frameLength and 7) shl 5) or 0x1F).toByte(),
        0xFC.toByte()
    )

    private class ShortArrayBuilder(capacity: Int) {
        private var data = ShortArray(maxOf(capacity, 1024))
        var size = 0; private set
        fun add(v: Short) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }
        fun toArray(): ShortArray = data.copyOf(size).also { data.fill(0) }
    }
}
