// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioPrepTest {
    @Test fun stereo_48k_vers_mono_16k() {
        // 1 s stéréo : gauche à 1000, droite à 3000 → mono à 2000, trois fois moins d'échantillons.
        val pcm = ShortArray(48_000 * 2) { if (it % 2 == 0) 1000 else 3000 }
        val out = AudioPrep.toMono16k(pcm, 48_000, 2)
        assertEquals(16_000, out.size)
        assertTrue(out.drop(10).dropLast(10).all { abs(it - 2000) <= 2 })
    }

    @Test fun mono_16k_inchange() {
        val pcm = ShortArray(1600) { (it * 7).toShort() }
        assertArrayEquals(pcm, AudioPrep.toMono16k(pcm, 16_000, 1))
    }

    @Test fun une_sinusoide_de_440_hz_garde_sa_frequence() {
        val rate = 44_100
        val pcm = ShortArray(rate) { (8000 * sin(2 * PI * 440 * it / rate)).toInt().toShort() }
        val out = AudioPrep.toMono16k(pcm, rate, 1)
        assertEquals(16_000.0, out.size.toDouble(), 1.0)
        // Passages par zéro montants : 440 par seconde.
        val crossings = (1 until out.size).count { out[it - 1] < 0 && out[it] >= 0 }
        assertEquals(440.0, crossings.toDouble(), 3.0)
    }

    @Test fun vide() {
        assertEquals(0, AudioPrep.toMono16k(ShortArray(0), 48_000, 2).size)
    }
}
