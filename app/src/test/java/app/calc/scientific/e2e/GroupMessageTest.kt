// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupMessageTest {

    private val gid = Crypto.random(AppMessage.GROUP_ID_BYTES)
    private fun members(n: Int) = List(n) { GroupMemberKey(it, Crypto.random(32)) }

    private fun roundTrip(m: AppMessage): AppMessage {
        val bytes = AppMessage.encode(m)
        val back = AppMessage.decode(bytes)!!
        assertArrayEquals(bytes, AppMessage.encode(back))
        return back
    }

    @Test fun aller_retour_de_chaque_type() {
        val inv = roundTrip(AppMessage.GroupInvite(gid, "Équipe nord", 4)) as AppMessage.GroupInvite
        assertEquals("Équipe nord", inv.name)
        assertEquals(4, inv.memberCount)
        assertArrayEquals(gid, inv.groupId)
        val key = Crypto.random(32)
        assertArrayEquals(key, (roundTrip(AppMessage.GroupJoin(gid, key)) as AppMessage.GroupJoin).signingKey)
        assertArrayEquals(gid, (roundTrip(AppMessage.GroupDecline(gid)) as AppMessage.GroupDecline).groupId)
        val ms = members(3)
        val gen = roundTrip(AppMessage.GroupGen(gid, 7, Crypto.random(32), 3600, "Équipe nord", ms)) as AppMessage.GroupGen
        assertEquals(7, gen.generation)
        assertEquals(3600L, gen.ttlSeconds)
        assertEquals(ms.map { it.rank }, gen.members.map { it.rank })
        assertArrayEquals(ms[2].key, gen.members[2].key)
        assertArrayEquals(gid, (roundTrip(AppMessage.GroupRemoved(gid)) as AppMessage.GroupRemoved).groupId)
        assertArrayEquals(gid, (roundTrip(AppMessage.GroupDissolved(gid)) as AppMessage.GroupDissolved).groupId)
    }

    @Test fun generation_de_30_membres_tient_dans_un_message_olm() {
        val name = "a".repeat(AppMessage.GROUP_NAME_MAX_BYTES)
        val gen = AppMessage.GroupGen(gid, Int.MAX_VALUE, Crypto.random(32), 604_800, name, members(AppMessage.GROUP_MAX_MEMBERS))
        assertTrue(AppMessage.encode(gen).size <= Envelope.MAX_OLM_PLAIN)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nom_trop_long_refuse() {
        AppMessage.encode(AppMessage.GroupInvite(gid, "a".repeat(AppMessage.GROUP_NAME_MAX_BYTES + 1), 1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun trop_de_membres_refuse() {
        AppMessage.encode(AppMessage.GroupGen(gid, 1, Crypto.random(32), 0, "x", members(AppMessage.GROUP_MAX_MEMBERS + 1)))
    }

    @Test fun trame_tronquee_rend_null() {
        val bytes = AppMessage.encode(AppMessage.GroupGen(gid, 2, Crypto.random(32), 0, "Équipe", members(5)))
        for (n in 0 until bytes.size) assertNull("préfixe de $n octets", AppMessage.decode(bytes.copyOf(n)))
    }

    @Test fun type_inconnu_rend_null() {
        assertNull(AppMessage.decode(byteArrayOf(1, 9) + gid))
    }

    @Test fun groupe_complet_aller_retour() {
        val id = ByteArray(16) { it.toByte() }
        val m = AppMessage.decode(AppMessage.encode(AppMessage.GroupFull(id))) as AppMessage.GroupFull
        org.junit.Assert.assertArrayEquals(id, m.groupId)
    }

    @Test fun generation_porte_le_rang_de_l_administrateur() {
        val gen = roundTrip(AppMessage.GroupGen(gid, 3, Crypto.random(32), 0, "Équipe", members(4), adminRank = 2)) as AppMessage.GroupGen
        assertEquals(2, gen.adminRank)
        assertEquals(0, (roundTrip(AppMessage.GroupGen(gid, 3, Crypto.random(32), 0, "Équipe", members(4))) as AppMessage.GroupGen).adminRank)
    }

    @Test fun generation_de_30_membres_avec_rang_tient_dans_un_message_olm() {
        val name = "a".repeat(AppMessage.GROUP_NAME_MAX_BYTES)
        val gen = AppMessage.GroupGen(gid, Int.MAX_VALUE, Crypto.random(32), 604_800, name, members(AppMessage.GROUP_MAX_MEMBERS), adminRank = 29)
        assertTrue(AppMessage.encode(gen).size <= Envelope.MAX_OLM_PLAIN)
    }

    @Test fun offre_et_reponse_de_transfert() {
        assertArrayEquals(gid, (roundTrip(AppMessage.GroupTransferOffer(gid)) as AppMessage.GroupTransferOffer).groupId)
        val yes = roundTrip(AppMessage.GroupTransferAnswer(gid, accepted = true, reason = 0)) as AppMessage.GroupTransferAnswer
        assertTrue(yes.accepted)
        val no = roundTrip(AppMessage.GroupTransferAnswer(gid, accepted = false, reason = AppMessage.GroupTransferAnswer.NOT_CONTACT_OF_ALL)) as AppMessage.GroupTransferAnswer
        assertEquals(false, no.accepted)
        assertEquals(AppMessage.GroupTransferAnswer.NOT_CONTACT_OF_ALL, no.reason)
    }
}
