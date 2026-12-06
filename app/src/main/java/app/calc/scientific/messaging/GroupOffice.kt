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
import app.calc.scientific.data.THREAD_GROUP
import app.calc.scientific.data.ThreadDao
import app.calc.scientific.data.ThreadEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.GroupMemberKey
import app.calc.scientific.e2e.hex
import app.calc.scientific.e2e.unhex

/** Message de contrôle à chiffrer pour le contact [threadId] et à mettre en file. */
class Outgoing(val threadId: String, val message: AppMessage)

/**
 * Appartenance aux groupes (note 2026-11-29-groups-design.md) : invitations, entrées, générations,
 * exclusions et dissolution. N'envoie rien lui-même : chaque opération rend les messages de
 * contrôle à envoyer, que [PostOffice] chiffre et met en file dans la même transaction.
 *
 * Règles de confiance :
 * - côté membre, seul le fil de contact de l'administrateur peut modifier le groupe ;
 * - côté administrateur, seul un contact invité peut entrer ;
 * - une génération n'est appliquée que si elle est plus récente et me compte parmi les membres.
 */
class GroupOffice(
    private val groups: GroupDao,
    private val threads: ThreadDao,
    private val clock: () -> Long = System::currentTimeMillis
) {
    // ---------------------------------------------------------------- administrateur

    /** Crée un groupe dont je suis l'administrateur, et invite [invitees] (fils de contact). */
    suspend fun create(name: String, invitees: List<String>, ttlSeconds: Long): Pair<String, List<Outgoing>> {
        val now = clock()
        val id = Crypto.random(AppMessage.GROUP_ID_BYTES).hex()
        val seed = Crypto.random(32)
        groups.upsertGroup(
            GroupEntity(id, isAdmin = true, adminThreadId = null, myRank = 0, signingSeed = seed, generation = 0,
                secret = Crypto.random(32), prevSecret = null, prevUntil = null, nextRank = 1, state = GROUP_ACTIVE, createdAt = now)
        )
        groups.upsertMember(GroupMemberEntity(id, 0, Crypto.ed25519Public(seed), null, null, false))
        threads.insertIfAbsent(ThreadEntity(id = id, title = name, createdAt = now, ephemeralSeconds = ttlSeconds, kind = THREAD_GROUP))
        return id to invite(id, invitees)
    }

    /** Invite des contacts, sans jamais dépasser [AppMessage.GROUP_MAX_MEMBERS] avec les invitations en cours. */
    suspend fun invite(groupId: String, invitees: List<String>): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { it.isAdmin && it.state == GROUP_ACTIVE } ?: return emptyList()
        val members = groups.members(groupId).filter { !it.left }
        val pending = groups.outgoingInvites(groupId)
        val taken = members.mapNotNull { it.contactThreadId }.toSet() + pending.map { it.threadId }
        val room = AppMessage.GROUP_MAX_MEMBERS - members.size - pending.size
        val name = threads.thread(groupId)?.title.orEmpty()
        return invitees.distinct().filter { it !in taken }.take(maxOf(0, room)).map { t ->
            groups.insertInvite(GroupInviteEntity(groupId, t, outgoing = true, name = name, memberCount = members.size, at = clock()))
            Outgoing(t, AppMessage.GroupInvite(g.id.unhex(), name, members.size))
        }
    }

    /** Retire le membre [rank] : il est prévenu, et les autres passent à une nouvelle génération. */
    suspend fun remove(groupId: String, rank: Int): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { it.isAdmin && it.state == GROUP_ACTIVE } ?: return emptyList()
        val m = groups.members(groupId).firstOrNull { it.rank == rank && !it.left && rank != g.myRank } ?: return emptyList()
        groups.markLeft(groupId, rank)
        val bye = m.contactThreadId?.let { listOf(Outgoing(it, AppMessage.GroupRemoved(g.id.unhex()))) }.orEmpty()
        return bye + newGeneration(g)
    }

    /** Dissout le groupe : chaque membre est prévenu, les invitations en cours sont oubliées. */
    suspend fun dissolve(groupId: String): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { it.isAdmin && it.state == GROUP_ACTIVE } ?: return emptyList()
        groups.upsertGroup(g.copy(state = GROUP_DISSOLVED))
        groups.deleteInvitesOf(groupId)
        return groups.members(groupId).filter { !it.left && it.rank != g.myRank }.mapNotNull { m ->
            m.contactThreadId?.let { Outgoing(it, AppMessage.GroupDissolved(g.id.unhex())) }
        }
    }

    /** Renomme le groupe : nouvelle génération, qui porte le nom. Nom vide ou trop long : rien. */
    suspend fun rename(groupId: String, name: String): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { it.isAdmin && it.state == GROUP_ACTIVE } ?: return emptyList()
        val n = name.trim()
        if (n.isEmpty() || n.toByteArray(Charsets.UTF_8).size > AppMessage.GROUP_NAME_MAX_BYTES) return emptyList()
        threads.rename(groupId, n)
        return newGeneration(g)
    }

    /** Durée de vie des messages du groupe, réglée par l'administrateur : nouvelle génération. */
    suspend fun setTtl(groupId: String, seconds: Long): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { it.isAdmin && it.state == GROUP_ACTIVE } ?: return emptyList()
        threads.setEphemeral(groupId, seconds)
        return newGeneration(g)
    }

    /**
     * Un membre a publié son départ dans la boîte. Chacun le marque parti ; l'administrateur crée
     * en plus une génération sans lui (il ne lira pas la suite).
     */
    suspend fun onMemberLeft(groupId: String, rank: Int): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { it.state == GROUP_ACTIVE } ?: return emptyList()
        if (rank == g.adminRank || rank == g.myRank) return emptyList()
        groups.members(groupId).firstOrNull { it.rank == rank && !it.left } ?: return emptyList()
        groups.markLeft(groupId, rank)
        return if (g.isAdmin) newGeneration(g) else emptyList()
    }

    // ---------------------------------------------------------------- invité

    /**
     * Je quitte le groupe (membre seulement : l'administrateur dissout). Mon départ signé part dans
     * la boîte, publié par [GroupMail] ; ici, le groupe cesse d'être surveillé.
     */
    suspend fun leave(groupId: String) {
        val g = groups.group(groupId)?.takeIf { !it.isAdmin && it.state == GROUP_ACTIVE } ?: return
        groups.upsertGroup(g.copy(state = GROUP_LEFT))
    }

    /** Accepte l'invitation reçue de [fromThreadId] : je crée ma clé de signature et je réponds. */
    suspend fun accept(groupId: String, fromThreadId: String): List<Outgoing> {
        val inv = groups.invite(groupId, fromThreadId)?.takeIf { !it.outgoing } ?: return emptyList()
        groups.deleteInvite(groupId, fromThreadId)
        // Seul un ancien membre retiré repart de zéro (nouvelle clé de signature, nouveau rang).
        if (groups.group(groupId)?.let { !it.canRejoin() } == true) return emptyList()
        val seed = Crypto.random(32)
        groups.upsertGroup(
            GroupEntity(groupId, isAdmin = false, adminThreadId = fromThreadId, myRank = -1, signingSeed = seed, generation = -1,
                secret = ByteArray(0), prevSecret = null, prevUntil = null, nextRank = 0, state = GROUP_PENDING, createdAt = clock())
        )
        threads.insertIfAbsent(ThreadEntity(id = groupId, title = inv.name, createdAt = clock(), kind = THREAD_GROUP))
        return listOf(Outgoing(fromThreadId, AppMessage.GroupJoin(groupId.unhex(), Crypto.ed25519Public(seed))))
    }

    suspend fun decline(groupId: String, fromThreadId: String): List<Outgoing> {
        groups.invite(groupId, fromThreadId)?.takeIf { !it.outgoing } ?: return emptyList()
        groups.deleteInvite(groupId, fromThreadId)
        return listOf(Outgoing(fromThreadId, AppMessage.GroupDecline(groupId.unhex())))
    }

    /** Surnom d'un membre, sur mon téléphone seulement (null : retour au nom par défaut). */
    suspend fun setLocalName(groupId: String, rank: Int, name: String?) =
        groups.setLocalName(groupId, rank, name?.trim()?.takeIf { it.isNotEmpty() })

    // ---------------------------------------------------------------- réception

    fun isGroupControl(m: AppMessage): Boolean = when (m) {
        is AppMessage.GroupInvite, is AppMessage.GroupJoin, is AppMessage.GroupDecline, is AppMessage.GroupFull,
        is AppMessage.GroupTransferOffer, is AppMessage.GroupTransferAnswer,
        is AppMessage.GroupGen, is AppMessage.GroupRemoved, is AppMessage.GroupDissolved -> true
        else -> false
    }

    /** Message de contrôle reçu du contact [fromThreadId]. Rend ce qu'il faut envoyer en retour. */
    suspend fun onControl(fromThreadId: String, m: AppMessage): List<Outgoing> = when (m) {
        is AppMessage.GroupInvite -> { onInvite(fromThreadId, m); emptyList() }
        is AppMessage.GroupJoin -> onJoin(fromThreadId, m)
        is AppMessage.GroupDecline -> { groups.deleteInvite(m.groupId.hex(), fromThreadId); emptyList() }
        is AppMessage.GroupGen -> { onGen(fromThreadId, m); emptyList() }
        is AppMessage.GroupRemoved -> { endFromAdmin(fromThreadId, m.groupId, GROUP_REMOVED); emptyList() }
        is AppMessage.GroupDissolved -> { endFromAdmin(fromThreadId, m.groupId, GROUP_DISSOLVED); emptyList() }
        is AppMessage.GroupFull -> { endFromAdmin(fromThreadId, m.groupId, GROUP_FULL); emptyList() }
        is AppMessage.GroupTransferOffer -> { onTransferOffer(fromThreadId, m); emptyList() }
        is AppMessage.GroupTransferAnswer -> { onTransferAnswer(fromThreadId, m); emptyList() }
        else -> emptyList()
    }

    private suspend fun onInvite(from: String, m: AppMessage.GroupInvite) {
        val id = m.groupId.hex()
        // Déjà membre, en attente ou groupe dissous : pas de doublon. Un membre retiré peut être réinvité.
        if (groups.group(id)?.let { !it.canRejoin() } == true) return
        groups.insertInvite(GroupInviteEntity(id, from, outgoing = false, name = m.name, memberCount = m.memberCount, at = clock()))
    }

    private suspend fun onJoin(from: String, m: AppMessage.GroupJoin): List<Outgoing> {
        val id = m.groupId.hex()
        val g = groups.group(id) ?: return emptyList()
        groups.invite(id, from)?.takeIf { it.outgoing } ?: return emptyList()
        groups.deleteInvite(id, from)
        // Invitation devenue caduque (rôle transféré entre-temps) : l'invité devra être réinvité.
        if (!g.isAdmin || g.state != GROUP_ACTIVE) return listOf(Outgoing(from, AppMessage.GroupFull(m.groupId)))
        val active = groups.members(id).filter { !it.left }
        // Plein entre-temps : l'invité est prévenu au lieu de rester « en attente » pour toujours.
        if (active.size >= AppMessage.GROUP_MAX_MEMBERS || g.nextRank > MAX_RANK) return listOf(Outgoing(from, AppMessage.GroupFull(m.groupId)))
        if (active.any { it.signingKey.contentEquals(m.signingKey) }) return emptyList()
        groups.upsertMember(GroupMemberEntity(id, g.nextRank, m.signingKey, from, null, false))
        return newGeneration(g.copy(nextRank = g.nextRank + 1))
    }

    private suspend fun onGen(from: String, m: AppMessage.GroupGen) {
        val id = m.groupId.hex()
        val g = groups.group(id) ?: return
        if (g.isAdmin) return
        if (from != g.adminThreadId) {
            // Peut-être le nouvel administrateur, dont le transfert signé n'est pas encore arrivé par la boîte.
            synchronized(stashed) { stashed[id] = from to m }
            return
        }
        if (g.state == GROUP_REMOVED || g.state == GROUP_DISSOLVED || g.state == GROUP_LEFT) return
        if (m.generation <= g.generation) return
        val myKey = Crypto.ed25519Public(g.signingSeed)
        val me = m.members.firstOrNull { it.key.contentEquals(myKey) } ?: return
        val known = groups.members(id).associateBy { it.rank }
        for (k in m.members) {
            val old = known[k.rank]
            val contact = if (k.rank == m.adminRank) g.adminThreadId else old?.contactThreadId
            groups.upsertMember(GroupMemberEntity(id, k.rank, k.key, contact, old?.localName, false))
        }
        val listed = m.members.map { it.rank }.toSet()
        known.keys.filter { it !in listed }.forEach { groups.markLeft(id, it) }
        threads.rename(id, m.name)
        threads.setEphemeral(id, m.ttlSeconds)
        val hadSecret = g.generation >= 0 && g.secret.isNotEmpty()
        groups.upsertGroup(
            g.copy(
                myRank = me.rank, generation = m.generation, secret = m.secret,
                prevSecret = if (hadSecret) g.secret else g.prevSecret,
                prevUntil = if (hadSecret) clock() + PREVIOUS_WATCH_MS else g.prevUntil,
                state = GROUP_ACTIVE, adminRank = m.adminRank
            )
        )
    }

    private suspend fun endFromAdmin(from: String, groupId: ByteArray, state: Int) {
        val g = groups.group(groupId.hex()) ?: return
        if (g.isAdmin || from != g.adminThreadId || g.state == GROUP_DISSOLVED || g.state == GROUP_LEFT) return
        groups.upsertGroup(g.copy(state = state))
    }

    // ---------------------------------------------------------------- transfert du rôle

    /** Transferts acceptés : le blob signé `TRANSFER` est à publier dans la boîte du groupe (par [PostOffice]). */
    private val transfers = ArrayDeque<Pair<String, Int>>()
    /** Dernier refus reçu par groupe (motif de [AppMessage.GroupTransferAnswer]), pour l'affichage. */
    private val refusals = HashMap<String, Int>()
    /** Génération reçue d'un fil qui n'est pas (encore) celui de l'administrateur. */
    private val stashed = HashMap<String, Pair<String, AppMessage.GroupGen>>()

    fun takeTransfers(): List<Pair<String, Int>> = synchronized(transfers) { transfers.toList().also { transfers.clear() } }

    fun lastRefusal(groupId: String): Int? = synchronized(refusals) { refusals[groupId] }

    /** Administrateur : propose le rôle au membre [rank], qui doit être un de mes contacts. */
    suspend fun offerTransfer(groupId: String, rank: Int): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { it.isAdmin && it.state == GROUP_ACTIVE } ?: return emptyList()
        if (rank == g.myRank) return emptyList()
        val m = groups.members(groupId).firstOrNull { it.rank == rank && !it.left && it.contactThreadId != null } ?: return emptyList()
        groups.upsertGroup(g.copy(transferOffer = rank))
        synchronized(refusals) { refusals.remove(groupId) }
        return listOf(Outgoing(m.contactThreadId!!, AppMessage.GroupTransferOffer(g.id.unhex())))
    }

    /** Membre : une offre du rôle m'attend. */
    suspend fun transferOffered(groupId: String): Boolean =
        groups.group(groupId)?.let { !it.isAdmin && it.state == GROUP_ACTIVE && it.transferOffer >= 0 } == true

    /** Je connais tous les autres membres actifs : je pourrais leur envoyer les générations. */
    suspend fun canTakeOver(groupId: String): Boolean {
        val g = groups.group(groupId) ?: return false
        return groups.members(groupId).filter { !it.left && it.rank != g.myRank }.all { it.contactThreadId != null }
    }

    /** Membre : réponse à l'offre. Acceptée seulement si je connais tous les membres. */
    suspend fun answerTransfer(groupId: String, accept: Boolean): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { !it.isAdmin && it.state == GROUP_ACTIVE && it.transferOffer >= 0 } ?: return emptyList()
        val admin = g.adminThreadId ?: return emptyList()
        val ok = accept && canTakeOver(groupId)
        val reason = when {
            ok -> 0
            !accept -> AppMessage.GroupTransferAnswer.DECLINED
            else -> AppMessage.GroupTransferAnswer.NOT_CONTACT_OF_ALL
        }
        groups.upsertGroup(g.copy(transferOffer = -1))
        return listOf(Outgoing(admin, AppMessage.GroupTransferAnswer(g.id.unhex(), ok, reason)))
    }

    private suspend fun onTransferOffer(from: String, m: AppMessage.GroupTransferOffer) {
        val g = groups.group(m.groupId.hex()) ?: return
        if (g.isAdmin || g.state != GROUP_ACTIVE || from != g.adminThreadId) return
        groups.upsertGroup(g.copy(transferOffer = g.adminRank))
    }

    /** Administrateur : acceptée, je cède le rôle (le transfert signé reste à publier) ; refusée, l'offre tombe. */
    private suspend fun onTransferAnswer(from: String, m: AppMessage.GroupTransferAnswer) {
        val id = m.groupId.hex()
        val g = groups.group(id)?.takeIf { it.isAdmin && it.state == GROUP_ACTIVE && it.transferOffer >= 0 } ?: return
        val target = groups.members(id).firstOrNull { it.rank == g.transferOffer && !it.left } ?: return
        if (target.contactThreadId != from) return
        if (!m.accepted) {
            groups.upsertGroup(g.copy(transferOffer = -1))
            synchronized(refusals) { refusals[id] = m.reason }
            return
        }
        groups.upsertGroup(g.copy(isAdmin = false, adminThreadId = from, adminRank = target.rank, transferOffer = -1))
        synchronized(transfers) { transfers.addLast(id to target.rank) }
    }

    /**
     * Transfert signé par l'administrateur [signer], lu dans la boîte. Le nouvel administrateur
     * prend le rôle et crée une génération ; les autres suivent le nouveau fil d'administration.
     */
    suspend fun onTransferred(groupId: String, signer: Int, newRank: Int): List<Outgoing> {
        val g = groups.group(groupId)?.takeIf { it.state == GROUP_ACTIVE } ?: return emptyList()
        if (g.adminRank != signer || g.isAdmin) return emptyList()
        val members = groups.members(groupId)
        val target = members.firstOrNull { it.rank == newRank && !it.left } ?: return emptyList()
        if (newRank == g.myRank) {
            val next = g.copy(
                isAdmin = true, adminThreadId = null, adminRank = g.myRank, transferOffer = -1,
                nextRank = maxOf(g.nextRank, (members.maxOfOrNull { it.rank } ?: 0) + 1)
            )
            groups.upsertGroup(next)
            return newGeneration(next)
        }
        groups.upsertGroup(g.copy(adminRank = newRank, adminThreadId = target.contactThreadId, transferOffer = -1))
        // Génération du nouvel administrateur arrivée avant ce transfert : appliquée maintenant.
        val early = synchronized(stashed) { stashed.remove(groupId) }
        if (early != null && early.first == target.contactThreadId) onGen(early.first, early.second)
        return emptyList()
    }

    // ---------------------------------------------------------------- générations

    /** Nouveau secret et liste à jour, envoyés à chaque membre actif sauf moi. */
    private suspend fun newGeneration(g: GroupEntity): List<Outgoing> {
        val next = g.copy(
            generation = g.generation + 1, secret = Crypto.random(32),
            prevSecret = g.secret, prevUntil = clock() + PREVIOUS_WATCH_MS
        )
        groups.upsertGroup(next)
        val t = threads.thread(g.id)
        val active = groups.members(g.id).filter { !it.left }
        val msg = AppMessage.GroupGen(
            g.id.unhex(), next.generation, next.secret, t?.ephemeralSeconds ?: 0, t?.title.orEmpty(),
            active.map { GroupMemberKey(it.rank, it.signingKey) },
            adminRank = g.adminRank
        )
        return active.filter { it.rank != g.myRank }.mapNotNull { m -> m.contactThreadId?.let { Outgoing(it, msg) } }
    }

    /** Copie ; un changement de génération oublie la session Megolm sortante (une nouvelle sera créée). */
    private fun GroupEntity.copy(
        myRank: Int = this.myRank, generation: Int = this.generation, secret: ByteArray = this.secret,
        prevSecret: ByteArray? = this.prevSecret, prevUntil: Long? = this.prevUntil,
        nextRank: Int = this.nextRank, state: Int = this.state,
        isAdmin: Boolean = this.isAdmin, adminThreadId: String? = this.adminThreadId,
        adminRank: Int = this.adminRank, transferOffer: Int = this.transferOffer
    ): GroupEntity {
        val keep = generation == this.generation
        return GroupEntity(
            id, isAdmin, adminThreadId, myRank, signingSeed, generation, secret, prevSecret, prevUntil, nextRank, state, createdAt,
            if (keep) outboundSession else null, if (keep) outboundCount else 0, if (keep) outboundAt else null,
            adminRank, transferOffer
        )
    }

    /** Un ancien membre retiré ou parti peut revenir sur une nouvelle invitation. */
    private fun GroupEntity.canRejoin() = state == GROUP_REMOVED || state == GROUP_LEFT || state == GROUP_FULL

    private companion object {
        /** Après un changement de génération, l'ancienne boîte est encore relevée 24 h. */
        const val PREVIOUS_WATCH_MS = 24 * 3600 * 1000L
        const val MAX_RANK = 255
    }
}
