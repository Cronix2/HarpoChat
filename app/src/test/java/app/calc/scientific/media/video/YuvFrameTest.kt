// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import app.calc.scientific.media.Ellipse
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.random.Random

class YuvFrameTest {
    /** Image source YUV 4:2:0, chroma entrelacé (pixelStride 2), comme beaucoup de décodeurs. */
    private class Src(val w: Int, val h: Int, luma: (Int, Int) -> Int, chroma: Int = 128) {
        val yRow = w + 8 // marge de ligne, pour vérifier que rowStride est respecté
        val y = ByteBuffer.allocate(yRow * h).also { b -> for (j in 0 until h) for (i in 0 until w) b.put(j * yRow + i, luma(i, j).toByte()) }
        val cRow = w + 8
        val uv = ByteBuffer.allocate(cRow * h / 2).also { b -> for (k in 0 until b.capacity()) b.put(k, chroma.toByte()) }
        fun planes() = Triple(Plane(y, yRow, 1), Plane(uv, cRow, 2), Plane(uv.duplicate().also { it.position(1) }.slice(), cRow, 2))
    }

    private fun I420.luma(x: Int, y: Int) = this.y[y * w + x].toInt() and 0xff

    @Test fun reduction_moyenne_une_zone_unie() {
        val s = Src(64, 32, { _, _ -> 200 })
        val (yp, up, vp) = s.planes()
        val out = I420(32, 16).apply { sample(64, 32, yp, up, vp, 0) }
        assertTrue(out.y.all { (it.toInt() and 0xff) == 200 })
        assertTrue(out.u.all { (it.toInt() and 0xff) == 128 })
    }

    @Test fun reduction_moyenne_un_damier() {
        val s = Src(64, 64, { i, j -> if ((i + j) % 2 == 0) 0 else 254 })
        val (yp, up, vp) = s.planes()
        val out = I420(32, 32).apply { sample(64, 64, yp, up, vp, 0) }
        // Un damier d'un pixel devient un gris moyen, et non des bandes.
        for (k in out.y.indices) assertEquals(127.0, (out.y[k].toInt() and 0xff).toDouble(), 2.0)
    }

    @Test fun rotation_90_echange_les_axes() {
        // Pixel blanc en haut à gauche de la source : en haut à droite une fois tourné de 90° (sens horaire).
        val s = Src(32, 16, { i, j -> if (i < 2 && j < 2) 255 else 0 })
        val (yp, up, vp) = s.planes()
        val out = I420(16, 32).apply { sample(32, 16, yp, up, vp, 90) }
        assertTrue(out.luma(15, 0) > 200)
        assertTrue(out.luma(0, 0) < 50)
    }

    @Test fun rotation_270_et_180() {
        val s = Src(32, 16, { i, j -> if (i < 2 && j < 2) 255 else 0 })
        val (yp, up, vp) = s.planes()
        val r270 = I420(16, 32).apply { sample(32, 16, yp, up, vp, 270) }
        assertTrue(r270.luma(0, 31) > 200)
        val r180 = I420(32, 16).apply { sample(32, 16, yp, up, vp, 180) }
        assertTrue(r180.luma(31, 15) > 200)
    }

    @Test fun gravure_ne_depend_pas_des_pixels() {
        val grid = NoiseGrid(64, 64, Random(7))
        val mask = listOf(Ellipse(32f, 32f, 12f, 16f))
        val a = I420(64, 64).apply { y.fill(10); u.fill(20); v.fill(30); bake(mask, grid) }
        val b = I420(64, 64).apply { Random(1).nextBytes(y); Random(2).nextBytes(u); Random(3).nextBytes(v); bake(mask, grid) }
        for (yy in 0 until 64) for (xx in 0 until 64) {
            if (mask[0].contains(xx + 0.5f, yy + 0.5f)) assertEquals(a.luma(xx, yy), b.luma(xx, yy))
        }
        val center = (32 / 2) * 32 + 32 / 2
        assertEquals(a.u[center], b.u[center])
        assertEquals(a.v[center], b.v[center])
    }

    @Test fun gravure_hors_masque_intacte() {
        val f = I420(64, 64).apply { y.fill(77); u.fill(88); v.fill(99) }
        f.bake(listOf(Ellipse(32f, 32f, 8f, 8f)), NoiseGrid(64, 64, Random(3)))
        assertEquals(77, f.luma(0, 0))
        assertEquals(77, f.luma(63, 63))
        assertEquals(88.toByte(), f.u[0])
    }

    @Test fun meme_grille_meme_masque_d_une_image_a_l_autre() {
        // La grille est tirée une fois par vidéo : le masque ne scintille pas.
        val grid = NoiseGrid(64, 64, Random(5))
        val m = listOf(Ellipse(20f, 20f, 10f, 10f))
        val one = I420(64, 64).apply { bake(m, grid) }
        val two = I420(64, 64).apply { bake(m, grid) }
        assertArrayEquals(one.y, two.y)
    }

    @Test fun ecriture_vers_un_encodeur_avec_marges() {
        val f = I420(32, 16).apply { for (k in y.indices) y[k] = (k % 251).toByte(); u.fill(50); v.fill(60) }
        val yRow = 40; val cRow = 24
        val yb = ByteBuffer.allocate(yRow * 16); val ub = ByteBuffer.allocate(cRow * 8); val vb = ByteBuffer.allocate(cRow * 8)
        f.writeTo(Plane(yb, yRow, 1), Plane(ub, cRow, 1), Plane(vb, cRow, 1))
        assertEquals(f.y[5 * 32 + 7], yb.get(5 * yRow + 7))
        assertEquals(50.toByte(), ub.get(3 * cRow + 4))
        assertEquals(60.toByte(), vb.get(3 * cRow + 4))
    }

    @Test fun argb_d_un_gris() {
        val f = I420(4, 4).apply { y.fill(128.toByte()); u.fill(128.toByte()); v.fill(128.toByte()) }
        val px = f.toArgb()
        val r = (px[0] shr 16) and 0xff; val g = (px[0] shr 8) and 0xff; val b = px[0] and 0xff
        assertTrue(r == g && g == b && r in 120..140)
    }

    @Test fun effacement() {
        val f = I420(4, 4).apply { y.fill(9); u.fill(9); v.fill(9) }
        f.wipe()
        assertTrue(f.y.all { it == 0.toByte() } && f.u.all { it == 0.toByte() } && f.v.all { it == 0.toByte() })
    }
}
