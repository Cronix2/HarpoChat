// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.data.KIND_PHOTO
import app.calc.scientific.data.KIND_VIDEO
import app.calc.scientific.data.KIND_VOICE
import app.calc.scientific.data.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class MediaGalleryTest {
    private val zone = ZoneId.of("Europe/Paris")
    private fun at(y: Int, m: Int, d: Int) = LocalDateTime.of(y, m, d, 12, 0).atZone(zone).toInstant().toEpochMilli()
    private fun item(id: String, kind: Int, time: Long) = MediaItem(id, "fil", kind, 0, 0, 0, 0, 0, time, false)
    private val now = at(2026, 12, 6)

    @Test fun groupe_par_mois_du_plus_recent_au_plus_ancien() {
        val items = listOf(
            item("a", KIND_PHOTO, at(2026, 11, 3)),
            item("b", KIND_PHOTO, at(2026, 12, 5)),
            item("c", KIND_VIDEO, at(2026, 12, 1)),
            item("d", KIND_PHOTO, at(2025, 12, 20))
        )
        val s = MediaGallery.sections(items, now, zone)
        assertEquals(listOf("Ce mois-ci", "Novembre", "Décembre 2025"), s.map { it.label })
        assertEquals(listOf(listOf("b", "c"), listOf("a"), listOf("d")), s.map { sec -> sec.items.map { it.messageId } })
    }

    @Test fun photos_et_videos_d_un_cote_vocaux_de_l_autre() {
        val items = listOf(item("p", KIND_PHOTO, now), item("v", KIND_VOICE, now), item("f", KIND_VIDEO, now))
        assertEquals(listOf("p", "f"), MediaGallery.visual(items).map { it.messageId })
        assertEquals(listOf("v"), MediaGallery.voices(items).map { it.messageId })
    }

    @Test fun rien_sans_media() = assertEquals(emptyList<Any>(), MediaGallery.sections(emptyList(), now, zone))
}
