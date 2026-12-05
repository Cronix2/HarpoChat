// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteCaptureMessageTest {

    @Test fun `une suppression se code et se décode`() {
        val ids = List(3) { AppMessage.newId() }
        val d = AppMessage.decode(AppMessage.encode(AppMessage.Delete(ids))) as AppMessage.Delete
        assertEquals(3, d.ids.size)
        assertArrayEquals(ids[1], d.ids[1])
    }

    @Test fun `une suppression vide ou trop longue est refusée`() {
        assertTrue(runCatching { AppMessage.encode(AppMessage.Delete(emptyList())) }.isFailure)
        assertTrue(runCatching { AppMessage.encode(AppMessage.Delete(List(51) { AppMessage.newId() })) }.isFailure)
        // Un message forgé annonçant zéro id est rejeté au décodage.
        assertNull(AppMessage.decode(byteArrayOf(1, 10, 0)))
    }

    @Test fun `un signalement de capture se code et se décode`() {
        val id = AppMessage.newId()
        val c = AppMessage.decode(AppMessage.encode(AppMessage.Capture(id, 1_800_000_000_000, AppMessage.Capture.RECORDING))) as AppMessage.Capture
        assertArrayEquals(id, c.id)
        assertEquals(1_800_000_000_000, c.sentAt)
        assertEquals(AppMessage.Capture.RECORDING, c.kind)
        assertNull(AppMessage.decode(AppMessage.encode(AppMessage.Capture(id, 0, 0)).also { it[it.size - 1] = 7 }))
    }
}
