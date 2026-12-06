// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Réponse citée et spoiler des médias (note 2026-12-06-v1.1-design.md). */
class ReplySpoilerMessageTest {
    private val t0 = 1_800_000_000_000L

    @Test fun un_texte_sans_reponse_garde_l_ancien_format() {
        val m = AppMessage.Text(AppMessage.newId(), t0, 0, "salut")
        val bytes = AppMessage.encode(m)
        assertEquals(1.toByte(), bytes[1]) // type TEXT d'origine : lisible par les versions antérieures
        assertNull((AppMessage.decode(bytes) as AppMessage.Text).replyTo)
    }

    @Test fun une_reponse_porte_l_identifiant_du_message_cite() {
        val cited = AppMessage.newId()
        val m = AppMessage.Text(AppMessage.newId(), t0, 3600, "oui, à 20 h", replyTo = cited)
        val d = AppMessage.decode(AppMessage.encode(m)) as AppMessage.Text
        assertArrayEquals(m.id, d.id)
        assertArrayEquals(cited, d.replyTo)
        assertEquals("oui, à 20 h", d.body)
        assertEquals(3600L, d.ttlSeconds)
    }

    @Test fun une_reponse_laisse_16_octets_de_moins_au_texte() {
        assertEquals(AppMessage.MAX_TEXT_BYTES - AppMessage.ID_BYTES, AppMessage.MAX_REPLY_TEXT_BYTES)
        val m = AppMessage.Text(AppMessage.newId(), t0, 0, "a".repeat(AppMessage.MAX_REPLY_TEXT_BYTES), replyTo = AppMessage.newId())
        assertTrue(AppMessage.encode(m).size <= Envelope.MAX_OLM_PLAIN)
    }

    @Test fun une_reponse_tronquee_est_refusee() {
        val m = AppMessage.Text(AppMessage.newId(), t0, 0, "", replyTo = AppMessage.newId())
        val bytes = AppMessage.encode(m)
        assertNull(AppMessage.decode(bytes.copyOf(bytes.size - 1)))
    }

    private fun photo(spoiler: Boolean) = AppMessage.Photo(
        AppMessage.newId(), t0, 0, Crypto.random(32), 1, Crypto.random(32), AppMessage.Photo.BUCKET_256K, 1000, 10, 10, spoiler = spoiler
    )

    @Test fun un_media_sans_spoiler_garde_l_ancien_format() {
        val bytes = AppMessage.encode(photo(false))
        assertEquals(107, bytes.size)
        assertFalse((AppMessage.decode(bytes) as AppMessage.Photo).spoiler)
    }

    @Test fun le_spoiler_d_un_media_tient_en_un_octet_final() {
        val bytes = AppMessage.encode(photo(true))
        assertEquals(108, bytes.size)
        assertTrue((AppMessage.decode(bytes) as AppMessage.Photo).spoiler)
        // Une version antérieure lit les mêmes champs et ignore l'octet final.
        assertEquals(1, bytes.last().toInt())
    }

    @Test fun spoiler_d_un_vocal_et_d_une_video() {
        val v = AppMessage.Voice(AppMessage.newId(), t0, 0, Crypto.random(32), 1, Crypto.random(32), 0, 1000, 2000, ByteArray(AppMessage.Voice.BARS), spoiler = true)
        assertTrue((AppMessage.decode(AppMessage.encode(v)) as AppMessage.Voice).spoiler)
        val w = AppMessage.Video(AppMessage.newId(), t0, 0, Crypto.random(32), 1, Crypto.random(32), 0, 1000, 2000, 848, 480, spoiler = true)
        assertTrue((AppMessage.decode(AppMessage.encode(w)) as AppMessage.Video).spoiler)
        val plain = AppMessage.Video(AppMessage.newId(), t0, 0, Crypto.random(32), 1, Crypto.random(32), 0, 1000, 2000, 848, 480)
        assertFalse((AppMessage.decode(AppMessage.encode(plain)) as AppMessage.Video).spoiler)
    }
}
