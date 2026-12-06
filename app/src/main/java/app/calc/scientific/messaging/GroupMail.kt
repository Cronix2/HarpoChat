// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.security.Incidents
import android.util.Log
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.GROUP_ACTIVE
import app.calc.scientific.data.GroupEntity
import app.calc.scientific.data.GroupMemberEntity
import app.calc.scientific.data.GroupSessionEntity
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.data.SeenBlobEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.GroupEnvelope
import app.calc.scientific.e2e.hex
import app.calc.scientific.e2e.unhex
import app.calc.scientific.ui.MessageStatus
import org.corekit.FfiException
import org.corekit.GroupSession
import org.corekit.InboundGroupSession

/**
 * Messages de groupe par la boîte partagée et Megolm (note 2026-11-29-groups-design.md).
 *
 * - **Envoi** : ma session sortante de la génération courante ; une `SESSION` signée la précède
 *   quand elle est neuve (nouvelle génération, 100 messages, 7 jours).
 * - **Réception** : seul un membre actif de la liste courante est lu, y compris dans l'ancienne
 *   boîte gardée 24 h. Un message déjà vu (même session, même index) est refusé : Megolm, lui,
 *   le redéchiffrerait. Un message arrivé avant la clé de son auteur attend en mémoire.
 *
 * L'appelant tient la transaction et le verrou des états chiffrés ([Ratchets]).
 */
class GroupMail(
    private val db: AppDatabase,
    private val pickleKey: ByteArray,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val groups = db.groupDao()
    private val messages = db.messageDao()
    private val seen = db.olmDao()
    private val pairing = db.pairingDao()

    /** Ce qu'un blob de la boîte demande à l'appelant de faire, au-delà de l'affichage. */
    sealed class Event {
        /** Le membre [rank] a publié son départ. */
        data class Left(val rank: Int) : Event()
        /** Le membre [signer] a signé le transfert du rôle d'administrateur au rang [newRank]. */
        data class Transferred(val signer: Int, val newRank: Int) : Event()
    }

    private class Pending(val groupId: String, val rank: Int, val megolm: ByteArray)

    /** Messages dont la clé de l'auteur n'est pas encore arrivée (perdus au verrouillage : la relève les rapporte). */
    private val pending = ArrayDeque<Pending>()

    /**
     * Annonce de ma part dans la génération courante, une seule fois : ma clé de session (créée
     * maintenant) et mes codes de reconnaissance. Rien si c'est déjà fait (session sortante présente).
     */
    suspend fun announce(groupId: String): List<ByteArray> {
        val g = groups.group(groupId)?.takeIf { it.state == GROUP_ACTIVE && it.myRank >= 0 && it.secret.isNotEmpty() } ?: return emptyList()
        if (g.outboundSession != null) return emptyList()
        val gid = g.id.unhex()
        val env = GroupEnvelope.keys(gid, g.secret).envelope
        val session = GroupSession()
        try {
            val out = listOf(
                GroupEnvelope.seal(env, GroupEnvelope.SESSION, GroupEnvelope.sessionContent(gid, g.generation, g.myRank, session.sessionKey(), g.signingSeed)),
                GroupEnvelope.seal(env, GroupEnvelope.RECOG, GroupEnvelope.recogContent(gid, g.generation, g.myRank, myTags(gid), g.signingSeed))
            )
            groups.saveOutbound(groupId, session.pickle(pickleKey), 0, clock())
            return out
        } finally {
            session.close()
        }
    }

    /** Mon départ signé, à déposer dans la boîte courante (membre seulement). */
    suspend fun leave(groupId: String): List<ByteArray> {
        val g = groups.group(groupId)?.takeIf { it.state == GROUP_ACTIVE && !it.isAdmin && it.myRank >= 0 } ?: return emptyList()
        val gid = g.id.unhex()
        return listOf(
            GroupEnvelope.seal(GroupEnvelope.keys(gid, g.secret).envelope, GroupEnvelope.LEAVE, GroupEnvelope.leaveContent(gid, g.generation, g.myRank, g.signingSeed))
        )
    }

    /**
     * Transfert du rôle d'administrateur au rang [newRank], signé par moi, à déposer dans la boîte
     * courante. Appelé juste après que j'ai cédé le rôle (je ne suis déjà plus administrateur).
     */
    suspend fun transfer(groupId: String, newRank: Int): List<ByteArray> {
        val g = groups.group(groupId)?.takeIf { it.state == GROUP_ACTIVE && it.myRank >= 0 && it.myRank != newRank } ?: return emptyList()
        val gid = g.id.unhex()
        return listOf(
            GroupEnvelope.seal(GroupEnvelope.keys(gid, g.secret).envelope, GroupEnvelope.TRANSFER,
                GroupEnvelope.transferContent(gid, g.generation, g.myRank, newRank, g.signingSeed))
        )
    }

    /** Mes codes : un par contact Olm, avec ma clé d'envoi vers lui. */
    private suspend fun myTags(gid: ByteArray): List<ByteArray> = pairing.olmPeers().map { GroupEnvelope.recogTag(it.keyOut, gid) }

    /** Blobs à déposer dans la boîte courante pour envoyer [m] dans le groupe [groupId]. */
    suspend fun compose(groupId: String, m: AppMessage): List<ByteArray> {
        require(m is AppMessage.Text || m is AppMessage.Photo || m is AppMessage.Voice || m is AppMessage.Video || m is AppMessage.Delete || m is AppMessage.Capture)
        val g = groups.group(groupId)?.takeIf { it.state == GROUP_ACTIVE && it.myRank >= 0 } ?: return emptyList()
        val now = clock()
        val keys = GroupEnvelope.keys(g.id.unhex(), g.secret)
        val out = ArrayList<ByteArray>(2)
        val fresh = g.outboundSession == null || g.outboundCount >= ROTATE_COUNT || now - (g.outboundAt ?: 0) >= ROTATE_MS
        val session = if (fresh) GroupSession() else GroupSession.fromPickle(g.outboundSession!!, pickleKey)
        try {
            if (fresh) {
                val content = GroupEnvelope.sessionContent(g.id.unhex(), g.generation, g.myRank, session.sessionKey(), g.signingSeed)
                out += GroupEnvelope.seal(keys.envelope, GroupEnvelope.SESSION, content)
            }
            val enc = session.encrypt(AppMessage.encode(m))
            out += GroupEnvelope.seal(keys.envelope, GroupEnvelope.MSG, GroupEnvelope.msgContent(g.myRank, enc))
            groups.saveOutbound(groupId, session.pickle(pickleKey), if (fresh) 1 else g.outboundCount + 1, if (fresh) now else g.outboundAt)
        } finally {
            session.close()
        }
        return out
    }

    /** Blob de la boîte de la génération [generation] (secret [secret]) du groupe [groupId]. */
    suspend fun receive(groupId: String, secret: ByteArray, generation: Int, blob: ByteArray): Event? {
        val g = groups.group(groupId)?.takeIf { it.state == GROUP_ACTIVE } ?: return null
        val gid = g.id.unhex()
        val (kind, content) = GroupEnvelope.open(GroupEnvelope.keys(gid, secret).envelope, blob) ?: return null
        val active = groups.members(groupId).filter { !it.left }.associateBy { it.rank }
        when (kind) {
            GroupEnvelope.SESSION -> onSession(g, generation, content, active)
            GroupEnvelope.MSG -> {
                val (rank, megolm) = GroupEnvelope.openMsg(content) ?: return null
                if (rank == g.myRank || rank !in active) return null
                if (!decryptAndStore(g, rank, megolm)) remember(Pending(groupId, rank, megolm))
            }
            GroupEnvelope.RECOG -> {
                val (rank, tags) = GroupEnvelope.openRecog(gid, generation, content) { active[it]?.signingKey } ?: return null
                if (rank != g.myRank) recognize(g, active.getValue(rank), tags)
            }
            GroupEnvelope.LEAVE -> {
                val rank = GroupEnvelope.openLeave(gid, generation, content) { active[it]?.signingKey } ?: return null
                if (rank != g.myRank) return Event.Left(rank)
            }
            GroupEnvelope.TRANSFER -> {
                val (signer, newRank) = GroupEnvelope.openTransfer(gid, generation, content) { active[it]?.signingKey } ?: return null
                return Event.Transferred(signer, newRank)
            }
        }
        return null
    }

    /** Si l'un des codes publiés par [m] est celui d'un de mes contacts, ce membre est ce contact. */
    private suspend fun recognize(g: GroupEntity, m: GroupMemberEntity, tags: List<ByteArray>) {
        val gid = g.id.unhex()
        val peer = pairing.olmPeers().firstOrNull { p ->
            val expected = GroupEnvelope.recogTag(p.keyIn, gid)
            tags.any { it.contentEquals(expected) }
        } ?: return
        if (m.contactThreadId == peer.threadId) return
        groups.upsertMember(GroupMemberEntity(m.groupId, m.rank, m.signingKey, peer.threadId, m.localName, m.left))
    }

    private suspend fun onSession(g: GroupEntity, generation: Int, content: ByteArray, active: Map<Int, GroupMemberEntity>) {
        val r = GroupEnvelope.openSession(g.id.unhex(), generation, content) { active[it]?.signingKey } ?: return
        if (r.rank == g.myRank) return
        val inbound = try {
            InboundGroupSession(r.sessionKey)
        } catch (t: FfiException) {
            Log.d(TAG, "clé de session refusée : ${t.message}")
            Incidents.record("groupe : clé de session", t)
            return
        }
        try {
            groups.upsertSession(GroupSessionEntity(g.id, inbound.sessionId(), r.rank, inbound.pickle(pickleKey), clock()))
        } finally {
            inbound.close()
        }
        // Les messages de ce membre arrivés avant sa clé.
        val waiting = pending.filter { it.groupId == g.id && it.rank == r.rank }
        for (p in waiting) if (decryptAndStore(g, p.rank, p.megolm)) pending.remove(p)
    }

    /** Vrai si le message est réglé (affiché, déjà vu ou illisible pour de bon) ; faux s'il attend une clé. */
    private suspend fun decryptAndStore(g: GroupEntity, rank: Int, megolm: ByteArray): Boolean {
        for (s in groups.sessions(g.id, rank)) {
            val inbound = InboundGroupSession.fromPickle(s.pickle, pickleKey)
            val dec = try {
                inbound.decrypt(megolm)
            } catch (t: FfiException) {
                continue // message d'une autre session de ce membre, ou index antérieur à la clé reçue
            } finally {
                inbound.close()
            }
            val key = "m:${g.id}:${s.sessionId}:${dec.messageIndex}"
            if (seen.seen(key)) return true
            val now = clock()
            seen.markSeen(SeenBlobEntity(key, now))
            val decoded = AppMessage.decode(dec.plaintext)
            val sender = "$SENDER_RANK${rank}"
            when (decoded) {
                is AppMessage.Photo -> { AttachmentPost.store(db, g.id, sender, decoded, now); return true }
                is AppMessage.Voice -> { AttachmentPost.store(db, g.id, sender, decoded, now); return true }
                is AppMessage.Video -> { AttachmentPost.store(db, g.id, sender, decoded, now); return true }
                // L'auteur supprime ses messages ; un membre ne peut pas supprimer ceux d'un autre.
                is AppMessage.Delete -> { Deletions.apply(db, g.id, sender, decoded.ids.map { it.hex() }, now); return true }
                is AppMessage.Capture -> {
                    Deletions.storeCapture(db, g.id, sender, decoded, now, db.threadDao().ephemeralSeconds(g.id) ?: 0L)
                    return true
                }
                else -> Unit
            }
            val m = decoded as? AppMessage.Text ?: return true
            if (Deletions.tombstoned(db, g.id, sender, m.id.hex())) return true
            messages.insertIfAbsent(
                MessageEntity(
                    m.id.hex(), g.id, "$SENDER_RANK${rank}", m.body, minOf(m.sentAt, now), MessageStatus.DELIVERED.code,
                    if (m.ttlSeconds > 0) now + m.ttlSeconds * 1000 else null, replyTo = m.replyTo?.hex()
                )
            )
            return true
        }
        return false
    }

    private fun remember(p: Pending) {
        if (pending.size >= MAX_PENDING) pending.removeFirst()
        pending.addLast(p)
    }

    companion object {
        private const val TAG = "calc.group"
        /** Préfixe de l'auteur d'un message de groupe dans `messages.sender` : « rank:2 ». */
        const val SENDER_RANK = "rank:"
        const val ROTATE_COUNT = 100
        const val ROTATE_MS = 7 * 24 * 3600 * 1000L
        private const val MAX_PENDING = 200
    }
}
