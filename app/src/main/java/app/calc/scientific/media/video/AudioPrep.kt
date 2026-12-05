// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import app.calc.scientific.media.voice.AacCodec
import kotlin.math.roundToInt

/** Son d'une vidéo ramené au format de [app.calc.scientific.media.voice.VoiceMorph] : mono, 16 kHz. */
object AudioPrep {
    const val RATE = 16_000

    /**
     * [pcm] entrelacé sur [channels] voies à [rate] Hz → mono 16 kHz : moyenne des voies, moyenne
     * glissante (passe-bas grossier contre le repliement), puis interpolation linéaire.
     */
    fun toMono16k(pcm: ShortArray, rate: Int, channels: Int): ShortArray {
        require(rate > 0 && channels > 0)
        val n = pcm.size / channels
        val mono = IntArray(n) { i -> var s = 0; for (c in 0 until channels) s += pcm[i * channels + c]; s / channels }
        if (rate == RATE) return ShortArray(n) { mono[it].toShort() }
        val width = maxOf(1, (rate.toFloat() / RATE).roundToInt())
        val smooth = if (width == 1) mono else {
            val prefix = LongArray(n + 1).also { for (i in 0 until n) it[i + 1] = it[i] + mono[i] }
            IntArray(n) { i ->
                val a = (i - width / 2).coerceAtLeast(0); val b = (a + width).coerceAtMost(n)
                ((prefix[b] - prefix[a]) / (b - a)).toInt()
            }
        }
        val outN = (n.toLong() * RATE / rate).toInt()
        val step = rate.toDouble() / RATE
        return ShortArray(outN) { k ->
            val pos = k * step
            val i = pos.toInt().coerceAtMost(n - 1)
            val f = pos - i
            val next = smooth[(i + 1).coerceAtMost(n - 1)]
            (smooth[i] + (next - smooth[i]) * f).roundToInt().coerceIn(-32768, 32767).toShort()
        }.also { mono.fill(0); if (smooth !== mono) smooth.fill(0) }
    }

    /**
     * Range dans [out] le son [adts] produit par [AacCodec.encode] (AAC-LC mono 16 kHz). Les deux
     * premières trames, soit les 2 048 échantillons de retard de l'encodeur, sont sautées : le son
     * reste calé sur l'image.
     */
    fun writeAac(out: Mp4Writer, adts: ByteArray) {
        val frames = AacCodec.frames(adts).drop(AacCodec.ENCODER_DELAY / 1024)
        if (frames.isEmpty()) return
        out.audioConfig(byteArrayOf(0x14, 0x08), RATE)
        frames.forEachIndexed { i, (off, len) -> out.addAudio(adts.copyOfRange(off, off + len), i * 64_000L) }
    }
}
