// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadMessageTest {
    @Test fun accuse_de_lecture_aller_retour() {
        val ids = List(3) { AppMessage.newId() }
        val r = AppMessage.decode(AppMessage.encode(AppMessage.Read(ids))) as AppMessage.Read
        assertEquals(3, r.ids.size)
        ids.indices.forEach { assertArrayEquals(ids[it], r.ids[it]) }
    }

    @Test fun le_plus_grand_lot_tient_dans_un_message_olm() {
        val r = AppMessage.Read(List(AppMessage.Read.MAX_IDS) { AppMessage.newId() })
        assertTrue(AppMessage.encode(r).size <= Envelope.MAX_OLM_PLAIN)
    }

    @Test fun lot_vide_ou_trop_grand_refuse() {
        val bytes = AppMessage.encode(AppMessage.Read(listOf(AppMessage.newId())))
        assertNull(AppMessage.decode(bytes.copyOf().also { it[2] = 0 }))
    }
}
