// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.e2e.unhex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadReceiptsTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    @After fun close() = db.close()

    private fun id(n: Int) = "%032x".format(n)

    private fun setup() = runBlocking {
        db.messageDao().insert(MessageEntity(id(1), "fil", "peer", "Salut", 1, 2))
        db.messageDao().insert(MessageEntity(id(2), "fil", "peer", "Ça va ?", 2, 2))
        db.messageDao().insert(MessageEntity(id(3), "fil", "peer", "Déjà lu", 0, 3))
        db.messageDao().insert(MessageEntity(id(4), "fil", "me", "Oui", 3, 2))
    }

    private fun status(i: Int) = runBlocking { db.messageDao().messagesFlow("fil").first().first { it.id == id(i) }.status }

    @Test fun reglage_desactive_par_defaut() = runBlocking {
        assertFalse(ReadReceipts.enabled(db))
        ReadReceipts.setEnabled(db, true)
        assertTrue(ReadReceipts.enabled(db))
    }

    @Test fun reglage_desactive_rien_ne_part_mais_lu_localement() = runBlocking {
        setup()
        assertTrue(ReadReceipts.markRead(db, "fil").isEmpty())
        assertEquals(3, status(1))
        assertEquals(3, status(2))
    }

    @Test fun reglage_actif_accuse_les_messages_non_lus() = runBlocking {
        setup()
        ReadReceipts.setEnabled(db, true)
        val sent = ReadReceipts.markRead(db, "fil")
        assertEquals(listOf(id(1), id(2)), sent.map { it.joinToString("") { b -> "%02x".format(b) } }.sorted())
        // Une seconde fois : plus rien à accuser.
        assertTrue(ReadReceipts.markRead(db, "fil").isEmpty())
    }

    @Test fun lu_recu_ignore_si_je_n_envoie_pas_les_miens() = runBlocking {
        setup()
        ReadReceipts.apply(db, listOf(id(4).unhex()))
        assertEquals(2, status(4))
        ReadReceipts.setEnabled(db, true)
        ReadReceipts.apply(db, listOf(id(4).unhex()))
        assertEquals(3, status(4))
    }
}
