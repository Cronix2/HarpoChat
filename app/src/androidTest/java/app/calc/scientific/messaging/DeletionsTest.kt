// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.ATT_READY
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.AttachmentEntity
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.data.OutboxEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.hex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeletionsTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    @After fun close() = db.close()

    private suspend fun msg(id: String, sender: String) = db.messageDao().insert(MessageEntity(id, "fil", sender, "texte $id", 1, 2))
    private suspend fun bodies() = db.messageDao().messagesFlow("fil").first().map { it.id }

    @Test fun l_auteur_supprime_ses_messages_pas_ceux_des_autres() = runBlocking {
        msg("a1", "rank:1"); msg("a2", "rank:1"); msg("b1", "rank:2")
        Deletions.apply(db, "fil", "rank:1", listOf("a1", "b1"), now = 10)
        assertEquals(listOf("a2", "b1"), bodies())
    }

    @Test fun suppression_recue_avant_le_message() = runBlocking {
        Deletions.apply(db, "fil", "peer", listOf("x1"), now = 10)
        assertTrue(Deletions.tombstoned(db, "fil", "peer", "x1"))
        // Un autre auteur portant le même id n'est pas concerné.
        assertFalse(Deletions.tombstoned(db, "fil", "rank:3", "x1"))
    }

    @Test fun suppression_locale_efface_photo_et_file_d_envoi() = runBlocking {
        msg("p1", "me")
        db.attachmentDao().insert(AttachmentEntity("p1", "fil", ByteArray(32), 1, ByteArray(32), 0, 10, 1, 1, ATT_READY, ByteArray(10), 1))
        db.outboxDao().insert(OutboxEntity("o1", ByteArray(32), ByteArray(10), "p1", 1))
        Deletions.deleteLocal(db, "p1")
        assertTrue(bodies().isEmpty())
        assertNull(db.attachmentDao().get("p1"))
        assertTrue(db.outboxDao().all().isEmpty())
    }

    @Test fun signalement_de_capture_range_comme_ligne_systeme() = runBlocking {
        val c = AppMessage.Capture(AppMessage.newId(), 5, AppMessage.Capture.SCREENSHOT)
        assertTrue(Deletions.storeCapture(db, "fil", "peer", c, now = 9, ttlSeconds = 0))
        val m = db.messageDao().messagesFlow("fil").first().single()
        assertEquals(c.id.hex(), m.id)
        assertEquals("sys:peer", m.sender)
        assertEquals(Deletions.CAPTURE_SCREENSHOT, m.body)
        // Rejoué : ignoré.
        assertFalse(Deletions.storeCapture(db, "fil", "peer", c, now = 9, ttlSeconds = 0))
    }
}
