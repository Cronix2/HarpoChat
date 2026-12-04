// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoEditStateTest {

    private val a = Ellipse(100f, 100f, 30f, 40f)
    private val b = Ellipse(300f, 120f, 20f, 25f)

    @Test fun `tous les visages sont masqués au départ`() {
        val s = PhotoEditState(listOf(a, b))
        assertEquals(2, s.hiddenCount)
        assertEquals(0, s.visibleCount)
        assertEquals(listOf<Mask>(Mask.Oval(a), Mask.Oval(b)), s.masks())
    }

    @Test fun `un appui démasque un visage, un second le remasque`() {
        val s = PhotoEditState(listOf(a, b))
        assertTrue(s.tap(300f, 120f))
        assertEquals(1, s.visibleCount)
        assertEquals(listOf<Mask>(Mask.Oval(a)), s.masks())
        assertTrue(s.tap(305f, 125f))
        assertEquals(0, s.visibleCount)
    }

    @Test fun `un appui hors des visages ne change rien`() {
        val s = PhotoEditState(listOf(a))
        assertFalse(s.tap(500f, 500f))
        assertEquals(1, s.hiddenCount)
    }

    @Test fun `annuler défait un trait, puis une bascule`() {
        val s = PhotoEditState(listOf(a))
        s.tap(100f, 100f)
        val stroke = Mask.Stroke(listOf(10f to 10f, 40f to 10f), 12f)
        s.addStroke(stroke)
        assertEquals(listOf<Mask>(stroke), s.masks())
        s.undo()
        assertTrue(s.masks().isEmpty())
        s.undo()
        assertEquals(listOf<Mask>(Mask.Oval(a)), s.masks())
        s.undo() // pile vide : rien
        assertEquals(1, s.hiddenCount)
        assertFalse(s.canUndo)
    }

    @Test fun `un point de l'écran zoomé tombe au bon endroit de l'image`() {
        // Échelle d'ajustement 0,5, zoom ×3 : 1,5 px d'écran par px d'image ; image décalée de (-100, 20).
        val (x, y) = viewToImage(200f, 170f, scale = 1.5f, offsetX = -100f, offsetY = 20f)
        assertEquals(200f, x, 1e-4f)
        assertEquals(100f, y, 1e-4f)
    }
}
