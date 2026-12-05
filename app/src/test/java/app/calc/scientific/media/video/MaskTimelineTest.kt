// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import app.calc.scientific.media.Face
import app.calc.scientific.media.MaskGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskTimelineTest {
    private val face = Face(100f, 100f, 50f, 60f, 0.9f)

    @Test fun visage_masque_des_la_premiere_image() {
        val t = MaskTimeline()
        t.add(0, listOf(face))
        assertEquals(1, t.at(0, 848, 480).size)
        assertEquals(1, t.at(399_999, 848, 480).size)
    }

    @Test fun prolonge_avant_et_apres() {
        val t = MaskTimeline()
        t.add(1_000_000, listOf(face))
        assertEquals(1, t.at(600_000, 848, 480).size)
        assertEquals(1, t.at(1_400_000, 848, 480).size)
    }

    @Test fun trou_de_moins_de_0_8_s_comble() {
        val t = MaskTimeline()
        t.add(0, listOf(face))
        t.add(100_000, emptyList())
        t.add(700_000, listOf(face))
        for (us in 0L..700_000L step 33_333) assertTrue("trou à $us µs", t.at(us, 848, 480).isNotEmpty())
    }

    @Test fun rien_au_dela_de_la_fenetre() {
        val t = MaskTimeline()
        t.add(0, listOf(face))
        assertTrue(t.at(400_001, 848, 480).isEmpty())
        assertTrue(t.at(-400_001, 848, 480).isEmpty())
    }

    @Test fun boite_agrandie_comme_sur_les_photos() {
        // Au moins 30 % de plus, remonté sur le front : même ovale que sur les photos.
        val t = MaskTimeline()
        t.add(0, listOf(face))
        val e = t.at(0, 848, 480).single()
        assertEquals(MaskGeometry.faceEllipse(face), e)
        assertTrue(e.rx >= 25f * 1.3f && e.ry >= 30f * 1.3f)
    }

    @Test fun borne_a_l_image() {
        val t = MaskTimeline()
        // Un visage à moitié hors champ garde son ovale entier ; un visage hors de l'image est ignoré.
        val half = Face(-40f, -40f, 60f, 60f, 0.9f)
        t.add(0, listOf(half, Face(5000f, 5000f, 10f, 10f, 0.9f)))
        assertEquals(listOf(MaskGeometry.faceEllipse(half)), t.at(0, 848, 480))
    }

    @Test fun plusieurs_visages_sur_plusieurs_detections() {
        val t = MaskTimeline()
        t.add(0, listOf(face))
        t.add(100_000, listOf(Face(400f, 200f, 40f, 40f, 0.9f)))
        assertEquals(2, t.at(50_000, 848, 480).size)
    }
}
