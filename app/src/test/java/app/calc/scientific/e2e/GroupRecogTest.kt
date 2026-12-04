// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupRecogTest {

    private val gid = Crypto.random(16)

    /** Deux contacts : la clé d'envoi de l'un est la clé de réception de l'autre. */
    private val ab = Crypto.random(32)
    private val ba = Crypto.random(32)

    @Test fun un_contact_reconnait_le_code_de_l_autre() {
        val publishedByA = GroupEnvelope.recogTag(ab, gid) // A publie avec sa clé d'envoi vers B
        val expectedByB = GroupEnvelope.recogTag(ab, gid)  // B calcule avec sa clé de réception (= celle de A)
        assertArrayEquals(publishedByA, expectedByB)
        assertEquals(GroupEnvelope.TAG_BYTES, publishedByA.size)
    }

    @Test fun les_codes_publies_par_deux_contacts_different() {
        // A publie pour B, B publie pour A : un tiers ne peut pas les rapprocher.
        assertFalse(GroupEnvelope.recogTag(ab, gid).contentEquals(GroupEnvelope.recogTag(ba, gid)))
    }

    @Test fun le_code_change_d_un_groupe_a_l_autre() {
        assertFalse(GroupEnvelope.recogTag(ab, gid).contentEquals(GroupEnvelope.recogTag(ab, Crypto.random(16))))
    }

    @Test fun recog_signe_complete_et_verifie() {
        val seed = Crypto.random(32)
        val mine = List(3) { GroupEnvelope.recogTag(Crypto.random(32), gid) }
        val content = GroupEnvelope.recogContent(gid, 2, 4, mine, seed)
        val (rank, tags) = GroupEnvelope.openRecog(gid, 2, content) { if (it == 4) Crypto.ed25519Public(seed) else null }!!
        assertEquals(4, rank)
        // Toujours 64 emplacements, quel que soit le nombre de contacts.
        assertEquals(GroupEnvelope.RECOG_SLOTS, tags.size)
        mine.forEach { t -> assertTrue(tags.any { it.contentEquals(t) }) }
    }

    @Test fun recog_au_dela_de_64_garde_les_premiers() {
        val seed = Crypto.random(32)
        val many = List(70) { GroupEnvelope.recogTag(Crypto.random(32), gid) }
        val (_, tags) = GroupEnvelope.openRecog(gid, 1, GroupEnvelope.recogContent(gid, 1, 1, many, seed)) { Crypto.ed25519Public(seed) }!!
        assertEquals(64, tags.size)
        many.take(64).forEach { t -> assertTrue(tags.any { it.contentEquals(t) }) }
    }

    @Test fun recog_falsifie_ou_d_une_autre_generation_refuse() {
        val seed = Crypto.random(32)
        val content = GroupEnvelope.recogContent(gid, 2, 4, emptyList(), seed)
        val altered = content.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertNull(GroupEnvelope.openRecog(gid, 2, altered) { Crypto.ed25519Public(seed) })
        assertNull(GroupEnvelope.openRecog(gid, 3, content) { Crypto.ed25519Public(seed) })
        assertNull(GroupEnvelope.openRecog(gid, 2, content) { Crypto.ed25519Public(Crypto.random(32)) })
    }

    @Test fun leave_signe_verifie() {
        val seed = Crypto.random(32)
        val content = GroupEnvelope.leaveContent(gid, 5, 3, seed)
        assertEquals(3, GroupEnvelope.openLeave(gid, 5, content) { Crypto.ed25519Public(seed) })
        assertNull(GroupEnvelope.openLeave(gid, 6, content) { Crypto.ed25519Public(seed) })
        // Un membre ne peut pas faire partir un autre : la signature est celle du rang annoncé.
        assertNull(GroupEnvelope.openLeave(gid, 5, content) { if (it == 3) Crypto.ed25519Public(Crypto.random(32)) else null })
        assertNotNull(GroupEnvelope.openLeave(gid, 5, content) { Crypto.ed25519Public(seed) })
    }
}
