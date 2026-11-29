// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.GROUP_ACTIVE
import app.calc.scientific.data.GroupEntity
import app.calc.scientific.data.GroupMemberEntity
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.GroupEnvelope
import app.calc.scientific.e2e.hex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.corekit.megolmMaxMessageLen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Messages de groupe par Megolm, avec le vrai noyau : trois membres, chacun avec sa base. */
@RunWith(AndroidJUnit4::class)
class GroupMailOnDeviceTest {

    private val gid = Crypto.random(16)
    private val id = gid.hex()
    private val secret = Crypto.random(32)
    private val seeds = List(3) { Crypto.random(32) }
    private val dbs = List(3) {
        Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    }
    private val mails = dbs.map { GroupMail(it, Crypto.random(32)) }

    init {
        runBlocking {
            dbs.forEachIndexed { me, db ->
                val g = db.groupDao()
                g.upsertGroup(
                    GroupEntity(id, isAdmin = me == 0, adminThreadId = if (me == 0) null else "admin", myRank = me, signingSeed = seeds[me],
                        generation = 1, secret = secret, prevSecret = null, prevUntil = null, nextRank = 3, state = GROUP_ACTIVE, createdAt = 0)
                )
                seeds.forEachIndexed { r, s -> g.upsertMember(GroupMemberEntity(id, r, Crypto.ed25519Public(s), null, null, false)) }
            }
        }
    }

    @After fun close() = dbs.forEach { it.close() }

    private fun text(body: String) = AppMessage.Text(AppMessage.newId(), System.currentTimeMillis(), 0, body)
    private fun send(from: Int, body: String) = runBlocking { mails[from].compose(id, text(body)) }
    private fun receive(to: Int, blobs: List<ByteArray>) = runBlocking { blobs.forEach { mails[to].receive(id, secret, 1, it) } }
    private fun inbox(of: Int): List<MessageEntity> = runBlocking { dbs[of].messageDao().messagesFlow(id).first() }

    @Test fun conversation_a_trois() {
        val hello = send(0, "Bonjour à tous")
        receive(1, hello); receive(2, hello)
        assertEquals(listOf("Bonjour à tous"), inbox(1).map { it.body })
        assertEquals("rank:0", inbox(2).single().sender)
        val reply = send(1, "Salut")
        receive(0, reply); receive(2, reply)
        assertEquals(listOf("Salut"), inbox(0).map { it.body })
        assertEquals(listOf("Bonjour à tous", "Salut"), inbox(2).sortedBy { it.time }.map { it.body })
        assertEquals("rank:1", inbox(0).single().sender)
    }

    @Test fun message_avant_la_cle_affiche_ensuite() {
        val (session, msg) = send(0, "en avance").let { it[0] to it[1] }
        receive(2, listOf(msg))
        assertTrue(inbox(2).isEmpty())
        receive(2, listOf(session))
        assertEquals(listOf("en avance"), inbox(2).map { it.body })
    }

    @Test fun rejeu_refuse() {
        val blobs = runBlocking { mails[0].compose(id, AppMessage.Text(AppMessage.newId(), System.currentTimeMillis(), 60, "éphémère")) }
        receive(1, blobs)
        assertEquals(1, inbox(1).size)
        // Le message éphémère est détruit à échéance...
        runBlocking { dbs[1].messageDao().purgeExpired(Long.MAX_VALUE) }
        assertTrue(inbox(1).isEmpty())
        // ...puis rejoué : même message Megolm dans une enveloppe neuve (nonce différent). Il ne revient pas.
        val env = GroupEnvelope.keys(gid, secret).envelope
        val (kind, content) = GroupEnvelope.open(env, blobs[1])!!
        receive(1, listOf(GroupEnvelope.seal(env, kind, content)))
        assertTrue(inbox(1).isEmpty())
    }

    @Test fun membre_retire_ignore() {
        runBlocking { dbs[1].groupDao().markLeft(id, 2) }
        receive(1, send(2, "je ne suis plus là"))
        assertTrue(inbox(1).isEmpty())
    }

    @Test fun mon_echo_ignore() {
        val blobs = send(0, "écho")
        receive(0, blobs)
        assertTrue(inbox(0).isEmpty())
    }

    @Test fun rotation_apres_100_messages() {
        val sizes = List(101) { send(0, "n$it").size }
        assertEquals(2, sizes[0])
        assertTrue(sizes.subList(1, 100).all { it == 1 })
        assertEquals(2, sizes[100])
    }

    @Test fun taille_max_verifiee_avec_le_noyau() {
        val max = "a".repeat(GroupEnvelope.MAX_TEXT_BYTES)
        val plain = AppMessage.encode(text(max)).size
        assertTrue(2 + megolmMaxMessageLen(plain.toUInt()).toInt() <= Crypto.MAX_PLAIN)
        val blobs = send(0, max)
        assertTrue(blobs.all { it.size <= 1400 })
        receive(1, blobs)
        assertEquals(max, inbox(1).single().body)
    }
}
