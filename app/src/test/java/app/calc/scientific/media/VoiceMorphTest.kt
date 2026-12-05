// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import app.calc.scientific.media.voice.Fft
import app.calc.scientific.media.voice.VoiceMorph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

class VoiceMorphTest {
    private val fs = 16_000

    /** « Voix » de synthèse : impulsions à [f0] filtrées par deux résonances (formants). */
    private fun voice(f0: Double, r1: Double = 500.0, r2: Double = 1500.0, seconds: Double = 1.0): ShortArray {
        val n = (fs * seconds).toInt()
        var x = DoubleArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            phase += f0 / fs
            if (phase >= 1) { phase -= 1; x[i] = 1.0 }
        }
        for (f in listOf(r1, r2)) x = resonate(x, f, 100.0)
        val peak = x.maxOf { abs(it) }
        return ShortArray(n) { (x[it] / peak * 0.3 * 32767).toInt().toShort() }
    }

    private fun resonate(x: DoubleArray, f: Double, bw: Double): DoubleArray {
        val r = exp(-PI * bw / fs)
        val a1 = 2 * r * cos(2 * PI * f / fs)
        val a2 = -r * r
        val y = DoubleArray(x.size)
        for (i in x.indices) y[i] = x[i] + a1 * (if (i > 0) y[i - 1] else 0.0) + a2 * (if (i > 1) y[i - 2] else 0.0)
        return y
    }

    private fun toDouble(s: ShortArray) = DoubleArray(s.size) { s[it] / 32768.0 }

    private fun medianF0(s: ShortArray): Double {
        val x = toDouble(s)
        val f = (0 until x.size - 600 step 160).map { VoiceMorph.yin(x, it) }.filter { it > 0 }.sorted()
        assertTrue("aucune trame voisée", f.isNotEmpty())
        return f[f.size / 2]
    }

    private fun centroid(s: ShortArray): Double {
        val x = toDouble(s)
        val mag = DoubleArray(513)
        for (start in 0 until x.size - 1024 step 512) {
            val re = DoubleArray(1024) { x[start + it] * (0.5 - 0.5 * cos(2 * PI * it / 1023)) }
            val im = DoubleArray(1024)
            Fft.fft(re, im, inverse = false)
            for (k in 0..512) mag[k] += hypot(re[k], im[k])
        }
        var num = 0.0; var den = 0.0
        for (k in 0..512) {
            val hz = k * fs / 1024.0
            if (hz > 300 && hz < 4000) { num += hz * mag[k]; den += mag[k] }
        }
        return num / den
    }

    private fun rms(s: ShortArray) = sqrt(s.sumOf { it.toDouble() * it } / maxOf(1, s.size))

    @Test fun `yin trouve 200 Hz et rien dans un bruit faible`() {
        val x = toDouble(voice(200.0))
        assertEquals(200.0, VoiceMorph.yin(x, 4000), 2.0)
        val rng = Random(1)
        val noise = DoubleArray(2000) { rng.nextGaussian() * 0.005 }
        assertEquals(0.0, VoiceMorph.yin(noise, 0), 0.0)
    }

    @Test fun `deux hauteurs differentes ressortent a 140 Hz`() {
        for (f0 in listOf(110.0, 240.0)) {
            val out = VoiceMorph.transform(voice(f0), Random(7))
            assertEquals("entrée à $f0 Hz", 140.0, medianF0(out), 8.0)
        }
    }

    @Test fun `l intonation de sortie reste dans l ecart prevu`() {
        val f0 = DoubleArray(400) { if (it % 50 < 5) 0.0 else 100.0 + it * 0.5 }
        val out = VoiceMorph.targetF0(f0)
        for (i in f0.indices) {
            if (f0[i] == 0.0) assertEquals(0.0, out[i], 0.0)
            else assertTrue("trame $i : ${out[i]}", out[i] in 140 * exp(-0.13)..140 * exp(0.13))
        }
    }

    @Test fun `le facteur de conduit vocal est borne`() {
        assertEquals(1.25, VoiceMorph.speakerAlpha(500.0), 1e-9)
        assertEquals(0.8, VoiceMorph.speakerAlpha(5000.0), 1e-9)
        assertEquals(1.0, VoiceMorph.speakerAlpha(1450.0), 1e-9)
    }

    @Test fun `les timbres se rapprochent`() {
        // Deux timbres dans la plage du facteur borné (0,8 à 1,25).
        val low = voice(150.0, 650.0, 1800.0)
        val high = voice(150.0, 800.0, 2300.0)
        val before = abs(centroid(low) - centroid(high))
        val after = abs(centroid(VoiceMorph.transform(low, Random(3))) - centroid(VoiceMorph.transform(high, Random(3))))
        assertTrue("écart avant $before, après $after", after <= before * 0.5)
    }

    @Test fun `longueur conservee, silence et entree vide`() {
        val v = voice(180.0, seconds = 0.7)
        assertEquals(v.size, VoiceMorph.transform(v, Random(1)).size)
        val silence = VoiceMorph.transform(ShortArray(8000), Random(1))
        assertEquals(8000, silence.size)
        assertTrue(rms(silence) < 0.01 * 32768)
        assertEquals(0, VoiceMorph.transform(ShortArray(0), Random(1)).size)
        // Plus court qu'une trame d'analyse : pas de plantage.
        assertEquals(100, VoiceMorph.transform(ShortArray(100) { 1000 }, Random(1)).size)
    }

    @Test fun `la progression va de 0 a 1`() {
        val seen = ArrayList<Float>()
        VoiceMorph.transform(voice(150.0, seconds = 0.5), Random(1)) { seen += it }
        assertTrue(seen.isNotEmpty())
        assertEquals(1f, seen.last(), 0f)
        assertTrue(seen.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test fun `forme d onde en 32 barres`() {
        val w = VoiceMorph.waveform(voice(150.0))
        assertEquals(32, w.size)
        assertEquals(255, w.maxOf { it.toInt() and 0xff })
        assertEquals(32, VoiceMorph.waveform(ShortArray(0)).size)
    }
}
