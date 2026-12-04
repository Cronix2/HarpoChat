// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskGeometryTest {

    private fun covered(tiles: List<Tile>, x: Int, y: Int) =
        tiles.any { x >= it.x && x < it.x + it.size && y >= it.y && y < it.y + it.size }

    @Test fun `petite image, aucune tuile`() {
        assertTrue(MaskGeometry.tiles(800, 600).isEmpty())
    }

    @Test fun `grande image, les tuiles couvrent tout et se chevauchent`() {
        val w = 1600; val h = 1200
        val tiles = MaskGeometry.tiles(w, h)
        for ((x, y) in listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1, w / 2 to h / 2)) {
            assertTrue("($x,$y) non couvert", covered(tiles, x, y))
        }
        val xs = tiles.map { it.x }.distinct().sorted()
        for (i in 1 until xs.size) assertTrue("chevauchement trop faible", xs[i - 1] + 640 - xs[i] >= 128)
        assertTrue(tiles.all { it.x + it.size <= w && it.y + it.size <= h })
    }

    @Test fun `image très allongée, tuiles dans l'image`() {
        val tiles = MaskGeometry.tiles(100, 3000)
        assertTrue(tiles.isNotEmpty())
        assertTrue(tiles.all { it.x == 0 && it.y >= 0 && it.y < 3000 })
        assertTrue(covered(tiles, 50, 2999))
    }

    @Test fun `l'ellipse d'un visage est élargie et remontée`() {
        val e = MaskGeometry.faceEllipse(Face(100f, 200f, 40f, 60f, 0.9f))
        assertEquals(120f, e.cx, 1e-4f)
        assertEquals(230f - 6f, e.cy, 1e-4f)
        assertEquals(26f, e.rx, 1e-4f)
        assertEquals(42f, e.ry, 1e-4f)
        assertTrue(e.contains(120f, 190f)) // front, au-dessus du cadre d'origine
        assertFalse(e.contains(160f, 224f))
    }
}
