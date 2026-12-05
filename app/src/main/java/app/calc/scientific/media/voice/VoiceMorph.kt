// SPDX-License-Identifier: MIT
package app.calc.scientific.media.voice

import java.security.SecureRandom
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Voix transformée par resynthèse (note 2026-12-05-voix-transformee-design.md).
 *
 * - **Analyse** : hauteur par YIN, timbre par cepstre tronqué (le détail fin disparaît).
 * - **Hauteur artificielle** : centrée sur [BASE_F0] pour tout le monde ; seule la forme de
 *   l'intonation reste, atténuée et lissée. La vraie hauteur n'est pas transmise.
 * - **Conduit vocal normalisé** : l'enveloppe est étirée pour ramener son centre de gravité à
 *   [REF_CENTROID], plus une petite variation aléatoire par message.
 * - **Synthèse** : impulsions dans les graves, bruit dans les aigus, filtrés par l'enveloppe.
 *
 * L'information jetée (hauteur réelle, détail spectral) ne peut pas être recalculée.
 */
object VoiceMorph {
    const val FS = 16_000
    private const val HOP = 80
    private const val WIN = 512
    private const val NFFT = 1024
    private const val HALF = NFFT / 2 + 1
    private const val LIFTER = 24
    private const val BASE_F0 = 140.0
    private const val SPREAD = 0.06
    private const val Z_MAX = 2.0
    private const val F0_SMOOTH = 12
    private const val REF_CENTROID = 1450.0
    private const val ALPHA_MIN = 0.8
    private const val ALPHA_MAX = 1.25
    private const val ALPHA_JITTER = 0.03
    private const val YIN_N = 320
    private const val YIN_SPAN = 600
    private const val FMIN = 60
    private const val FMAX = 400
    private const val YIN_THRESHOLD = 0.15
    private const val VOICE_RMS = 0.01
    private const val NOISE_GAIN = 0.8

    private val window = DoubleArray(WIN) { 0.5 - 0.5 * cos(2 * PI * it / (WIN - 1)) }
    /** Part du bruit par case de fréquence : 0 sous 3 kHz, 1 au-dessus de 4,5 kHz. */
    private val high = DoubleArray(NFFT) {
        val hz = abs(if (it < NFFT / 2) it else it - NFFT) * FS.toDouble() / NFFT
        ((hz - 3000) / 1500).coerceIn(0.0, 1.0)
    }

    /** Transforme [pcm] (mono 16 kHz) ; rend autant d'échantillons que l'entrée. */
    fun transform(pcm: ShortArray, rng: Random = SecureRandom(), onProgress: (Float) -> Unit = {}): ShortArray {
        val n = pcm.size
        val frames = if (n >= YIN_SPAN) (n - WIN) / HOP else 0
        if (frames < 1) { onProgress(1f); return ShortArray(n) }
        val x = DoubleArray(n) { pcm[it] / 32768.0 }

        // Analyse : hauteur toutes les deux trames, coefficients cepstraux de chaque trame.
        val f0 = DoubleArray(frames)
        val ceps = Array(frames) { DoubleArray(LIFTER) }
        val re = DoubleArray(NFFT); val im = DoubleArray(NFFT)
        for (i in 0 until frames) {
            f0[i] = if (i % 2 == 0) yin(x, i * HOP) else f0[i - 1]
            re.fill(0.0); im.fill(0.0)
            for (k in 0 until WIN) re[k] = x[i * HOP + k] * window[k]
            Fft.fft(re, im, inverse = false)
            for (k in 0 until NFFT) { re[k] = ln(max(hypot(re[k], im[k]), 1e-6)); im[k] = 0.0 }
            Fft.fft(re, im, inverse = true)
            for (q in 0 until LIFTER) ceps[i][q] = re[q]
            if (i % 64 == 0) onProgress(0.4f * i / frames)
        }

        val alpha = speakerAlpha(centroid(f0, ceps)) * (1 + (rng.nextDouble() * 2 - 1) * ALPHA_JITTER)
        val target = targetF0(f0)

        // Excitation : impulsions à la hauteur artificielle, bruit partout.
        val len = frames * HOP + WIN
        val pulses = DoubleArray(len)
        val noise = DoubleArray(len) { rng.nextGaussian() }
        var phase = 0.0
        for (t in 0 until frames * HOP) {
            val f = target[t / HOP]
            if (f > 0) {
                phase += f / FS
                if (phase >= 1) { phase -= 1; pulses[t] = sqrt(FS / f) }
            }
        }

        val y = DoubleArray(len); val norm = DoubleArray(len)
        val env = DoubleArray(NFFT); val prev = DoubleArray(NFFT); val cur = DoubleArray(NFFT)
        val hr = DoubleArray(NFFT); val hi = DoubleArray(NFFT)
        val pr = DoubleArray(NFFT); val pi = DoubleArray(NFFT)
        val nr = DoubleArray(NFFT); val ni = DoubleArray(NFFT)
        for (i in 0 until frames) {
            envelope(ceps[i], cur)
            for (k in 0 until NFFT) env[k] = if (i > 0) 0.5 * (cur[k] + prev[k]) else cur[k]
            cur.copyInto(prev)
            minPhase(warp(env, alpha), hr, hi)
            val s = i * HOP
            nr.fill(0.0); ni.fill(0.0)
            for (k in 0 until WIN) nr[k] = noise[s + k] * window[k]
            Fft.fft(nr, ni, inverse = false)
            if (target[i] > 0) {
                pr.fill(0.0); pi.fill(0.0)
                for (k in 0 until WIN) pr[k] = pulses[s + k] * window[k]
                Fft.fft(pr, pi, inverse = false)
                for (k in 0 until NFFT) {
                    val lo = 1 - high[k]; val hn = high[k] * NOISE_GAIN
                    nr[k] = pr[k] * lo + nr[k] * hn
                    ni[k] = pi[k] * lo + ni[k] * hn
                }
            }
            // Filtrage par l'enveloppe (produit complexe), puis addition des trames.
            for (k in 0 until NFFT) {
                val a = nr[k] * hr[k] - ni[k] * hi[k]
                ni[k] = nr[k] * hi[k] + ni[k] * hr[k]
                nr[k] = a
            }
            Fft.fft(nr, ni, inverse = true)
            for (k in 0 until WIN) {
                y[s + k] += nr[k] * window[k]
                norm[s + k] += window[k] * window[k]
            }
            if (i % 64 == 0) onProgress(0.4f + 0.6f * i / frames)
        }
        for (t in 0 until len) y[t] /= max(norm[t], 1e-3)

        // Même volume que l'entrée : un silence reste un silence.
        val inRms = rms(x, n)
        val outRms = rms(y, min(n, len))
        val gain = if (outRms > 1e-12) inRms / outRms else 0.0
        val out = ShortArray(n) { t -> if (t < len) (y[t] * gain).coerceIn(-1.0, 1.0).times(32767).toInt().toShort() else 0 }
        onProgress(1f)
        return out
    }

    /** Hauteur (Hz) de la trame qui commence à [start], ou 0 si elle est faible ou non voisée. */
    fun yin(x: DoubleArray, start: Int): Double {
        if (start < 0 || start + YIN_SPAN > x.size) return 0.0
        if (rms(x, start, YIN_SPAN) <= VOICE_RMS) return 0.0
        val tauMax = FS / FMIN
        val tauMin = FS / FMAX
        val d = DoubleArray(tauMax + 1)
        for (tau in 1..tauMax) {
            var sum = 0.0
            for (j in 0 until YIN_N) { val v = x[start + j] - x[start + j + tau]; sum += v * v }
            d[tau] = sum
        }
        var running = 0.0
        val cm = DoubleArray(tauMax + 1) { 1.0 }
        for (tau in 1..tauMax) {
            running += d[tau]
            cm[tau] = d[tau] * tau / max(running, 1e-12)
        }
        var tau = tauMin
        while (tau < tauMax) {
            if (cm[tau] < YIN_THRESHOLD) {
                while (tau + 1 < tauMax && cm[tau + 1] < cm[tau]) tau++
                return FS.toDouble() / tau
            }
            tau++
        }
        return 0.0
    }

    /**
     * Hauteur artificielle : base commune, écarts à la moyenne mis à l'échelle de [SPREAD] et
     * bornés à ±[Z_MAX], puis lissés sur [F0_SMOOTH] trames. Les trames non voisées restent à 0.
     */
    fun targetF0(f0: DoubleArray): DoubleArray {
        val out = DoubleArray(f0.size)
        val voiced = f0.indices.filter { f0[it] > 0 }
        if (voiced.size < 5) return out
        val logs = voiced.map { ln(f0[it]) }
        val mean = logs.average()
        val std = max(sqrt(logs.sumOf { (it - mean) * (it - mean) } / logs.size), 1e-3)
        val raw = DoubleArray(f0.size)
        for ((j, i) in voiced.withIndex()) {
            val z = ((logs[j] - mean) / std).coerceIn(-Z_MAX, Z_MAX)
            raw[i] = ln(BASE_F0) + SPREAD * z
        }
        for (i in voiced) {
            var sum = 0.0; var count = 0
            for (k in i - F0_SMOOTH / 2 until i + F0_SMOOTH / 2) {
                if (k in f0.indices && f0[k] > 0) { sum += raw[k]; count++ }
            }
            out[i] = exp(sum / count)
        }
        return out
    }

    /** Facteur qui ramène le centre de gravité spectral [centroid] à la référence commune. */
    fun speakerAlpha(centroid: Double): Double = (REF_CENTROID / centroid).coerceIn(ALPHA_MIN, ALPHA_MAX)

    /** Niveaux (0 à 255) de [bars] tranches, pour dessiner la forme d'onde d'une bulle. */
    fun waveform(pcm: ShortArray, bars: Int = 32): ByteArray {
        val levels = DoubleArray(bars)
        if (pcm.isNotEmpty()) {
            for (b in 0 until bars) {
                val from = (pcm.size.toLong() * b / bars).toInt()
                val to = max(from + 1, (pcm.size.toLong() * (b + 1) / bars).toInt()).coerceAtMost(pcm.size)
                var sum = 0.0
                for (t in from until to) sum += pcm[t].toDouble() * pcm[t]
                levels[b] = sqrt(sum / max(1, to - from))
            }
        }
        val peak = levels.max()
        return ByteArray(bars) { if (peak > 0) (levels[it] / peak * 255).toInt().toByte() else 0 }
    }

    /** Enveloppe log-magnitude (NFFT cases) à partir des coefficients cepstraux gardés. */
    private fun envelope(c: DoubleArray, out: DoubleArray) {
        val re = DoubleArray(NFFT); val im = DoubleArray(NFFT)
        re[0] = c[0]
        for (q in 1 until LIFTER) { re[q] = c[q]; re[NFFT - q] = c[q] }
        Fft.fft(re, im, inverse = false)
        re.copyInto(out)
    }

    /** Centre de gravité spectral moyen (300 à 4 000 Hz) des trames voisées. */
    private fun centroid(f0: DoubleArray, ceps: Array<DoubleArray>): Double {
        val mean = DoubleArray(HALF)
        val env = DoubleArray(NFFT)
        var count = 0
        for (i in f0.indices) {
            if (f0[i] <= 0) continue
            envelope(ceps[i], env)
            for (k in 0 until HALF) mean[k] += exp(env[k])
            count++
        }
        if (count == 0) return REF_CENTROID
        var num = 0.0; var den = 0.0
        for (k in 0 until HALF) {
            val hz = k * FS.toDouble() / NFFT
            if (hz > 300 && hz < 4000) { num += hz * mean[k]; den += mean[k] }
        }
        return if (den > 0) num / den else REF_CENTROID
    }

    /** Étire l'enveloppe le long des fréquences : la case f prend la valeur de f / [alpha]. */
    private fun warp(logmag: DoubleArray, alpha: Double): DoubleArray {
        val out = DoubleArray(NFFT)
        for (f in 0 until HALF) {
            val src = (f / alpha).coerceIn(0.0, (HALF - 1).toDouble())
            val lo = src.toInt(); val hiIdx = min(lo + 1, HALF - 1); val w = src - lo
            out[f] = logmag[lo] * (1 - w) + logmag[hiIdx] * w
        }
        for (f in HALF until NFFT) out[f] = out[NFFT - f]
        return out
    }

    /** Filtre à phase minimale dont la log-magnitude est [logmag] (méthode du cepstre replié). */
    private fun minPhase(logmag: DoubleArray, hr: DoubleArray, hi: DoubleArray) {
        val re = logmag.copyOf(); val im = DoubleArray(NFFT)
        Fft.fft(re, im, inverse = true)
        for (k in 1 until NFFT / 2) re[k] *= 2.0
        for (k in NFFT / 2 + 1 until NFFT) re[k] = 0.0
        im.fill(0.0)
        Fft.fft(re, im, inverse = false)
        for (k in 0 until NFFT) {
            val m = exp(re[k])
            hr[k] = m * cos(im[k]); hi[k] = m * sin(im[k])
        }
    }

    private fun rms(x: DoubleArray, count: Int): Double = rms(x, 0, count)

    private fun rms(x: DoubleArray, from: Int, count: Int): Double {
        if (count <= 0) return 0.0
        var s = 0.0
        for (t in from until from + count) s += x[t] * x[t]
        return sqrt(s / count)
    }
}
