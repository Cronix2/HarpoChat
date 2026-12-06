// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuMathTest {
    /** Point source (x vers la droite, y vers le bas, normalisés) de l'image affichée (u, v), comme le code processeur. */
    private fun cpu(rotation: Int, u: Float, v: Float): Pair<Float, Float> = when (rotation) {
        90 -> v to 1 - u
        180 -> 1 - u to 1 - v
        270 -> 1 - v to u
        else -> u to v
    }

    @Test fun la_rotation_suit_le_code_processeur() {
        for (r in listOf(0, 90, 180, 270)) {
            val m = GpuMath.displayToTexture(r)
            for ((u, v) in listOf(0f to 0f, 1f to 0f, 0.25f to 0.75f, 0.6f to 0.1f)) {
                val s = m[0] * u + m[1] * v + m[2]
                val t = m[3] * u + m[4] * v + m[5]
                val (x, y) = cpu(r, u, v)
                // Texture : t = 0 en bas de l'image source, donc t = 1 - y.
                assertEquals("rotation $r, s", x, s, 1e-6f)
                assertEquals("rotation $r, t", 1 - y, t, 1e-6f)
            }
        }
    }

    @Test fun un_ovale_devient_un_rectangle_en_coordonnees_normalisees() {
        val q = GpuMath.ellipseQuad(app.calc.scientific.media.Ellipse(100f, 50f, 20f, 10f), 200, 100)
        // x de 80 à 120 sur 200 px → -0,2 à 0,2 ; y de 40 à 60 sur 100 px, vers le bas → 0,2 à -0,2.
        assertEquals(-0.2f, q[0], 1e-6f); assertEquals(0.2f, q[1], 1e-6f)
        assertEquals(0.2f, q[2], 1e-6f); assertEquals(-0.2f, q[3], 1e-6f)
    }

    @Test fun debit_selon_la_duree() {
        // 30 s : le débit habituel tient avec de la marge, il n'est pas dépassé.
        assertEquals(VideoFormat.VIDEO_BPS, VideoFormat.bitrateFor(30_000_000, 90_000))
        // Le budget visé laisse 15 % de marge sous les 4 Mio, son compris.
        val bps = VideoFormat.bitrateFor(30_000_000, 90_000)
        assertTrue(bps.toLong() * 30 / 8 + 90_000 <= VideoFormat.MAX_BYTES * 0.85)
    }
}
