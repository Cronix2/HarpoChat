// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.corekit.FfiException
import org.corekit.OlmAccount
import org.corekit.OlmSession
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Olm (vodozemac, dans le noyau) avec le protocole de l'app : appairage v2, premier message porté
 * par l'acceptation, enveloppe, tailles au pire cas, rejeu et sérialisation.
 */
@RunWith(AndroidJUnit4::class)
class OlmOnDeviceTest {

    private val key = Crypto.random(32)
    private val hello = "calc-hello-v1".toByteArray()

    private class Side(val account: OlmAccount, var session: OlmSession, val keys: Pairing.PairKeys)

    /** Appairage complet entre deux comptes réels, comme PostOffice le déroule. */
    private fun pair(): Pair<Side, Side> {
        val accA = OlmAccount()
        val accB = OlmAccount()
        val inv = Pairing.newInvite(Pairing.QR_TTL_MS)
        // B : demande avec une clé à usage unique.
        accB.generateOneTimeKeys(1u)
        val otk = accB.oneTimeKeys().first()
        accB.markKeysAsPublished()
        val eB = Crypto.x25519KeyPair()
        val kB = Crypto.random(32)
        val req = Pairing.openRequest(inv.secret, Pairing.sealRequest(inv.secret, Pairing.Request(eB.public, kB, accB.identityKey(), otk, "Bob")))!!
        // A : session sortante, premier message dans l'acceptation.
        val sA = accA.createOutboundSession(req.identityKey, req.oneTimeKey)
        val h = sA.encrypt(hello)
        assertEquals(0, h.msgType.toInt())
        val eA = Crypto.x25519KeyPair()
        val keysA = Pairing.derive(inv.secret, eA.private, eA.public, req.ePub, accA.identityKey(), req.identityKey, inviter = true)
        val acc = Pairing.openAccept(inv.secret, kB, Pairing.sealAccept(inv.secret, kB, Pairing.Accept(eA.public, accA.identityKey(), h.body, "Alice")))!!
        // B : session entrante à partir de ce premier message.
        val inbound = accB.createInboundSession(acc.identityKey, acc.hello)
        assertArrayEquals(hello, inbound.plaintext)
        val keysB = Pairing.derive(inv.secret, eB.private, eB.public, acc.ePub, accB.identityKey(), acc.identityKey, inviter = false)
        assertEquals(keysA.threadId, keysB.threadId)
        return Side(accA, sA, keysA) to Side(accB, inbound.session, keysB)
    }

    private fun send(from: Side, m: AppMessage): ByteArray {
        val e = from.session.encrypt(AppMessage.encode(m))
        return Envelope.seal(from.keys.keyOut, e.msgType.toInt(), e.body)
    }

    private fun receive(to: Side, blob: ByteArray): AppMessage? {
        val (type, body) = Envelope.open(to.keys.keyIn, blob) ?: return null
        return AppMessage.decode(to.session.decrypt(type.toUByte(), body))
    }

    @Test fun conversation_dans_les_deux_sens() {
        val (a, b) = pair()
        val m1 = receive(b, send(a, AppMessage.Text(AppMessage.newId(), 1, 0, "Salut"))) as AppMessage.Text
        assertEquals("Salut", m1.body)
        val m2 = receive(a, send(b, AppMessage.Text(AppMessage.newId(), 2, 0, "Ça va ?"))) as AppMessage.Text
        assertEquals("Ça va ?", m2.body)
        // Après la réponse de B, A passe aux messages normaux (type 1).
        val e = a.session.encrypt("x".toByteArray())
        assertEquals(1, e.msgType.toInt())
    }

    @Test fun le_plus_long_texte_tient_dans_1400_octets_meme_apres_beaucoup_de_messages() {
        val (a, b) = pair()
        val max = "é".repeat(AppMessage.MAX_TEXT_BYTES / 2)
        // A n'a pas encore reçu de réponse : ses messages restent des pré-clés, compteurs croissants.
        repeat(300) { i ->
            val blob = send(a, AppMessage.Text(AppMessage.newId(), i.toLong(), 0, max))
            assertEquals(1400, blob.size)
            if (i % 50 == 0) assertNotNull(receive(b, blob))
        }
        val reply = send(b, AppMessage.Text(AppMessage.newId(), 0, 0, max))
        assertEquals(1400, reply.size)
        assertNotNull(receive(a, reply))
    }

    @Test fun un_message_rejoue_est_refuse() {
        val (a, b) = pair()
        val blob = send(a, AppMessage.Text(AppMessage.newId(), 1, 0, "une fois"))
        assertNotNull(receive(b, blob))
        try {
            receive(b, blob)
            fail("rejeu accepté")
        } catch (_: FfiException) {
        }
    }

    @Test fun messages_dans_le_desordre_acceptes() {
        val (a, b) = pair()
        val blobs = List(5) { send(a, AppMessage.Text(AppMessage.newId(), it.toLong(), 0, "n$it")) }
        val got = blobs.reversed().map { (receive(b, it) as AppMessage.Text).body }
        assertEquals(listOf("n4", "n3", "n2", "n1", "n0"), got)
    }

    @Test fun les_etats_survivent_a_la_serialisation() {
        val (a, b) = pair()
        val restoredA = Side(OlmAccount.fromPickle(a.account.pickle(key), key), OlmSession.fromPickle(a.session.pickle(key), key), a.keys)
        val restoredB = Side(OlmAccount.fromPickle(b.account.pickle(key), key), OlmSession.fromPickle(b.session.pickle(key), key), b.keys)
        assertEquals(a.account.identityKey().toList(), restoredA.account.identityKey().toList())
        val m = receive(restoredB, send(restoredA, AppMessage.Text(AppMessage.newId(), 1, 0, "après restauration"))) as AppMessage.Text
        assertEquals("après restauration", m.body)
        // Mauvaise clé de sérialisation : refusée.
        assertTrue(runCatching { OlmSession.fromPickle(a.session.pickle(key), Crypto.random(32)) }.isFailure)
    }

    @Test fun un_premier_message_d_une_autre_identite_est_refuse() {
        val accB = OlmAccount()
        accB.generateOneTimeKeys(1u)
        val otk = accB.oneTimeKeys().first()
        val eve = OlmAccount()
        val h = eve.createOutboundSession(accB.identityKey(), otk).encrypt(hello)
        // B attend l'identité d'Alice : la pré-clé d'Eve ne crée pas de session.
        assertTrue(runCatching { accB.createInboundSession(OlmAccount().identityKey(), h.body) }.isFailure)
    }
}
