// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class MaskBakerTest {

    private val w = 60
    private val h = 40
    private val oval = Mask.Oval(Ellipse(30f, 20f, 10f, 8f))

    /** Pixels semi-transparents : un pixel gravé, toujours opaque, en diffère forcément. */
    private fun image(seed: Long) = Random(seed).let { r -> IntArray(w * h) { (0x80 shl 24) or (r.nextInt() and 0xFFFFFF) } }

    @Test fun `les pixels couverts deviennent noirs et opaques, les autres ne bougent pas`() {
        val src = image(1)
        val out = src.copyOf()
        MaskBaker.bake(out, w, h, listOf(oval))
        var inside = 0
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (MaskBaker.covers(oval, x, y)) {
                inside++
                assertEquals("pixel ($x,$y) non noir", MaskBaker.BLACK, out[i])
            } else {
                assertEquals("pixel ($x,$y) modifié hors du masque", src[i], out[i])
            }
        }
        assertTrue(inside > 200)
    }

    @Test fun `un trait couvre ce qui est à moins de son rayon du segment`() {
        val s = Mask.Stroke(listOf(10f to 10f, 50f to 10f), radius = 4f)
        assertTrue(MaskBaker.covers(s, 30, 13))
        assertTrue(MaskBaker.covers(s, 8, 10))
        assertFalse(MaskBaker.covers(s, 30, 15))
        assertFalse(MaskBaker.covers(s, 56, 10))
        val dot = Mask.Stroke(listOf(20f to 20f), radius = 3f)
        assertTrue(MaskBaker.covers(dot, 21, 21))
        assertFalse(MaskBaker.covers(dot, 24, 20))
    }

    @Test fun `un masque qui déborde de l'image est découpé sans erreur`() {
        val a = image(1)
        MaskBaker.bake(a, w, h, listOf(Mask.Oval(Ellipse(0f, 0f, 30f, 30f)), Mask.Stroke(listOf(-20f to 50f, 70f to 50f), 15f)))
        assertEquals(MaskBaker.BLACK, a[0])
        assertEquals(MaskBaker.BLACK, a[(h - 1) * w + w / 2])
    }
}
