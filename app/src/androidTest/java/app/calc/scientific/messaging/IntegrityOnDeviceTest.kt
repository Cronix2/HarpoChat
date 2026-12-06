// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.MessageEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Rejets signalés dans la conversation : une ligne système par heure au plus, pas de mélange entre fils. */
@RunWith(AndroidJUnit4::class)
class IntegrityOnDeviceTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    @After fun close() = db.close()

    private val h = 3_600_000L
    private val t0 = 1_800_000_000_000L
    private suspend fun lines(thread: String) = db.messageDao().messagesFlow(thread).first().filter { it.body == Integrity.REJECTED }

    @Test fun une_ligne_par_heure_au_plus() = runBlocking {
        repeat(50) { Integrity.rejected(db, "fil", t0 + it * 1000, null) }
        assertEquals(1, lines("fil").size)
        Integrity.rejected(db, "fil", t0 + h, null)
        assertEquals(2, lines("fil").size)
        assertEquals(Integrity.SENDER, lines("fil").first().sender)
    }

    @Test fun chaque_conversation_a_son_compte() = runBlocking {
        Integrity.rejected(db, "a", t0, null)
        Integrity.rejected(db, "b", t0 + 1, null)
        assertEquals(1, lines("a").size)
        assertEquals(1, lines("b").size)
    }

    @Test fun les_messages_du_contact_ne_comptent_pas() = runBlocking {
        db.messageDao().insert(MessageEntity("m1", "fil", "peer", "bonjour", t0, 2))
        Integrity.rejected(db, "fil", t0 + 1, null)
        assertEquals(1, lines("fil").size)
    }

    @Test fun ligne_ephemere_suit_la_duree_du_fil() = runBlocking {
        Integrity.rejected(db, "fil", t0, t0 + 60_000)
        assertEquals(t0 + 60_000, lines("fil").single().expiresAt)
    }
}
