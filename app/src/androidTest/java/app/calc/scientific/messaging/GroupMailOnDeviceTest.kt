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
import app.calc.scientific.data.PeerEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.GroupEnvelope
import app.calc.scientific.e2e.hex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.corekit.megolmMaxMessageLen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun photo_annoncee_dans_le_groupe() {
        val photo = AppMessage.Photo(AppMessage.newId(), System.currentTimeMillis(), 0, Crypto.random(32), 20_000, Crypto.random(32),
            AppMessage.Photo.BUCKET_1M, 340_000, 1600, 1200)
        val blobs = runBlocking { mails[0].compose(id, photo) }
        receive(1, blobs)
        val m = inbox(1).single()
        assertEquals("Photo", m.body)
        assertEquals("rank:0", m.sender)
        val a = runBlocking { dbs[1].attachmentDao().get(m.id) }!!
        assertEquals(app.calc.scientific.data.ATT_REMOTE, a.state)
        assertTrue(a.key.contentEquals(photo.key))
        assertEquals(340_000, a.length)
    }

    @Test fun vocal_annonce_dans_le_groupe() {
        val voice = AppMessage.Voice(AppMessage.newId(), System.currentTimeMillis(), 0, Crypto.random(32), 20_000, Crypto.random(32),
            AppMessage.Photo.BUCKET_256K, 90_000, 30_000, ByteArray(AppMessage.Voice.BARS) { 3 })
        val blobs = runBlocking { mails[0].compose(id, voice) }
        receive(1, blobs); receive(2, blobs)
        for (member in 1..2) {
            val m = inbox(member).single()
            assertEquals(AttachmentPost.BODY_VOICE, m.body)
            assertEquals("rank:0", m.sender)
            val a = runBlocking { dbs[member].attachmentDao().get(m.id) }!!
            assertEquals(app.calc.scientific.data.KIND_VOICE, a.kind)
            assertEquals(30_000, a.durationMs)
            assertTrue(a.key.contentEquals(voice.key))
        }
    }

    @Test fun video_annoncee_dans_le_groupe() {
        val video = AppMessage.Video(AppMessage.newId(), System.currentTimeMillis(), 0, Crypto.random(32), 20_000, Crypto.random(32),
            AppMessage.Video.BUCKET_4M, 3_500_000, 24_000, 848, 480)
        val blobs = runBlocking { mails[0].compose(id, video) }
        receive(1, blobs); receive(2, blobs)
        for (member in 1..2) {
            val m = inbox(member).single()
            assertEquals(AttachmentPost.BODY_VIDEO, m.body)
            assertEquals("rank:0", m.sender)
            val a = runBlocking { dbs[member].attachmentDao().get(m.id) }!!
            assertEquals(app.calc.scientific.data.KIND_VIDEO, a.kind)
            assertEquals(24_000, a.durationMs)
            assertEquals(848, a.width)
            assertEquals(AppMessage.Video.BUCKET_4M, a.bucket)
            assertTrue(a.key.contentEquals(video.key))
        }
    }

    @Test fun l_auteur_supprime_son_message_un_autre_membre_non() {
        val t = text("à effacer")
        val first = runBlocking { mails[0].compose(id, t) }
        receive(1, first); receive(2, first)
        // Le membre 2 tente de supprimer le message du membre 0 : ignoré.
        receive(1, runBlocking { mails[2].compose(id, AppMessage.Delete(listOf(t.id))) })
        assertEquals(listOf("à effacer"), inbox(1).map { it.body })
        // L'auteur le supprime : il disparaît chez les autres.
        receive(1, runBlocking { mails[0].compose(id, AppMessage.Delete(listOf(t.id))) })
        assertTrue(inbox(1).isEmpty())
    }

    @Test fun suppression_arrivee_avant_le_message() {
        val t = text("trop tard")
        val (session, msg) = runBlocking { mails[0].compose(id, t) }.let { it[0] to it[1] }
        receive(2, listOf(session))
        receive(2, runBlocking { mails[0].compose(id, AppMessage.Delete(listOf(t.id))) })
        receive(2, listOf(msg))
        assertTrue(inbox(2).isEmpty())
    }

    @Test fun capture_signalee_dans_le_groupe() {
        receive(1, runBlocking { mails[2].compose(id, AppMessage.Capture(AppMessage.newId(), System.currentTimeMillis(), AppMessage.Capture.SCREENSHOT)) })
        val m = inbox(1).single()
        assertEquals("sys:rank:2", m.sender)
        assertEquals(Deletions.CAPTURE_SCREENSHOT, m.body)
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

    /** B (rang 1) et C (rang 2) sont contacts entre eux ; A (rang 0) ne connaît ni l'un ni l'autre par ce lien. */
    private fun makeContacts() = runBlocking {
        val bc = Crypto.random(32)
        val cb = Crypto.random(32)
        dbs[1].pairingDao().insertPeer(PeerEntity("t-BC", Crypto.random(32), Crypto.random(32), bc, cb, 1, Crypto.random(32), null))
        dbs[2].pairingDao().insertPeer(PeerEntity("t-CB", Crypto.random(32), Crypto.random(32), cb, bc, 1, Crypto.random(32), null))
        // Un contact de A sans rapport avec le groupe.
        dbs[0].pairingDao().insertPeer(PeerEntity("t-AX", Crypto.random(32), Crypto.random(32), Crypto.random(32), Crypto.random(32), 1, Crypto.random(32), null))
    }

    private fun announce(from: Int) = runBlocking { mails[from].announce(id) }
    private fun contactOf(of: Int, rank: Int) = runBlocking { dbs[of].groupDao().members(id).first { it.rank == rank }.contactThreadId }

    @Test fun deux_contacts_se_reconnaissent_les_autres_non() {
        makeContacts()
        val blobs = List(3) { announce(it) }
        for (to in 0..2) for (from in 0..2) if (from != to) receive(to, blobs[from])
        assertEquals("t-BC", contactOf(1, 2))
        assertEquals("t-CB", contactOf(2, 1))
        assertNull(contactOf(0, 1))
        assertNull(contactOf(0, 2))
        // Les annonces portent aussi la clé de session : un message suivant n'en renvoie pas.
        assertEquals(1, send(1, "après l'annonce").size)
    }

    @Test fun annonce_une_fois_par_generation() {
        assertEquals(2, announce(0).size)
        assertTrue(announce(0).isEmpty())
    }

    @Test fun depart_publie_et_reconnu() {
        val blob = runBlocking { mails[1].leave(id) }
        assertEquals(1, blob.size)
        val events = runBlocking { blob.map { mails[0].receive(id, secret, 1, it) } }
        assertEquals(GroupMail.Event.Left(1), events.single())
        // Un départ « signé » par un autre membre ne passe pas.
        val forged = runBlocking { mails[2].leave(id) }
        runBlocking { dbs[0].groupDao().markLeft(id, 2) }
        assertNull(runBlocking { mails[0].receive(id, secret, 1, forged.single()) })
    }

    @Test fun transfert_publie_et_lu_par_les_membres() {
        // L'administrateur (rang 0) cède le rôle au rang 1 : le transfert signé part dans la boîte.
        val blob = runBlocking { mails[0].transfer(id, 1) }
        assertEquals(1, blob.size)
        for (member in 1..2) {
            assertEquals(GroupMail.Event.Transferred(0, 1), runBlocking { mails[member].receive(id, secret, 1, blob.single()) })
        }
        // Un transfert signé par un simple membre est lu (signature valide) mais vient du mauvais rang :
        // c'est GroupOffice qui le refuse (rang signataire différent de l'administrateur).
        val fromMember = runBlocking { mails[2].transfer(id, 1) }
        assertEquals(GroupMail.Event.Transferred(2, 1), runBlocking { mails[1].receive(id, secret, 1, fromMember.single()) })
    }

    @Test fun un_ancien_administrateur_peut_partir() {
        // Après un transfert, l'ancien administrateur (rang 0) est un membre comme un autre.
        runBlocking {
            val g = dbs[0].groupDao().group(id)!!
            dbs[0].groupDao().upsertGroup(GroupEntity(id, isAdmin = false, adminThreadId = "nouvel-admin", myRank = 0, signingSeed = seeds[0],
                generation = 1, secret = secret, prevSecret = null, prevUntil = null, nextRank = 3, state = GROUP_ACTIVE, createdAt = g.createdAt, adminRank = 1))
        }
        val blob = runBlocking { mails[0].leave(id) }
        assertEquals(GroupMail.Event.Left(0), runBlocking { mails[1].receive(id, secret, 1, blob.single()) })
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
