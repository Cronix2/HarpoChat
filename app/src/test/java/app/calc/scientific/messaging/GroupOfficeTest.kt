// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.data.GROUP_ACTIVE
import app.calc.scientific.data.GROUP_DISSOLVED
import app.calc.scientific.data.GROUP_FULL
import app.calc.scientific.data.GROUP_LEFT
import app.calc.scientific.data.GROUP_PENDING
import app.calc.scientific.data.GROUP_REMOVED
import app.calc.scientific.data.GroupDao
import app.calc.scientific.data.GroupEntity
import app.calc.scientific.data.GroupInviteEntity
import app.calc.scientific.data.GroupMemberEntity
import app.calc.scientific.data.GroupSessionEntity
import app.calc.scientific.data.THREAD_CONTACT
import app.calc.scientific.data.THREAD_GROUP
import app.calc.scientific.data.ThreadDao
import app.calc.scientific.data.ThreadEntity
import app.calc.scientific.data.ThreadSummary
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.unhex
import app.calc.scientific.e2e.GroupMemberKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupOfficeTest {

    // ------------------------------------------------------------ téléphones simulés

    private class Phone(val name: String) {
        val groups = FakeGroupDao()
        val threads = FakeThreadDao()
        var now = 1_000_000L
        val office = GroupOffice(groups, threads) { now }
        /** Mon fil de contact -> (téléphone du contact, fil de moi chez lui). */
        val links = HashMap<String, Pair<Phone, String>>()
    }

    private fun link(a: Phone, b: Phone): Pair<String, String> {
        val tA = "t-${a.name}-${b.name}"
        val tB = "t-${b.name}-${a.name}"
        runBlocking {
            a.threads.insertIfAbsent(ThreadEntity(tA, b.name))
            b.threads.insertIfAbsent(ThreadEntity(tB, a.name))
        }
        a.links[tA] = b to tB
        b.links[tB] = a to tA
        return tA to tB
    }

    /** Achemine [out] envoyé par [from], par l'encodage réel, jusqu'à ce que plus rien ne parte. */
    private fun deliver(from: Phone, out: List<Outgoing>) {
        val queue = ArrayDeque(out.map { from to it })
        while (queue.isNotEmpty()) {
            val (sender, o) = queue.removeFirst()
            val (to, fromThread) = sender.links.getValue(o.threadId)
            val m = AppMessage.decode(AppMessage.encode(o.message))!!
            queue += runBlocking { to.office.onControl(fromThread, m) }.map { to to it }
        }
    }

    private val a = Phone("A")
    private val b = Phone("B")
    private val c = Phone("C")
    private val ab = link(a, b)
    private val ac = link(a, c)
    private val bc = link(b, c)

    private fun newGroup(vararg invitees: String): String = runBlocking {
        val (id, out) = a.office.create("Équipe nord", invitees.toList(), 0)
        deliver(a, out)
        id
    }

    private fun accept(p: Phone, groupId: String, fromThread: String) =
        deliver(p, runBlocking { p.office.accept(groupId, fromThread) })

    private fun active(p: Phone, id: String) = runBlocking { p.groups.members(id).filter { !it.left } }

    // ------------------------------------------------------------ parcours

    @Test fun parcours_complet() = runBlocking {
        val id = newGroup(ab.first, ac.first)
        assertEquals(THREAD_GROUP, a.threads.thread(id)!!.kind)
        assertNotNull(b.groups.invite(id, ab.second))
        accept(b, id, ab.second)
        assertEquals(GROUP_ACTIVE, b.groups.group(id)!!.state)
        assertEquals(2, active(b, id).size)
        accept(c, id, ac.second)
        for (p in listOf(a, b, c)) {
            assertEquals(listOf(0, 1, 2), active(p, id).map { it.rank })
            assertEquals("Équipe nord", p.threads.thread(id)!!.title)
        }
        assertEquals(2, b.groups.group(id)!!.generation)
        assertEquals(1, b.groups.group(id)!!.myRank)
        assertEquals(2, c.groups.group(id)!!.myRank)
        // Les deux membres partagent le secret courant de l'administrateur.
        assertArrayEquals(a.groups.group(id)!!.secret, b.groups.group(id)!!.secret)
        assertArrayEquals(a.groups.group(id)!!.secret, c.groups.group(id)!!.secret)
        // B connaît l'administrateur par son contact, pas C (rang 2) : B et C ne se reconnaissent pas en G1.
        assertEquals(ab.second, b.groups.members(id).first { it.rank == 0 }.contactThreadId)
        assertNull(b.groups.members(id).first { it.rank == 2 }.contactThreadId)
        // L'invitation acceptée disparaît des deux côtés.
        assertNull(b.groups.invite(id, ab.second))
        assertNull(a.groups.invite(id, ab.first))
    }

    @Test fun l_ancienne_generation_reste_surveillee_24_h() = runBlocking {
        val id = newGroup(ab.first, ac.first)
        accept(b, id, ab.second)
        val first = b.groups.group(id)!!.secret
        accept(c, id, ac.second)
        val g = b.groups.group(id)!!
        assertArrayEquals(first, g.prevSecret)
        assertEquals(b.now + 24 * 3600 * 1000L, g.prevUntil)
    }

    @Test fun exclusion() = runBlocking {
        val id = newGroup(ab.first, ac.first)
        accept(b, id, ab.second)
        accept(c, id, ac.second)
        val before = c.groups.group(id)!!.secret
        deliver(a, a.office.remove(id, 2))
        assertEquals(GROUP_REMOVED, c.groups.group(id)!!.state)
        assertEquals(listOf(0, 1), active(b, id).map { it.rank })
        assertTrue(b.groups.members(id).first { it.rank == 2 }.left)
        assertFalse(b.groups.group(id)!!.secret.contentEquals(before))
        assertArrayEquals(before, c.groups.group(id)!!.secret)
    }

    @Test fun un_membre_retire_peut_etre_reinvite() = runBlocking {
        val id = newGroup(ab.first)
        accept(b, id, ab.second)
        deliver(a, a.office.remove(id, 1))
        assertEquals(GROUP_REMOVED, b.groups.group(id)!!.state)
        deliver(a, a.office.invite(id, listOf(ab.first)))
        assertNotNull(b.groups.invite(id, ab.second))
        accept(b, id, ab.second)
        assertEquals(GROUP_ACTIVE, b.groups.group(id)!!.state)
        assertEquals(listOf(0, 2), active(b, id).map { it.rank })
        assertEquals(2, b.groups.group(id)!!.myRank)
    }

    @Test fun nouvelle_generation_oublie_la_session_sortante() = runBlocking {
        val id = newGroup(ab.first, ac.first)
        accept(b, id, ab.second)
        a.groups.saveOutbound(id, byteArrayOf(1), 5, 10L)
        b.groups.saveOutbound(id, byteArrayOf(2), 7, 11L)
        assertEquals(7, b.groups.group(id)!!.outboundCount)
        accept(c, id, ac.second)
        for (p in listOf(a, b)) {
            val g = p.groups.group(id)!!
            assertNull(g.outboundSession)
            assertEquals(0, g.outboundCount)
            assertNull(g.outboundAt)
        }
    }

    @Test fun depart_volontaire() = runBlocking {
        val id = newGroup(ab.first, ac.first)
        accept(b, id, ab.second)
        accept(c, id, ac.second)
        b.office.leave(id)
        assertEquals(GROUP_LEFT, b.groups.group(id)!!.state)
        // Le LEAVE de B arrive par la boîte : C le marque parti, A crée une génération sans lui.
        assertTrue(c.office.onMemberLeft(id, 1).isEmpty())
        assertTrue(c.groups.members(id).first { it.rank == 1 }.left)
        deliver(a, a.office.onMemberLeft(id, 1))
        assertEquals(listOf(0, 2), active(c, id).map { it.rank })
        assertEquals(3, c.groups.group(id)!!.generation)
        // B, parti, n'applique plus rien.
        assertEquals(2, b.groups.group(id)!!.generation)
        // L'administrateur ne peut pas « partir » sans dissoudre, ni faire partir un membre absent.
        a.office.leave(id)
        assertEquals(GROUP_ACTIVE, a.groups.group(id)!!.state)
        assertTrue(a.office.onMemberLeft(id, 0).isEmpty())
    }

    @Test fun un_membre_parti_peut_etre_reinvite() = runBlocking {
        val id = newGroup(ab.first)
        accept(b, id, ab.second)
        b.office.leave(id)
        deliver(a, a.office.onMemberLeft(id, 1))
        deliver(a, a.office.invite(id, listOf(ab.first)))
        assertNotNull(b.groups.invite(id, ab.second))
        accept(b, id, ab.second)
        assertEquals(GROUP_ACTIVE, b.groups.group(id)!!.state)
    }

    @Test fun renommer_et_duree_par_l_administrateur() = runBlocking {
        val id = newGroup(ab.first)
        accept(b, id, ab.second)
        deliver(a, a.office.rename(id, "Équipe est"))
        assertEquals("Équipe est", b.threads.thread(id)!!.title)
        assertEquals("Équipe est", a.threads.thread(id)!!.title)
        deliver(a, a.office.setTtl(id, 3600))
        assertEquals(3600L, b.threads.thread(id)!!.ephemeralSeconds)
        // Un membre ne peut ni renommer ni changer la durée.
        assertTrue(b.office.rename(id, "Pirate").isEmpty())
        assertTrue(b.office.setTtl(id, 60).isEmpty())
        assertEquals("Équipe est", b.threads.thread(id)!!.title)
        // Nom trop long : refusé sans rien envoyer.
        assertTrue(a.office.rename(id, "a".repeat(AppMessage.GROUP_NAME_MAX_BYTES + 1)).isEmpty())
    }

    @Test fun dissolution() = runBlocking {
        val id = newGroup(ab.first)
        accept(b, id, ab.second)
        deliver(a, a.office.dissolve(id))
        assertEquals(GROUP_DISSOLVED, a.groups.group(id)!!.state)
        assertEquals(GROUP_DISSOLVED, b.groups.group(id)!!.state)
        // Une génération arrivée après coup ne ranime pas le groupe.
        val late = AppMessage.GroupGen(id.unhex(), 99, Crypto.random(32), 0, "x", listOf(GroupMemberKey(1, memberKey(b, id))))
        assertTrue(b.office.onControl(ab.second, late).isEmpty())
        assertEquals(GROUP_DISSOLVED, b.groups.group(id)!!.state)
        assertTrue(a.office.invite(id, listOf(ac.first)).isEmpty())
    }

    @Test fun decline() = runBlocking {
        val id = newGroup(ab.first)
        deliver(b, b.office.decline(id, ab.second))
        assertNull(b.groups.invite(id, ab.second))
        assertNull(a.groups.invite(id, ab.first))
        assertNull(b.groups.group(id))
    }

    @Test fun renommer_pour_moi() = runBlocking {
        val id = newGroup(ab.first, ac.first)
        accept(b, id, ab.second)
        accept(c, id, ac.second)
        b.office.setLocalName(id, 2, "Le gars du jeudi")
        assertEquals("Le gars du jeudi", b.groups.members(id).first { it.rank == 2 }.localName)
        assertNull(a.groups.members(id).first { it.rank == 2 }.localName)
    }

    // ------------------------------------------------------------ Review Focus

    @Test fun ancienne_generation_ignoree() = runBlocking {
        val id = newGroup(ab.first, ac.first)
        accept(b, id, ab.second)
        val gen1 = b.groups.group(id)!!
        accept(c, id, ac.second)
        val replay = AppMessage.GroupGen(id.unhex(), gen1.generation, gen1.secret, 0, "Ancien", listOf(GroupMemberKey(0, memberKey(a, id)), GroupMemberKey(1, memberKey(b, id))))
        assertTrue(b.office.onControl(ab.second, replay).isEmpty())
        assertEquals(2, b.groups.group(id)!!.generation)
        assertEquals(3, active(b, id).size)
        assertEquals("Équipe nord", b.threads.thread(id)!!.title)
    }

    @Test fun generation_sans_moi_ignoree() = runBlocking {
        val id = newGroup(ab.first)
        accept(b, id, ab.second)
        val g = b.groups.group(id)!!
        val other = AppMessage.GroupGen(id.unhex(), g.generation + 1, Crypto.random(32), 0, "x", listOf(GroupMemberKey(0, memberKey(a, id))))
        b.office.onControl(ab.second, other)
        assertEquals(g.generation, b.groups.group(id)!!.generation)
        assertArrayEquals(g.secret, b.groups.group(id)!!.secret)
        // Une génération venue d'un autre fil que celui de l'administrateur est ignorée aussi.
        val fromC = AppMessage.GroupGen(id.unhex(), g.generation + 1, Crypto.random(32), 0, "x", listOf(GroupMemberKey(1, memberKey(b, id))))
        b.office.onControl(bc.first, fromC)
        assertEquals(g.generation, b.groups.group(id)!!.generation)
    }

    @Test fun join_sans_invitation_ignore() = runBlocking {
        val id = newGroup(ab.first)
        val out = a.office.onControl(ac.first, AppMessage.GroupJoin(id.unhex(), Crypto.random(32)))
        assertTrue(out.isEmpty())
        assertEquals(1, active(a, id).size)
    }

    @Test fun trente_membres_au_plus() = runBlocking {
        val phones = List(31) { Phone("P$it") }
        val links = phones.map { link(a, it) }
        val (id, out) = a.office.create("Grand", links.map { it.first }, 0)
        // 29 invitations seulement : avec l'administrateur, 30.
        assertEquals(29, out.size)
        deliver(a, out)
        phones.take(29).forEachIndexed { i, p -> accept(p, id, links[i].second) }
        assertEquals(30, active(a, id).size)
        assertTrue(a.office.invite(id, listOf(links[30].first)).isEmpty())
    }

    @Test fun groupe_plein_l_invite_est_prevenu() = runBlocking {
        val phones = List(30) { Phone("P$it") }
        val links = phones.map { link(a, it) }
        val (id, out) = a.office.create("Grand", links.take(29).map { it.first }, 0)
        deliver(a, out)
        // Une trentième invitation partie avant que le groupe se remplisse (simulée).
        a.groups.insertInvite(GroupInviteEntity(id, links[29].first, outgoing = true, name = "Grand", memberCount = 1, at = 0))
        phones[29].groups.insertInvite(GroupInviteEntity(id, links[29].second, outgoing = false, name = "Grand", memberCount = 1, at = 0))
        phones.take(29).forEachIndexed { i, p -> accept(p, id, links[i].second) }
        assertEquals(30, active(a, id).size)
        accept(phones[29], id, links[29].second)
        // Au lieu de rester « en attente » pour toujours, l'invité apprend que le groupe est complet.
        assertEquals(GROUP_FULL, phones[29].groups.group(id)!!.state)
        assertEquals(30, active(a, id).size)
        // Plus tard, il peut être réinvité.
        assertNotNull(phones[29].office.onControl(links[29].second, AppMessage.GroupInvite(id.unhex(), "Grand", 30)).let { phones[29].groups.invite(id, links[29].second) })
    }

    @Test fun groupe_complet_seulement_de_l_administrateur() = runBlocking {
        val id = newGroup(ab.first)
        accept(b, id, ab.second)
        // C n'est pas l'administrateur : son message « complet » est ignoré.
        c.office.onControl(bc.second, AppMessage.GroupFull(id.unhex())).let { }
        b.office.onControl(bc.first, AppMessage.GroupFull(id.unhex()))
        assertEquals(GROUP_ACTIVE, b.groups.group(id)!!.state)
    }

    @Test fun invitation_en_double_ignoree() = runBlocking {
        val id = newGroup(ab.first)
        accept(b, id, ab.second)
        val again = b.office.onControl(ab.second, AppMessage.GroupInvite(id.unhex(), "Équipe nord", 2))
        assertTrue(again.isEmpty())
        assertNull(b.groups.invite(id, ab.second))
        // Et l'administrateur ne réinvite pas un membre.
        assertTrue(a.office.invite(id, listOf(ab.first)).isEmpty())
    }

    // ------------------------------------------------------------ outils

    private fun memberKey(p: Phone, id: String): ByteArray =
        runBlocking { Crypto.ed25519Public(p.groups.group(id)!!.signingSeed) }

    private fun String.unhex(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    class FakeGroupDao : GroupDao {
        val g = HashMap<String, GroupEntity>()
        val m = LinkedHashMap<Pair<String, Int>, GroupMemberEntity>()
        val inv = LinkedHashMap<Pair<String, String>, GroupInviteEntity>()
        override suspend fun group(id: String) = g[id]
        override fun groupFlow(id: String): Flow<GroupEntity?> = MutableStateFlow(g[id])
        override fun activeGroupsFlow(): Flow<List<GroupEntity>> = MutableStateFlow(g.values.filter { it.state == GROUP_ACTIVE })
        override fun allGroupsFlow(): Flow<List<GroupEntity>> = MutableStateFlow(g.values.toList())
        override fun allMembersFlow(): Flow<List<GroupMemberEntity>> = MutableStateFlow(m.values.toList())
        override suspend fun upsertGroup(g: GroupEntity) { this.g[g.id] = g }
        override suspend fun members(groupId: String) = m.values.filter { it.groupId == groupId }.sortedBy { it.rank }
        override fun membersFlow(groupId: String): Flow<List<GroupMemberEntity>> = MutableStateFlow(Unit).map { members(groupId) }
        override suspend fun upsertMember(m: GroupMemberEntity) { this.m[m.groupId to m.rank] = m }
        override suspend fun setLocalName(groupId: String, rank: Int, name: String?) {
            m[groupId to rank]?.let { x -> m[groupId to rank] = GroupMemberEntity(x.groupId, x.rank, x.signingKey, x.contactThreadId, name, x.left) }
        }
        override suspend fun markLeft(groupId: String, rank: Int) {
            m[groupId to rank]?.let { x -> m[groupId to rank] = GroupMemberEntity(x.groupId, x.rank, x.signingKey, x.contactThreadId, x.localName, true) }
        }
        override suspend fun insertInvite(i: GroupInviteEntity) { inv[i.groupId to i.threadId] = i }
        override suspend fun invite(groupId: String, threadId: String) = inv[groupId to threadId]
        override fun incomingInvitesFlow(threadId: String): Flow<List<GroupInviteEntity>> =
            MutableStateFlow(inv.values.filter { it.threadId == threadId && !it.outgoing })
        override fun outgoingInvitesFlow(groupId: String): Flow<List<GroupInviteEntity>> =
            MutableStateFlow(inv.values.filter { it.groupId == groupId && it.outgoing })
        override suspend fun outgoingInvites(groupId: String) = inv.values.filter { it.groupId == groupId && it.outgoing }
        override suspend fun deleteInvite(groupId: String, threadId: String) { inv.remove(groupId to threadId) }
        override suspend fun deleteInvitesOf(groupId: String) { inv.keys.removeAll { it.first == groupId } }
        override suspend fun deleteInvitesWith(threadId: String) { inv.keys.removeAll { it.second == threadId } }
        override suspend fun forgetContact(threadId: String) { m.entries.filter { it.value.contactThreadId == threadId }.forEach { (k, v) -> m[k] = GroupMemberEntity(v.groupId, v.rank, v.signingKey, null, v.localName, v.left) } }
        val sess = LinkedHashMap<Pair<String, String>, GroupSessionEntity>()
        override suspend fun sessions(groupId: String, rank: Int) = sess.values.filter { it.groupId == groupId && it.rank == rank }.sortedByDescending { it.at }
        override suspend fun upsertSession(s: GroupSessionEntity) { sess[s.groupId to s.sessionId] = s }
        override suspend fun saveOutbound(groupId: String, pickle: ByteArray?, count: Int, at: Long?) {
            g[groupId]?.let { x ->
                g[groupId] = GroupEntity(x.id, x.isAdmin, x.adminThreadId, x.myRank, x.signingSeed, x.generation, x.secret, x.prevSecret, x.prevUntil, x.nextRank, x.state, x.createdAt, pickle, count, at)
            }
        }
    }

    class FakeThreadDao : ThreadDao {
        val t = HashMap<String, ThreadEntity>()
        override fun summariesFlow(): Flow<List<ThreadSummary>> = MutableStateFlow(emptyList())
        override fun threadFlow(id: String): Flow<ThreadEntity?> = MutableStateFlow(t[id])
        override suspend fun insertIfAbsent(thread: ThreadEntity) { t.putIfAbsent(thread.id, thread) }
        override suspend fun rename(id: String, title: String) { t[id]?.let { t[id] = it.copy(title = title) } }
        override suspend fun setEphemeral(id: String, seconds: Long) { t[id]?.let { t[id] = it.copy(ephemeralSeconds = seconds) } }
        override suspend fun setVerified(id: String, verified: Boolean) { t[id]?.let { t[id] = it.copy(verified = verified) } }
        override suspend fun ephemeralSeconds(id: String) = t[id]?.ephemeralSeconds
        override fun legacyFlow(id: String): Flow<Boolean> = MutableStateFlow(false)
        override suspend fun delete(id: String) { t.remove(id) }
        override suspend fun thread(id: String) = t[id]
        override suspend fun setKind(id: String, kind: Int) { t[id]?.let { t[id] = it.copy(kind = kind) } }
        override fun olmContactsFlow(): Flow<List<ThreadEntity>> = MutableStateFlow(t.values.filter { it.kind == THREAD_CONTACT })
    }

    init {
        assertEquals(THREAD_CONTACT, ThreadEntity("x", "y").kind)
        assertEquals(1, GROUP_PENDING)
    }
}
