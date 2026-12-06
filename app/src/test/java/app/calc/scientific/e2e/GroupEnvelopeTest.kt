// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GroupEnvelopeTest {

    private val gid = Crypto.random(16)
    private val secret = Crypto.random(32)

    @Test fun derivations_distinctes_et_stables() {
        val k = GroupEnvelope.keys(gid, secret)
        val again = GroupEnvelope.keys(gid, secret)
        assertArrayEquals(k.box, again.box)
        assertArrayEquals(k.envelope, again.envelope)
        assertFalse(k.box.contentEquals(k.envelope))
        assertFalse(k.box.contentEquals(GroupEnvelope.keys(gid, Crypto.random(32)).box))
        assertFalse(k.box.contentEquals(GroupEnvelope.keys(Crypto.random(16), secret).box))
        assertEquals(32, k.box.size)
    }

    @Test fun jeton_change_avec_la_boite() {
        val seed = Crypto.random(32)
        val t1 = GroupEnvelope.subscriberToken(seed, Crypto.random(32))
        val t2 = GroupEnvelope.subscriberToken(seed, Crypto.random(32))
        assertEquals(16, t1.size)
        assertFalse(t1.contentEquals(t2))
        val box = Crypto.random(32)
        assertArrayEquals(GroupEnvelope.subscriberToken(seed, box), GroupEnvelope.subscriberToken(seed, box))
    }

    @Test fun enveloppe_aller_retour_et_mauvaise_cle() {
        val k = GroupEnvelope.keys(gid, secret)
        val body = Crypto.random(300)
        val blob = GroupEnvelope.seal(k.envelope, GroupEnvelope.MSG, body)
        val (kind, got) = GroupEnvelope.open(k.envelope, blob)!!
        assertEquals(GroupEnvelope.MSG, kind)
        assertArrayEquals(body, got)
        assertNull(GroupEnvelope.open(GroupEnvelope.keys(gid, Crypto.random(32)).envelope, blob))
        // Une enveloppe de groupe n'est pas une enveloppe de contact (AAD distincte).
        assertNull(Envelope.open(k.envelope, blob))
    }

    @Test fun session_signee_verifiee() {
        val seed = Crypto.random(32)
        val key = Crypto.random(229)
        val content = GroupEnvelope.sessionContent(gid, 3, 2, key, seed)
        val r = GroupEnvelope.openSession(gid, 3, content) { if (it == 2) Crypto.ed25519Public(seed) else null }
        assertNotNull(r)
        assertEquals(2, r!!.rank)
        assertArrayEquals(key, r.sessionKey)
        val altered = content.copyOf().also { it[5] = (it[5].toInt() xor 1).toByte() }
        assertNull(GroupEnvelope.openSession(gid, 3, altered) { Crypto.ed25519Public(seed) })
    }

    @Test fun session_rejouee_dans_une_autre_generation_refusee() {
        val seed = Crypto.random(32)
        val content = GroupEnvelope.sessionContent(gid, 3, 2, Crypto.random(229), seed)
        assertNull(GroupEnvelope.openSession(gid, 4, content) { Crypto.ed25519Public(seed) })
        assertNull(GroupEnvelope.openSession(Crypto.random(16), 3, content) { Crypto.ed25519Public(seed) })
    }

    @Test fun session_signee_par_un_autre_rang_refusee() {
        val seed = Crypto.random(32)
        val other = Crypto.random(32)
        val content = GroupEnvelope.sessionContent(gid, 3, 2, Crypto.random(229), seed)
        // Le rang 2 est inscrit avec une autre clé : refusé. Rang inconnu : refusé.
        assertNull(GroupEnvelope.openSession(gid, 3, content) { Crypto.ed25519Public(other) })
        assertNull(GroupEnvelope.openSession(gid, 3, content) { null })
    }

    @Test fun msg_aller_retour() {
        val m = Crypto.random(500)
        val (rank, body) = GroupEnvelope.openMsg(GroupEnvelope.msgContent(7, m))!!
        assertEquals(7, rank)
        assertArrayEquals(m, body)
        assertNull(GroupEnvelope.openMsg(ByteArray(1)))
    }

    @Test fun taille_max_tient_dans_1400() {
        val text = AppMessage.encode(AppMessage.Text(AppMessage.newId(), 1, 0, "a".repeat(GroupEnvelope.MAX_TEXT_BYTES)))
        val megolm = 82 + 16 * ((text.size + 1 + 15) / 16)
        val blob = GroupEnvelope.seal(Crypto.random(32), GroupEnvelope.MSG, GroupEnvelope.msgContent(1, ByteArray(megolm)))
        assertEquals(1400, blob.size)
        assertEquals(AppMessage.MAX_TEXT_BYTES, GroupEnvelope.MAX_TEXT_BYTES)
    }

    @Test fun transfert_signe_par_l_administrateur() {
        val gid = Crypto.random(16)
        val admin = Crypto.random(32)
        val keys = mapOf(0 to Crypto.ed25519Public(admin), 1 to Crypto.ed25519Public(Crypto.random(32)))
        val content = GroupEnvelope.transferContent(gid, 4, signerRank = 0, newRank = 1, signingSeed = admin)
        assertEquals(0 to 1, GroupEnvelope.openTransfer(gid, 4, content) { keys[it] })
    }

    @Test fun transfert_falsifie_refuse() {
        val gid = Crypto.random(16)
        val admin = Crypto.random(32)
        val other = Crypto.random(32)
        val keys = mapOf(0 to Crypto.ed25519Public(admin), 1 to Crypto.ed25519Public(other))
        // Signé par un autre que le rang annoncé.
        assertNull(GroupEnvelope.openTransfer(gid, 4, GroupEnvelope.transferContent(gid, 4, 0, 1, other)) { keys[it] })
        // Nouveau rang modifié après signature.
        val ok = GroupEnvelope.transferContent(gid, 4, 0, 1, admin)
        assertNull(GroupEnvelope.openTransfer(gid, 4, ok.copyOf().also { it[1] = 2 }) { keys[it] })
        // Rejoué dans une autre génération.
        assertNull(GroupEnvelope.openTransfer(gid, 5, ok) { keys[it] })
    }
}
