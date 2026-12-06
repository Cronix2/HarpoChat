// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.ATT_READY
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.AttachmentEntity
import app.calc.scientific.data.GROUP_ACTIVE
import app.calc.scientific.data.GROUP_LEFT
import app.calc.scientific.data.GroupEntity
import app.calc.scientific.data.GroupInviteEntity
import app.calc.scientific.data.GroupMemberEntity
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.data.OutboxEntity
import app.calc.scientific.data.PeerEntity
import app.calc.scientific.data.ThreadEntity
import app.calc.scientific.data.THREAD_GROUP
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

/** Suppression d'un contact actuel, sur ce téléphone seulement. */
@RunWith(AndroidJUnit4::class)
class ContactRemovalTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    @After fun close() = db.close()

    private val box = ByteArray(32) { 2 }
    private val otherBox = ByteArray(32) { 7 }

    /** « loutre » : contact à supprimer ; « hibou » : autre contact, qui ne doit pas bouger. */
    private fun setup(): Unit = runBlocking {
        val k = ByteArray(32) { 9 }
        for ((t, b) in listOf("loutre" to box, "hibou" to otherBox)) {
            db.threadDao().insertIfAbsent(ThreadEntity(t, t))
            db.pairingDao().insertPeer(PeerEntity(t, b, ByteArray(32) { 4 }, k, k, 1, peerIdentity = ByteArray(32) { 5 }, olmSession = ByteArray(8)))
            db.messageDao().insert(MessageEntity("$t-1", t, "me", "Bonjour", 1, 2))
            db.messageDao().insert(MessageEntity("$t-2", t, "peer", "Photo", 2, 2))
            db.attachmentDao().insert(AttachmentEntity("$t-2", t, ByteArray(32), 1, ByteArray(32), 1, 10, 1, 1, ATT_READY, ByteArray(10), 0))
        }
        db.outboxDao().insert(OutboxEntity("o1", box, ByteArray(4), "loutre-1", 1))
        db.outboxDao().insert(OutboxEntity("o2", otherBox, ByteArray(4), "hibou-1", 1))
        db.groupDao().insertInvite(GroupInviteEntity("g0", "loutre", outgoing = false, name = "Équipe", memberCount = 2, at = 1))
    }

    private fun group(id: String, admin: Boolean, adminThread: String?, state: Int = GROUP_ACTIVE): Unit = runBlocking {
        db.threadDao().insertIfAbsent(ThreadEntity(id, "Groupe $id", kind = THREAD_GROUP))
        db.groupDao().upsertGroup(
            GroupEntity(id, isAdmin = admin, adminThreadId = adminThread, myRank = if (admin) 0 else 1, signingSeed = ByteArray(32),
                generation = 1, secret = ByteArray(32), prevSecret = null, prevUntil = null, nextRank = 3, state = state, createdAt = 0)
        )
    }

    private fun member(group: String, rank: Int, contact: String?, left: Boolean = false): Unit = runBlocking {
        db.groupDao().upsertMember(GroupMemberEntity(group, rank, ByteArray(32) { rank.toByte() }, contactThreadId = contact, localName = null, left = left))
    }

    @Test fun supprime_tout_ce_qui_concerne_le_contact() = runBlocking {
        setup()
        // Simple membre d'un groupe administré par un autre : le lien est oublié.
        group("g1", admin = false, adminThread = "hibou"); member("g1", 0, "hibou"); member("g1", 2, "loutre")
        assertTrue(ContactRemoval.delete(db, "loutre"))
        assertNull(db.threadDao().thread("loutre"))
        assertNull(db.pairingDao().peer("loutre"))
        assertTrue(db.messageDao().messagesFlow("loutre").first().isEmpty())
        assertNull(db.attachmentDao().get("loutre-2"))
        assertEquals(listOf("o2"), db.outboxDao().all().map { it.id })
        assertTrue(db.groupDao().incomingInvitesFlow("loutre").first().isEmpty())
        assertNull(db.groupDao().members("g1").single { it.rank == 2 }.contactThreadId)
        // L'autre contact n'est pas touché.
        assertNotNull(db.pairingDao().peer("hibou"))
        assertEquals(2, db.messageDao().messagesFlow("hibou").first().size)
        assertNotNull(db.attachmentDao().get("hibou-2"))
        assertEquals("hibou", db.groupDao().members("g1").single { it.rank == 0 }.contactThreadId)
    }

    @Test fun refuse_si_le_contact_administre_un_de_mes_groupes() = runBlocking {
        setup()
        group("g2", admin = false, adminThread = "loutre"); member("g2", 0, "loutre")
        val b = ContactRemoval.blocker(db, "loutre")
        assertEquals(ContactRemoval.Blocker("Groupe g2", contactIsAdmin = true), b)
        assertFalse(ContactRemoval.delete(db, "loutre"))
        assertNotNull(db.pairingDao().peer("loutre"))
    }

    @Test fun refuse_si_le_contact_est_membre_d_un_groupe_que_j_administre() = runBlocking {
        setup()
        group("g3", admin = true, adminThread = null); member("g3", 1, "loutre")
        assertEquals(ContactRemoval.Blocker("Groupe g3", contactIsAdmin = false), ContactRemoval.blocker(db, "loutre"))
        assertFalse(ContactRemoval.delete(db, "loutre"))
    }

    @Test fun un_groupe_quitte_ou_un_membre_parti_ne_bloque_pas() = runBlocking {
        setup()
        group("g4", admin = false, adminThread = "loutre", state = GROUP_LEFT)
        group("g5", admin = true, adminThread = null); member("g5", 1, "loutre", left = true)
        assertNull(ContactRemoval.blocker(db, "loutre"))
        assertTrue(ContactRemoval.delete(db, "loutre"))
    }

    @Test fun un_fil_sans_contact_n_est_pas_supprime() = runBlocking {
        db.threadDao().insertIfAbsent(ThreadEntity("demo", "Démo"))
        assertFalse(ContactRemoval.delete(db, "demo"))
        assertNotNull(db.threadDao().thread("demo"))
    }
}
