// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.ATT_READY
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.AttachmentEntity
import app.calc.scientific.data.GroupInviteEntity
import app.calc.scientific.data.GroupMemberEntity
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.data.OutboxEntity
import app.calc.scientific.data.PeerEntity
import app.calc.scientific.data.ThreadEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyContactsTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    @After fun close() = db.close()

    private val oldBox = ByteArray(32) { 1 }
    private val newBox = ByteArray(32) { 2 }

    /** « ancien » : contact d'avant Olm ; « olm » : contact actuel ; « demo » : fil sans contact. */
    private fun setup(): Unit = runBlocking {
        val threads = db.threadDao()
        threads.insertIfAbsent(ThreadEntity("ancien", "Contact"))
        threads.insertIfAbsent(ThreadEntity("olm", "Loutre placide"))
        threads.insertIfAbsent(ThreadEntity("demo", "Démo"))
        val k = ByteArray(32) { 9 }
        db.pairingDao().insertPeer(PeerEntity("ancien", oldBox, ByteArray(32) { 3 }, k, k, 1))
        db.pairingDao().insertPeer(PeerEntity("olm", newBox, ByteArray(32) { 4 }, k, k, 1, peerIdentity = ByteArray(32) { 5 }, olmSession = ByteArray(8)))
        for (t in listOf("ancien", "olm")) {
            db.messageDao().insert(MessageEntity("$t-1", t, "me", "Bonjour", 1, 2))
            db.messageDao().insert(MessageEntity("$t-2", t, "peer", "Photo", 2, 2))
            db.attachmentDao().insert(AttachmentEntity("$t-2", t, ByteArray(32), 1, ByteArray(32), 1, 10, 1, 1, ATT_READY, ByteArray(10), 0))
        }
        db.outboxDao().insert(OutboxEntity("o1", oldBox, ByteArray(4), "ancien-1", 1))
        db.outboxDao().insert(OutboxEntity("o2", newBox, ByteArray(4), "olm-1", 1))
        db.groupDao().insertInvite(GroupInviteEntity("g", "ancien", outgoing = false, name = "Équipe", memberCount = 2, at = 1))
        db.groupDao().upsertMember(GroupMemberEntity("g", 1, ByteArray(32), contactThreadId = "ancien", localName = null, left = false))
    }

    @Test fun l_ancien_contact_est_signale_dans_la_liste() = runBlocking {
        setup()
        val byId = db.threadDao().summariesFlow().first().associateBy { it.id }
        assertTrue(byId.getValue("ancien").legacy)
        assertFalse(byId.getValue("olm").legacy)
        assertFalse(byId.getValue("demo").legacy)
        assertTrue(db.threadDao().legacyFlow("ancien").first())
        assertFalse(db.threadDao().legacyFlow("olm").first())
    }

    @Test fun supprimer_un_ancien_contact_efface_tout_ce_qui_le_concerne() = runBlocking {
        setup()
        assertTrue(LegacyContacts.delete(db, "ancien"))
        assertNull(db.threadDao().thread("ancien"))
        assertNull(db.pairingDao().peer("ancien"))
        assertTrue(db.messageDao().messagesFlow("ancien").first().isEmpty())
        assertNull(db.attachmentDao().get("ancien-2"))
        assertEquals(listOf("o2"), db.outboxDao().all().map { it.id })
        assertTrue(db.groupDao().incomingInvitesFlow("ancien").first().isEmpty())
        assertNull(db.groupDao().members("g").single().contactThreadId)
        // Le contact Olm n'est pas touché.
        assertNotNull(db.threadDao().thread("olm"))
        assertEquals(2, db.messageDao().messagesFlow("olm").first().size)
        assertNotNull(db.attachmentDao().get("olm-2"))
    }

    @Test fun un_contact_olm_n_est_pas_supprime() = runBlocking {
        setup()
        assertFalse(LegacyContacts.delete(db, "olm"))
        assertFalse(LegacyContacts.delete(db, "demo"))
        assertNotNull(db.pairingDao().peer("olm"))
        assertNotNull(db.threadDao().thread("demo"))
    }
}
