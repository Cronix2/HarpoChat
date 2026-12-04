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

    @Test fun `les pixels couverts sont remplacés par du bruit opaque, les autres ne bougent pas`() {
        val src = image(1)
        val out = src.copyOf()
        MaskBaker.bake(out, w, h, listOf(oval), Random(7))
        var inside = 0
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (MaskBaker.covers(oval, x, y)) {
                inside++
                assertEquals("pixel ($x,$y) non opaque", 0xFF, out[i] ushr 24)
            } else {
                assertEquals("pixel ($x,$y) modifié hors du masque", src[i], out[i])
            }
        }
        assertTrue(inside > 200)
    }

    @Test fun `le bruit ne dépend pas de l'image d'origine`() {
        val a = image(1); val b = image(2)
        MaskBaker.bake(a, w, h, listOf(oval), Random(7))
        MaskBaker.bake(b, w, h, listOf(oval), Random(7))
        for (y in 0 until h) for (x in 0 until w) {
            if (MaskBaker.covers(oval, x, y)) assertEquals(a[y * w + x], b[y * w + x])
        }
    }

    @Test fun `deux gravures donnent un bruit différent`() {
        val a = image(1); val b = image(1)
        MaskBaker.bake(a, w, h, listOf(oval), Random(7))
        MaskBaker.bake(b, w, h, listOf(oval), Random(8))
        assertFalse(a.contentEquals(b))
    }

    @Test fun `le bruit est à gros grains`() {
        val big = Mask.Oval(Ellipse(30f, 20f, 40f, 40f))
        val a = image(1)
        MaskBaker.bake(a, w, h, listOf(big), Random(3))
        // Deux pixels du même grain de 6 px ont la même couleur.
        assertEquals(a[6 * w + 6], a[11 * w + 11])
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
        MaskBaker.bake(a, w, h, listOf(Mask.Oval(Ellipse(0f, 0f, 30f, 30f)), Mask.Stroke(listOf(-20f to 50f, 70f to 50f), 15f)), Random(1))
        assertEquals(0xFF, a[0] ushr 24)
        assertEquals(0xFF, a[(h - 1) * w + w / 2] ushr 24)
    }
}
