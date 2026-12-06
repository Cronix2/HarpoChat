// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.data.BroadcastMemberEntity
import app.calc.scientific.data.THREAD_BROADCAST
import app.calc.scientific.security.Incidents
import android.util.Log
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.ChatRepository
import app.calc.scientific.data.GroupEntity
import app.calc.scientific.data.GroupInviteEntity
import app.calc.scientific.data.GroupMemberEntity
import app.calc.scientific.data.InRequestEntity
import app.calc.scientific.data.InviteEntity
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.data.OutRequestEntity
import app.calc.scientific.data.OutboxEntity
import app.calc.scientific.data.PeerEntity
import app.calc.scientific.data.SENDER_ME
import app.calc.scientific.data.SeenBlobEntity
import app.calc.scientific.data.THREAD_GROUP
import app.calc.scientific.data.ThreadEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.Envelope
import app.calc.scientific.e2e.GroupEnvelope
import app.calc.scientific.e2e.Pairing
import app.calc.scientific.e2e.SafetyCode
import app.calc.scientific.e2e.hex
import app.calc.scientific.e2e.unhex
import app.calc.scientific.net.MeshClient
import app.calc.scientific.net.Watch
import app.calc.scientific.security.DropBox
import app.calc.scientific.ui.MessageStatus
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import org.corekit.FfiException
import org.corekit.OlmAccount
import java.util.concurrent.ConcurrentHashMap

/**
 * Courrier de la session : relie la base chiffrée au mesh.
 *
 * - Surveille les boîtes utiles : demandes reçues sur mes invitations, réponses à mes demandes,
 *   et la boîte entrante de chaque contact.
 * - Traite ce qui arrive : demande d'ajout, acceptation, message, accusé de réception.
 * - Chiffre de bout en bout avec Olm ([Ratchets]) : chaque message part dans une session à double
 *   cliquet, mise sous [Envelope]. Les contacts appairés avant Olm sont archivés : rien ne part
 *   ni n'arrive plus pour eux ([LegacyContacts]).
 * - Vide la file d'envoi ([OutboxEntity]) au rythme du réseau. Elle survit au verrouillage :
 *   un message écrit hors ligne part à la prochaine ouverture.
 */
class PostOffice(
    private val db: AppDatabase,
    private val scope: CoroutineScope,
    private val mesh: MeshClient,
    private val repo: ChatRepository,
    /** Courrier rangé app verrouillée. Nulle pour l'espace factice : il ne doit jamais y toucher. */
    private val dropBox: DropBox?,
    pickleKey: ByteArray
) {
    private val pairing = db.pairingDao()
    private val outbox = db.outboxDao()
    private val messages = db.messageDao()
    private val threads = db.threadDao()
    private val olm = db.olmDao()
    private val ratchets = Ratchets(db, pickleKey)
    private val groupDao = db.groupDao()
    private val groups = GroupOffice(groupDao, threads)
    private val groupMail = GroupMail(db, pickleKey)

    /** Photos et vocaux : dépôt et relève des morceaux, puis message chiffré qui porte la clé. */
    val attachments = AttachmentPost(db, scope, mesh, ::sendAttachment)

    val incomingRequests: Flow<List<InRequestEntity>> = pairing.inRequestsFlow()
    val outgoingRequests: Flow<List<OutRequestEntity>> = pairing.outRequestsFlow()

    private val _accepted = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Fil créé quand un contact accepte ma demande. */
    val accepted: SharedFlow<String> = _accepted

    private sealed class Route {
        class Request(val invite: InviteEntity) : Route()
        class Response(val request: OutRequestEntity) : Route()
        class Peer(val peer: PeerEntity) : Route()
        /** Boîte partagée d'une génération de groupe (courante, ou précédente jusqu'à [until]). */
        class Group(val groupId: String, val secret: ByteArray, val generation: Int, val until: Long?) : Route()
    }

    @Volatile private var routes: Map<String, Route> = emptyMap()
    private var drained = false
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun start() {
        mesh.inbound = ::onBlob
        scope.launch { attachments.recover() }
        scope.launch { nameDefaultContacts() }
        scope.launch {
            combine(pairing.invitesFlow(), pairing.outRequestsFlow(), pairing.peersFlow(), groupDao.activeGroupsFlow()) { inv, out, allPeers, grps ->
                // Contacts d'avant Olm : archivés, leurs boîtes ne sont plus surveillées.
                val peers = allPeers.filter { it.peerIdentity != null }
                val now = System.currentTimeMillis()
                // Boîtes de groupe : génération courante, et précédente pendant 24 h (messages partis avant le changement).
                val groupBoxes = grps.flatMap { g ->
                    val gid = g.id.unhex()
                    buildList {
                        if (g.secret.isNotEmpty()) add(Triple(g, GroupEnvelope.keys(gid, g.secret).box, Route.Group(g.id, g.secret, g.generation, null)))
                        val prev = g.prevSecret
                        if (prev != null && (g.prevUntil ?: 0) > now) {
                            add(Triple(g, GroupEnvelope.keys(gid, prev).box, Route.Group(g.id, prev, g.generation - 1, g.prevUntil)))
                        }
                    }
                }
                buildMap {
                    inv.forEach { put(Pairing.requestBox(it.secret).hex(), Route.Request(it)) }
                    out.forEach { put(Pairing.responseBox(it.secret, it.kB).hex(), Route.Response(it)) }
                    peers.forEach { put(it.boxIn.hex(), Route.Peer(it)) }
                    groupBoxes.forEach { (_, box, route) -> put(box.hex(), route) }
                }.let { routesMap -> routesMap to buildList {
                    inv.forEach { add(Watch(Pairing.requestBox(it.secret), it.createdAt)) }
                    out.forEach { add(Watch(Pairing.responseBox(it.secret, it.kB), it.createdAt)) }
                    peers.forEach { add(Watch(it.boxIn, it.createdAt)) }
                    groupBoxes.forEach { (g, box, _) ->
                        add(Watch(box, g.createdAt, shared = true, token = GroupEnvelope.subscriberToken(g.signingSeed, box)))
                    }
                } }.let { (routesMap, watchList) ->
                    // Générations où je ne me suis pas encore annoncé (clé de session et codes de reconnaissance).
                    Triple(routesMap, watchList, grps.filter { it.outboundSession == null && it.secret.isNotEmpty() && it.myRank >= 0 }.map { it.id })
                }
            }.collect { (map, watches, toAnnounce) ->
                routes = map
                mesh.setWatches(watches)
                // Liste lisible app verrouillée, pour la réception en arrière-plan (secrets de relève seulement).
                runCatching { dropBox?.saveWatches(watches) }
                if (!drained) {
                    drained = true
                    drainDropBox()
                    // Rangé par le service d'arrière-plan après ce premier passage : traité aussitôt.
                    scope.launch { DropBox.appended.collect { drainDropBox() } }
                }
                toAnnounce.forEach { announce(it) }
            }
        }
        scope.launch {
            outbox.flow().collect { rows ->
                rows.filter { inFlight.add(it.id) }.forEach { row ->
                    mesh.put(row.box, row.blob) { scope.launch { onSent(row) } }
                }
            }
        }
        scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                pairing.purgeInvites(now)
                pairing.purgeOutRequests(now)
                pairing.purgeOrphanInRequests()
                olm.purgeSeen(now - SEEN_KEEP_MS)
                delay(60_000)
            }
        }
    }

    // ---------------------------------------------------------------- invitations (côté A)

    /** Invitation QR à montrer : réutilise la dernière si elle a encore plus de 3 minutes. */
    suspend fun qrInvite(forceNew: Boolean = false): Pairing.Invite {
        val now = System.currentTimeMillis()
        if (!forceNew) {
            lastQr?.takeIf { it.expiresAt - now > 3 * 60_000 && pairing.invite(it.id) != null }?.let { return it }
        }
        return newInvite(Pairing.QR_TTL_MS, inPerson = true).also { lastQr = it }
    }
    @Volatile private var lastQr: Pairing.Invite? = null

    /** Invitation à envoyer par une autre messagerie. */
    suspend fun remoteInvite(): Pairing.Invite = newInvite(Pairing.REMOTE_TTL_MS, inPerson = false)

    private suspend fun newInvite(ttl: Long, inPerson: Boolean): Pairing.Invite {
        val inv = Pairing.newInvite(ttl)
        pairing.insertInvite(InviteEntity(inv.id, inv.secret, inv.expiresAt, inPerson, System.currentTimeMillis()))
        return inv
    }

    /** J'accepte la demande [requestId] : le contact est créé des deux côtés. Renvoie le fil, ou null. */
    suspend fun accept(requestId: String): String? {
        val r = pairing.inRequest(requestId) ?: return null
        val inv = pairing.invite(r.inviteId)?.takeUnless { it.expiresAt <= System.currentTimeMillis() } ?: return null
        val e = Crypto.x25519KeyPair()
        try {
            return ratchets.use {
                db.withTransaction {
                    // J'ouvre la session Olm vers B avec ses clés, et son premier message part avec ma réponse.
                    val s = account().createOutboundSession(r.identityKey, r.oneTimeKey)
                    val hello = s.encrypt(HELLO)
                    val myId = account().identityKey()
                    val keys = Pairing.derive(inv.secret, e.private, e.public, r.ePublic, myId, r.identityKey, inviter = true)
                    val reply = Pairing.sealAccept(inv.secret, r.kB, Pairing.Accept(e.public, myId, hello.body, NO_NAME))
                    queue(Pairing.responseBox(inv.secret, r.kB), reply, null)
                    createPeer(keys, GroupNames.contactName(r.identityKey), verified = inv.inPerson, peerIdentity = r.identityKey, session = pickle(s))
                    adopt(keys.threadId, s)
                    // Invitation à usage unique : les autres demandes reçues pour elle disparaissent.
                    pairing.deleteInvite(inv.id)
                    pairing.deleteInRequestsFor(inv.id)
                    keys.threadId
                }
            }
        } catch (t: FfiException) {
            Log.d(TAG, "acceptation : ${t.message}")
            Incidents.record("ajout de contact : acceptation", t)
            return null
        } finally {
            e.private.fill(0)
        }
    }

    suspend fun refuse(requestId: String) = pairing.deleteInRequest(requestId)

    // ---------------------------------------------------------------- invitations (côté B)

    sealed class ImportResult {
        class Sent(val sas: String) : ImportResult()
        class Error(val message: String) : ImportResult()
    }

    /** J'importe une invitation (scannée ou collée) : ma demande part, avec mon code de contrôle. */
    suspend fun importInvite(text: String, inPerson: Boolean): ImportResult {
        val inv = Pairing.decode(text) ?: return ImportResult.Error("Ce n'est pas une invitation.")
        if (inv.isExpired()) return ImportResult.Error("Cette invitation a expiré. Demandez-en une nouvelle à votre contact.")
        if (pairing.invite(inv.id) != null) return ImportResult.Error("C'est votre propre invitation.")
        val e = Crypto.x25519KeyPair()
        val kB = Crypto.random(32)
        val now = System.currentTimeMillis()
        val sas = ratchets.use {
            db.withTransaction {
                // Une clé à usage unique par demande : A s'en sert pour ouvrir la session Olm.
                val a = account()
                a.generateOneTimeKeys(1u)
                val otk = a.oneTimeKeys().first()
                a.markKeysAsPublished()
                saveAccount()
                val req = Pairing.Request(e.public, kB, a.identityKey(), otk, NO_NAME)
                val sas = Pairing.sas(inv.secret, req)
                pairing.insertOutRequest(
                    OutRequestEntity(inv.id, inv.secret, e.private, e.public, kB, sas, inPerson, now, inv.expiresAt + MAILBOX_TTL_MS)
                )
                queue(Pairing.requestBox(inv.secret), Pairing.sealRequest(inv.secret, req), null)
                sas
            }
        }
        return ImportResult.Sent(sas)
    }

    suspend fun cancelRequest(id: String) = pairing.deleteOutRequest(id)

    // ---------------------------------------------------------------- groupes

    /** Crée un groupe et invite [invitees] (fils de contact Olm). Rend l'identifiant du fil du groupe. */
    suspend fun createGroup(name: String, invitees: List<String>): String {
        val ttl = repo.defaultEphemeralSeconds()
        var id = ""
        control { groups.create(name.trim(), invitees, ttl).let { (gid, out) -> id = gid; out } }
        return id
    }

    suspend fun inviteToGroup(groupId: String, invitees: List<String>) = control { groups.invite(groupId, invitees) }
    suspend fun acceptGroup(groupId: String, fromThreadId: String) = control { groups.accept(groupId, fromThreadId) }
    suspend fun declineGroup(groupId: String, fromThreadId: String) = control { groups.decline(groupId, fromThreadId) }
    suspend fun removeFromGroup(groupId: String, rank: Int) = control { groups.remove(groupId, rank) }
    suspend fun dissolveGroup(groupId: String) = control { groups.dissolve(groupId) }
    suspend fun renameGroup(groupId: String, name: String) = control { groups.rename(groupId, name) }
    suspend fun setGroupTtl(groupId: String, seconds: Long) = control { groups.setTtl(groupId, seconds) }

    /** Je quitte le groupe : mon départ signé part dans la boîte, puis le groupe n'est plus surveillé. */
    /**
     * Conversation affichée : ses messages reçus passent à « lu ». Pour un contact Olm, et si
     * l'utilisateur l'a choisi, un accusé de lecture part (jamais dans un groupe).
     */
    suspend fun markRead(threadId: String) {
        val contact = threads.thread(threadId)?.kind != THREAD_GROUP && pairing.peer(threadId)?.peerIdentity != null
        if (!contact) return repo.markThreadRead(threadId)
        val ids = ReadReceipts.markRead(db, threadId)
        ids.chunked(AppMessage.Read.MAX_IDS).forEach { sendAppMessage(threadId, null, AppMessage.Read(it)) }
    }

    /** Propose le rôle d'administrateur au membre [rank] (un de mes contacts). */
    suspend fun offerGroupTransfer(groupId: String, rank: Int) = control { groups.offerTransfer(groupId, rank) }

    /** Réponse à une offre du rôle d'administrateur. */
    suspend fun answerGroupTransfer(groupId: String, accept: Boolean) = control { groups.answerTransfer(groupId, accept) }

    suspend fun groupTransferOffered(groupId: String) = groups.transferOffered(groupId)
    suspend fun canTakeOverGroup(groupId: String) = groups.canTakeOver(groupId)
    fun lastGroupTransferRefusal(groupId: String) = groups.lastRefusal(groupId)

    /** Transferts acceptés : le transfert signé part dans la boîte du groupe. À appeler dans [Ratchets.use]. */
    private suspend fun publishTransfers() {
        for ((groupId, newRank) in groups.takeTransfers()) {
            val g = groupDao.group(groupId) ?: continue
            val box = GroupEnvelope.keys(g.id.unhex(), g.secret).box
            groupMail.transfer(groupId, newRank).forEach { queue(box, it, null) }
        }
    }

    suspend fun leaveGroup(groupId: String) {
        ratchets.use {
            db.withTransaction {
                val g = groupDao.group(groupId) ?: return@withTransaction
                val box = GroupEnvelope.keys(g.id.unhex(), g.secret).box
                groupMail.leave(groupId).forEach { queue(box, it, null) }
                groups.leave(groupId)
            }
        }
    }

    /** Groupes et membres, pour les noms affichés dans la liste des conversations. */
    fun groupDirectory(): Flow<Map<String, Pair<GroupEntity, List<GroupMemberEntity>>>> =
        combine(groupDao.allGroupsFlow(), groupDao.allMembersFlow()) { gs, ms ->
            val byGroup = ms.groupBy { it.groupId }
            gs.associate { it.id to (it to byGroup[it.id].orEmpty()) }
        }

    /** Annonce dans la génération courante (une fois) : clé de session et codes de reconnaissance. */
    private suspend fun announce(groupId: String) {
        ratchets.use {
            db.withTransaction {
                val g = groupDao.group(groupId) ?: return@withTransaction
                val blobs = groupMail.announce(groupId)
                if (blobs.isEmpty()) return@withTransaction
                val box = GroupEnvelope.keys(g.id.unhex(), g.secret).box
                val now = System.currentTimeMillis()
                blobs.forEachIndexed { i, b -> queue(box, b, null, now + i) }
            }
        }
    }
    suspend fun renameMember(groupId: String, rank: Int, name: String?) = groups.setLocalName(groupId, rank, name)

    fun group(groupId: String): Flow<GroupEntity?> = groupDao.groupFlow(groupId)
    fun groupMembers(groupId: String): Flow<List<GroupMemberEntity>> = groupDao.membersFlow(groupId)
    fun incomingGroupInvites(threadId: String): Flow<List<GroupInviteEntity>> = groupDao.incomingInvitesFlow(threadId)
    fun outgoingGroupInvites(groupId: String): Flow<List<GroupInviteEntity>> = groupDao.outgoingInvitesFlow(groupId)
    fun olmContacts(): Flow<List<ThreadEntity>> = threads.olmContactsFlow()

    /** Exécute [block] et met en file ses messages de contrôle, dans une seule transaction. */
    private suspend fun control(block: suspend () -> List<Outgoing>) {
        ratchets.use { db.withTransaction { dispatch(block()) } }
    }

    /** Chiffre chaque message pour son contact et le met en file. Un contact sans Olm est ignoré. */
    private suspend fun Ratchets.dispatch(out: List<Outgoing>) {
        for (o in out) {
            val peer = pairing.peer(o.threadId)?.takeIf { it.peerIdentity != null } ?: continue
            queue(peer.boxOut, seal(peer, o.message), null)
        }
    }

    // ---------------------------------------------------------------- messages

    /**
     * Envoie [text] dans le fil [threadId]. Un texte trop long pour un paquet part en plusieurs messages.
     * Les fils de démonstration (sans contact réel) gardent le simulateur local.
     */
    suspend fun send(threadId: String, text: String, replyTo: String? = null) {
        val body = text.trim()
        if (body.isEmpty()) return
        when (threads.thread(threadId)?.kind) {
            THREAD_GROUP -> return sendToGroup(threadId, body, replyTo)
            THREAD_BROADCAST -> return sendToBroadcast(threadId, body, replyTo)
        }
        val peer = pairing.peer(threadId) ?: return repo.sendLocal(threadId, body, replyTo)
        if (peer.peerIdentity == null) return // ancien contact : conversation archivée
        val ttl = threads.ephemeralSeconds(threadId) ?: 0L
        for ((i, part) in splitReply(body, AppMessage.MAX_TEXT_BYTES, replyTo).withIndex()) {
            val id = AppMessage.newId()
            val now = System.currentTimeMillis()
            // Seule la première partie d'un long texte porte la citation.
            val cited = replyTo?.takeIf { i == 0 }
            ratchets.use {
                db.withTransaction {
                    messages.insert(
                        MessageEntity(id.hex(), threadId, SENDER_ME, part, now, MessageStatus.SENDING.code, if (ttl > 0) now + ttl * 1000 else null, replyTo = cited)
                    )
                    queue(peer.boxOut, seal(peer, AppMessage.Text(id, now, ttl, part, cited?.unhex())), id.hex())
                }
            }
        }
    }

    /**
     * Message de groupe : un dépôt dans la boîte partagée (précédé de ma clé de session si elle est neuve).
     * Pas d'accusé de réception dans un groupe : le message passe à « envoyé » à son départ.
     */
    private suspend fun sendToGroup(groupId: String, body: String, replyTo: String?) {
        val ttl = threads.ephemeralSeconds(groupId) ?: 0L
        for ((i, part) in splitReply(body, GroupEnvelope.MAX_TEXT_BYTES, replyTo).withIndex()) {
            val id = AppMessage.newId()
            val now = System.currentTimeMillis()
            val cited = replyTo?.takeIf { i == 0 }
            ratchets.use {
                db.withTransaction {
                    val g = groupDao.group(groupId) ?: return@withTransaction
                    val blobs = groupMail.compose(groupId, AppMessage.Text(id, now, ttl, part, cited?.unhex()))
                    if (blobs.isEmpty()) return@withTransaction
                    messages.insert(
                        MessageEntity(id.hex(), groupId, SENDER_ME, part, now, MessageStatus.SENDING.code, if (ttl > 0) now + ttl * 1000 else null, replyTo = cited)
                    )
                    val box = GroupEnvelope.keys(g.id.unhex(), g.secret).box
                    // Ordre de la file : la clé de session avant le message.
                    blobs.forEachIndexed { i, b -> queue(box, b, if (i == blobs.lastIndex) id.hex() else null, now + i) }
                }
            }
        }
    }

    /**
     * Diffusion (décision du porteur du projet, 2026-12-06) : le message est rangé dans la liste, puis
     * chiffré séparément pour chaque destinataire, avec le même identifiant. Chacun le reçoit dans sa
     * conversation privée avec moi, sans savoir qui d'autre l'a reçu ; son accusé de réception fait
     * passer le message de la liste à « remis ».
     */
    private suspend fun sendToBroadcast(listId: String, body: String, replyTo: String?) {
        val ttl = threads.ephemeralSeconds(listId) ?: 0L
        for ((i, part) in splitReply(body, AppMessage.MAX_TEXT_BYTES, replyTo).withIndex()) {
            val id = AppMessage.newId()
            val now = System.currentTimeMillis()
            val cited = replyTo?.takeIf { i == 0 }
            ratchets.use {
                db.withTransaction {
                    messages.insert(
                        MessageEntity(id.hex(), listId, SENDER_ME, part, now, MessageStatus.SENDING.code, if (ttl > 0) now + ttl * 1000 else null, replyTo = cited)
                    )
                    val m = AppMessage.Text(id, now, ttl, part, cited?.unhex())
                    broadcastPeers(listId).forEach { peer -> queue(peer.boxOut, seal(peer, m), id.hex()) }
                }
            }
        }
    }

    /** Destinataires actuels d'une liste (contacts Olm). */
    private suspend fun broadcastPeers(listId: String): List<PeerEntity> =
        db.broadcastDao().members(listId).mapNotNull { pairing.peer(it) }.filter { it.peerIdentity != null }

    /** Nouvelle liste de diffusion [title] vers les contacts [members]. Rend son identifiant. */
    suspend fun createBroadcast(title: String, members: List<String>): String {
        require(members.isNotEmpty() && members.size <= MAX_BROADCAST) { "liste de diffusion vide ou trop longue" }
        val id = Crypto.random(16).hex()
        db.withTransaction {
            threads.insertIfAbsent(
                ThreadEntity(id = id, title = title.trim().ifEmpty { "Diffusion" }, kind = THREAD_BROADCAST, ephemeralSeconds = repo.defaultEphemeralSeconds())
            )
            db.broadcastDao().add(members.distinct().map { BroadcastMemberEntity(id, it) })
        }
        return id
    }

    fun broadcastMembers(listId: String): Flow<List<String>> = db.broadcastDao().membersFlow(listId)

    suspend fun addToBroadcast(listId: String, members: List<String>) = db.withTransaction {
        val room = MAX_BROADCAST - db.broadcastDao().members(listId).size
        db.broadcastDao().add(members.take(maxOf(0, room)).map { BroadcastMemberEntity(listId, it) })
    }

    suspend fun removeFromBroadcast(listId: String, member: String) = db.broadcastDao().remove(listId, member)

    /** Supprime la liste et ses messages de ce téléphone ; les conversations privées restent. */
    suspend fun deleteBroadcast(listId: String) = db.withTransaction {
        if (threads.thread(listId)?.kind != THREAD_BROADCAST) return@withTransaction
        db.broadcastDao().deleteList(listId)
        messages.deleteThread(listId)
        db.attachmentDao().purgeOrphans()
        threads.delete(listId)
    }

    /**
     * Message d'une photo ou d'un vocal dont les morceaux sont vérifiés : par Olm au contact, ou par Megolm dans
     * le groupe. Il passe à « envoyé » au départ, comme un texte. Fil de démonstration : local.
     */
    private suspend fun sendAttachment(threadId: String, messageId: String, m: AppMessage) = sendAppMessage(threadId, messageId, m)

    /** Supprime pour tout le monde l'un de MES messages (les autres ne peuvent être supprimés que chez moi). */
    suspend fun deleteForEveryone(threadId: String, messageId: String) {
        val row = messages.get(messageId)?.takeIf { it.threadId == threadId && it.sender == SENDER_ME } ?: return
        db.withTransaction { Deletions.deleteLocal(db, row.id) }
        sendAppMessage(threadId, null, AppMessage.Delete(listOf(row.id.unhex())))
    }

    /** Supprime un message sur ce téléphone seulement. */
    suspend fun deleteForMe(messageId: String) = db.withTransaction { Deletions.deleteLocal(db, messageId) }

    /** Contact d'avant Olm : conversation archivée (lecture seule). */
    fun isLegacy(threadId: String): Flow<Boolean> = threads.legacyFlow(threadId)

    /** Supprime un ancien contact de ce téléphone ; refuse un contact Olm. */
    suspend fun deleteLegacyContact(threadId: String): Boolean = LegacyContacts.delete(db, threadId)

    /**
     * Espace factice : contact local, sous un nom généré, avec une vraie session Olm vers un compte
     * jetable aussitôt détruit. L'envoi fonctionne comme d'habitude ; le lien hors ligne n'émet rien.
     */
    suspend fun createLocalContact(verified: Boolean): String = ratchets.use {
        db.withTransaction {
            val other = OlmAccount()
            try {
                other.generateOneTimeKeys(1u)
                val identity = other.identityKey()
                val s = account().createOutboundSession(identity, other.oneTimeKeys().first())
                val keys = Pairing.PairKeys(Crypto.random(16).hex(), Crypto.random(32), Crypto.random(32), Crypto.random(32), Crypto.random(32))
                createPeer(keys, GroupNames.contactName(identity), verified = verified, peerIdentity = identity, session = pickle(s))
                adopt(keys.threadId, s)
                keys.threadId
            } finally {
                other.close()
            }
        }
    }

    /**
     * Supprime le contact actuel [threadId] de ce téléphone. Renvoie le groupe qui l'empêche, ou
     * null une fois fait. Les sessions Olm en mémoire sont oubliées (relues depuis la base au besoin).
     */
    suspend fun deleteContact(threadId: String): ContactRemoval.Blocker? = ratchets.use {
        ContactRemoval.blocker(db, threadId)?.let { return@use it }
        forget()
        ContactRemoval.delete(db, threadId)
        null
    }

    /** Tentative de capture dans le fil [threadId] : ligne chez moi, signalement à mes interlocuteurs. */
    suspend fun reportCapture(threadId: String, kind: Int) {
        val m = AppMessage.Capture(AppMessage.newId(), System.currentTimeMillis(), kind)
        val ttl = threads.ephemeralSeconds(threadId) ?: 0L
        db.withTransaction { Deletions.storeCapture(db, threadId, SENDER_ME, m, m.sentAt, ttl) }
        sendAppMessage(threadId, null, m)
    }

    /**
     * Chiffre [m] pour les interlocuteurs du fil et le met en file : Olm pour un contact, Megolm pour
     * un groupe. [messageId] passe à « envoyé » au départ. Fil de démonstration : rien ne part.
     */
    private suspend fun sendAppMessage(threadId: String, messageId: String?, m: AppMessage) {
        ratchets.use {
            db.withTransaction {
                val kind = threads.thread(threadId)?.kind
                if (kind == THREAD_BROADCAST) {
                    // Média déposé une seule fois : seule sa clé part à chacun (conseil de l'équipe serveur).
                    broadcastPeers(threadId).forEach { peer -> queue(peer.boxOut, seal(peer, m), messageId) }
                } else if (kind == THREAD_GROUP) {
                    val g = groupDao.group(threadId) ?: return@withTransaction
                    val blobs = groupMail.compose(threadId, m)
                    if (blobs.isEmpty()) return@withTransaction
                    val box = GroupEnvelope.keys(g.id.unhex(), g.secret).box
                    val now = System.currentTimeMillis()
                    blobs.forEachIndexed { i, b -> queue(box, b, if (i == blobs.lastIndex) messageId else null, now + i) }
                } else {
                    val peer = pairing.peer(threadId)
                    if (peer == null) {
                        messageId?.let { messages.raiseStatus(it, MessageStatus.SENT.code) }
                        return@withTransaction
                    }
                    if (peer.peerIdentity == null) return@withTransaction // ancien contact : rien ne part
                    queue(peer.boxOut, seal(peer, m), messageId)
                }
            }
        }
    }

    /** Chiffre [m] pour [peer] : session Olm sous enveloppe. À appeler dans [Ratchets.use], pour un contact Olm. */
    private suspend fun Ratchets.seal(peer: PeerEntity, m: AppMessage): ByteArray {
        val s = checkNotNull(session(peer.threadId)) { "contact sans Olm" }
        val enc = s.encrypt(AppMessage.encode(m))
        saveSession(peer.threadId)
        return Envelope.seal(peer.keyOut, enc.msgType.toInt(), enc.body)
    }

    // ---------------------------------------------------------------- réception

    private suspend fun onBlob(box: ByteArray, blob: ByteArray) {
        when (val route = routes[box.hex()]) {
            is Route.Request -> onRequest(route.invite, blob)
            is Route.Response -> onAccept(route.request, blob)
            is Route.Peer -> onPeerMessage(route.peer, blob)
            is Route.Group -> if (route.until == null || route.until > System.currentTimeMillis()) {
                ratchets.use {
                    db.withTransaction {
                        val event = groupMail.receive(route.groupId, route.secret, route.generation, blob)
                        // Départ d'un membre : marqué parti ; l'administrateur crée une génération sans lui.
                        if (event is GroupMail.Event.Left) dispatch(groups.onMemberLeft(route.groupId, event.rank))
                        // Transfert du rôle : le nouvel administrateur crée aussitôt une génération.
                        if (event is GroupMail.Event.Transferred) dispatch(groups.onTransferred(route.groupId, event.signer, event.newRank))
                    }
                }
            }
            null -> Unit // boîte qui n'est plus surveillée : le blob est acquitté et oublié
        }
    }

    private suspend fun onRequest(inv: InviteEntity, blob: ByteArray) {
        if (inv.expiresAt <= System.currentTimeMillis()) return
        val r = Pairing.openRequest(inv.secret, blob) ?: return
        pairing.insertInRequest(
            InRequestEntity(
                Pairing.requestId(inv.secret, r), inv.id, r.ePub, r.kB, r.identityKey, r.oneTimeKey,
                GroupNames.contactName(r.identityKey), Pairing.sas(inv.secret, r), System.currentTimeMillis()
            )
        )
    }

    private suspend fun onAccept(req: OutRequestEntity, blob: ByteArray) {
        val a = Pairing.openAccept(req.secret, req.kB, blob) ?: return
        val threadId = try {
            ratchets.use {
                db.withTransaction {
                    // Le premier message de A crée ma session Olm ; ma clé à usage unique est consommée.
                    val acc = account()
                    val inbound = acc.createInboundSession(a.identityKey, a.hello)
                    if (!inbound.plaintext.contentEquals(HELLO)) {
                        inbound.session.close()
                        error("premier message inattendu")
                    }
                    saveAccount()
                    val keys = Pairing.derive(req.secret, req.ePrivate, req.ePublic, a.ePub, acc.identityKey(), a.identityKey, inviter = false)
                    createPeer(keys, GroupNames.contactName(a.identityKey), verified = req.inPerson, peerIdentity = a.identityKey, session = pickle(inbound.session))
                    adopt(keys.threadId, inbound.session)
                    pairing.deleteOutRequest(req.id)
                    keys.threadId
                }
            }
        } catch (t: FfiException) {
            // Réponse falsifiée ou illisible : rien à réessayer, elle est acquittée et oubliée.
            Log.d(TAG, "réponse rejetée : ${t.message}")
            Incidents.record("ajout de contact : réponse", t)
            return
        } catch (t: IllegalStateException) {
            Log.d(TAG, "réponse rejetée : ${t.message}")
            Incidents.record("ajout de contact : réponse", t)
            return
        }
        _accepted.tryEmit(threadId)
    }

    private suspend fun onPeerMessage(peer: PeerEntity, blob: ByteArray) {
        if (peer.peerIdentity == null) return // ancien contact : plus rien n'est reçu
        // Enveloppe qui ne s'ouvre pas : modifiée en chemin, ou écrite par un autre que le contact.
        val (type, body) = Envelope.open(peer.keyIn, blob) ?: return rejected(peer)
        val hash = Crypto.sha256(blob).hex()
        ratchets.use {
            db.withTransaction {
                if (olm.seen(hash)) return@withTransaction
                val plain = decrypt(peer, type, body)
                olm.markSeen(SeenBlobEntity(hash, System.currentTimeMillis()))
                // Refusé par la session Olm : signalé. Un contenu illisible après déchiffrement ne l'est pas
                // (ce peut être un type de message d'une version plus récente de l'app).
                if (plain == null) return@withTransaction rejected(peer)
                val m = AppMessage.decode(plain) ?: return@withTransaction
                handle(peer, m)
            }
        }
    }

    /** Blob rejeté sur la boîte de [peer] : ligne système (au plus une par heure), à la durée de vie du fil. */
    private suspend fun rejected(peer: PeerEntity) {
        val now = System.currentTimeMillis()
        val ttl = threads.ephemeralSeconds(peer.threadId) ?: 0L
        Integrity.rejected(db, peer.threadId, now, if (ttl > 0) now + ttl * 1000 else null)
    }

    /**
     * Déchiffre un message Olm du contact, ou null s'il est rejoué, falsifié ou illisible (il est
     * alors acquitté et oublié). Un message pré-clé que la session ne reconnaît pas peut venir
     * d'une nouvelle session ouverte par le contact : elle remplace alors l'ancienne.
     */
    private suspend fun Ratchets.decrypt(peer: PeerEntity, type: Int, body: ByteArray): ByteArray? {
        // Session absente (base en cours de fermeture…) : pas d'acquittement, le blob reviendra.
        val s = session(peer.threadId) ?: throw IllegalStateException("session Olm absente")
        try {
            return s.decrypt(type.toUByte(), body).also { saveSession(peer.threadId) }
        } catch (t: FfiException) {
            if (type != 0) { Log.d(TAG, "message rejeté : ${t.message}"); Incidents.record("message rejeté", t); return null }
        }
        return try {
            val inbound = account().createInboundSession(peer.peerIdentity!!, body)
            saveAccount()
            adopt(peer.threadId, inbound.session)
            inbound.plaintext
        } catch (t: FfiException) {
            Log.d(TAG, "message rejeté : ${t.message}")
            Incidents.record("message rejeté", t)
            null
        }
    }

    /** Message déchiffré : texte inséré (puis accusé de réception), ou accusé appliqué. */
    private suspend fun Ratchets.handle(peer: PeerEntity, m: AppMessage) {
        when (m) {
            is AppMessage.Text -> {
                if (Deletions.tombstoned(db, peer.threadId, "peer", m.id.hex())) return
                val now = System.currentTimeMillis()
                val row = MessageEntity(
                    m.id.hex(), peer.threadId, "peer", m.body, minOf(m.sentAt, now), MessageStatus.DELIVERED.code,
                    if (m.ttlSeconds > 0) now + m.ttlSeconds * 1000 else null, replyTo = m.replyTo?.hex()
                )
                if (messages.insertIfAbsent(row) != -1L) {
                    queue(peer.boxOut, seal(peer, AppMessage.Receipt(listOf(m.id))), null)
                }
            }
            is AppMessage.Delete -> Deletions.apply(db, peer.threadId, "peer", m.ids.map { it.hex() }, System.currentTimeMillis())
            is AppMessage.Capture -> Deletions.storeCapture(db, peer.threadId, "peer", m, System.currentTimeMillis(), threads.ephemeralSeconds(peer.threadId) ?: 0L)
            is AppMessage.Photo -> if (attachments.receive(peer.threadId, "peer", m)) {
                queue(peer.boxOut, seal(peer, AppMessage.Receipt(listOf(m.id))), null)
            }
            is AppMessage.Voice -> if (attachments.receive(peer.threadId, "peer", m)) {
                queue(peer.boxOut, seal(peer, AppMessage.Receipt(listOf(m.id))), null)
            }
            is AppMessage.Video -> if (attachments.receive(peer.threadId, "peer", m)) {
                queue(peer.boxOut, seal(peer, AppMessage.Receipt(listOf(m.id))), null)
            }
            is AppMessage.Receipt -> m.ids.forEach { messages.raiseStatus(it.hex(), MessageStatus.DELIVERED.code) }
            is AppMessage.Read -> ReadReceipts.apply(db, m.ids)
            else -> if (groups.isGroupControl(m)) {
                dispatch(groups.onControl(peer.threadId, m))
                publishTransfers()
            }
        }
    }

    /** Courrier reçu pendant le verrouillage, rangé tel quel (chiffré) : on le traite maintenant. */
    private val drainLock = Mutex()

    private suspend fun drainDropBox() = drainLock.withLock {
        val dropBox = dropBox ?: return@withLock
        for (e in dropBox.pending()) {
            try {
                onBlob(e.box, e.blob)
                dropBox.delete(e)
            } catch (t: Throwable) {
                Log.d(TAG, "dépôt : ${t.message}")
                Incidents.record("dépôt", t)
            }
        }
    }

    // ---------------------------------------------------------------- interne

    private suspend fun createPeer(keys: Pairing.PairKeys, name: String, verified: Boolean, peerIdentity: ByteArray, session: ByteArray) {
        pairing.insertPeer(
            PeerEntity(keys.threadId, keys.boxOut, keys.boxIn, keys.keyOut, keys.keyIn, System.currentTimeMillis(), peerIdentity, session)
        )
        threads.insertIfAbsent(
            ThreadEntity(id = keys.threadId, title = name, verified = verified, ephemeralSeconds = repo.defaultEphemeralSeconds())
        )
    }

    private suspend fun queue(box: ByteArray, blob: ByteArray, messageId: String?, at: Long = System.currentTimeMillis()) =
        outbox.insert(OutboxEntity(Crypto.random(16).hex(), box, blob, messageId, at))

    private suspend fun onSent(row: OutboxEntity) {
        try {
            outbox.delete(row.id)
            row.messageId?.let { messages.raiseStatus(it, MessageStatus.SENT.code) }
        } catch (t: Throwable) {
            Log.d(TAG, "file d'envoi : ${t.message}")
            Incidents.record("file d'envoi", t)
        } finally {
            inFlight.remove(row.id)
        }
    }

    /** Fin de session : états Olm détruits, clé de sérialisation effacée. */
    fun close() = ratchets.close()

    /**
     * Code de sécurité du contact [threadId] (60 chiffres), à comparer en personne. Null pour un
     * contact appairé avant Olm, qui n'a pas de clé d'identité.
     */
    suspend fun safetyCode(threadId: String): String? {
        val peer = pairing.peer(threadId)?.peerIdentity ?: return null
        val mine = ratchets.use { account().identityKey() }
        return SafetyCode.of(mine, peer)
    }

    /**
     * Une fois : les contacts Olm encore nommés « Contact » (nom par défaut d'avant) reçoivent leur
     * nom généré. On peut ensuite les renommer.
     */
    private suspend fun nameDefaultContacts() {
        if (repo.getSetting(KEY_CONTACTS_NAMED) != null) return
        for (p in pairing.olmPeers()) {
            if (threads.thread(p.threadId)?.title == "Contact") threads.rename(p.threadId, GroupNames.contactName(p.peerIdentity!!))
        }
        repo.putSetting(KEY_CONTACTS_NAMED, "1")
    }

    companion object {
        /** Destinataires d'une liste au plus : chaque message part une fois par destinataire. */
        const val MAX_BROADCAST = 20
        private const val TAG = "calc.post"
        /** Durée de conservation d'un blob par les nœuds (spec §7.3). */
        private const val MAX_DAYS = 7
        private const val MAILBOX_TTL_MS = MAX_DAYS * 24 * 3600 * 1000L
        /** Le registre des blobs traités couvre leur durée de conservation, plus un jour. */
        private const val SEEN_KEEP_MS = (MAX_DAYS + 1) * 24 * 3600 * 1000L
        /**
         * Nom envoyé à l'appairage : aucun. Chacun donne au nouveau contact un nom généré, puis le
         * renomme à sa guise ; personne ne choisit le nom sous lequel il apparaît chez l'autre.
         */
        private const val NO_NAME = ""
        private const val KEY_CONTACTS_NAMED = "contacts_named_v1"

        /** Clair du premier message Olm, envoyé avec l'acceptation. */
        private val HELLO = "calc-hello-v1".toByteArray()

        /** Découpe [text] en morceaux d'au plus [maxBytes] octets UTF-8, sans couper un caractère. */
        /**
         * Découpe d'un texte : une réponse cite le message dans sa première partie, qui a 16 octets
         * de moins ([AppMessage.MAX_REPLY_TEXT_BYTES]). Les parties suivantes sont des textes ordinaires.
         */
        fun splitReply(text: String, maxBytes: Int, replyTo: String?): List<String> {
            if (replyTo == null) return split(text, maxBytes)
            val first = split(text, maxBytes - AppMessage.ID_BYTES).first()
            val rest = text.substring(first.length)
            return listOf(first) + if (rest.isEmpty()) emptyList() else split(rest, maxBytes)
        }

        fun split(text: String, maxBytes: Int): List<String> {
            val parts = ArrayList<String>()
            val sb = StringBuilder()
            var bytes = 0
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val s = String(Character.toChars(cp))
                val n = s.toByteArray(Charsets.UTF_8).size
                if (bytes + n > maxBytes) { parts += sb.toString(); sb.clear(); bytes = 0 }
                sb.append(s); bytes += n
                i += Character.charCount(cp)
            }
            if (sb.isNotEmpty()) parts += sb.toString()
            return parts
        }
    }
}
