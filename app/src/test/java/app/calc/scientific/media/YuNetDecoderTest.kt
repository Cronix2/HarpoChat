// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class YuNetDecoderTest {

    private val size = 640

    /** Sorties nulles aux trois pas, comme un modèle qui ne voit rien. */
    private fun empty(): Triple<MutableMap<Int, FloatArray>, MutableMap<Int, FloatArray>, MutableMap<Int, FloatArray>> {
        val cls = mutableMapOf<Int, FloatArray>()
        val obj = mutableMapOf<Int, FloatArray>()
        val bbox = mutableMapOf<Int, FloatArray>()
        for (s in YuNetDecoder.STRIDES) {
            val n = (size / s) * (size / s)
            cls[s] = FloatArray(n); obj[s] = FloatArray(n); bbox[s] = FloatArray(4 * n)
        }
        return Triple(cls, obj, bbox)
    }

    @Test fun `une seule cellule active donne un visage aux bonnes coordonnées`() {
        val (cls, obj, bbox) = empty()
        val idx = 3 * (size / 16) + 5
        cls.getValue(16)[idx] = 0.81f
        obj.getValue(16)[idx] = 0.81f
        bbox.getValue(16).apply {
            this[4 * idx] = 0.5f; this[4 * idx + 1] = 0.5f
            this[4 * idx + 2] = ln(2f); this[4 * idx + 3] = ln(3f)
        }
        val faces = YuNetDecoder.decode(cls, obj, bbox, size)
        assertEquals(1, faces.size)
        val f = faces[0]
        assertEquals(0.81f, f.score, 1e-4f)
        assertEquals(88f - 16f, f.x, 1e-3f) // cx 88, w 32
        assertEquals(56f - 24f, f.y, 1e-3f) // cy 56, h 48
        assertEquals(32f, f.w, 1e-3f)
        assertEquals(48f, f.h, 1e-3f)
    }

    @Test fun `sous le seuil, rien`() {
        val (cls, obj, bbox) = empty()
        cls.getValue(8)[10] = 0.4f
        obj.getValue(8)[10] = 0.4f
        assertTrue(YuNetDecoder.decode(cls, obj, bbox, size, threshold = 0.5f).isEmpty())
    }

    @Test fun `les scores hors de 0 à 1 sont bornés`() {
        val (cls, obj, bbox) = empty()
        cls.getValue(32)[0] = 1.7f
        obj.getValue(32)[0] = 1.2f
        val f = YuNetDecoder.decode(cls, obj, bbox, size).single()
        assertEquals(1f, f.score, 1e-6f)
    }

    @Test fun `nms garde le meilleur de deux cadres qui se chevauchent et garde deux cadres disjoints`() {
        val a = Face(100f, 100f, 50f, 50f, 0.9f)
        val b = Face(105f, 102f, 50f, 50f, 0.7f)
        val c = Face(400f, 400f, 40f, 40f, 0.6f)
        val kept = YuNetDecoder.nms(listOf(b, c, a), iou = 0.3f)
        assertEquals(listOf(a, c), kept)
    }
}
