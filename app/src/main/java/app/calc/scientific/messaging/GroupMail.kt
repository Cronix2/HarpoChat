// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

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
    db: AppDatabase,
    private val pickleKey: ByteArray,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val groups = db.groupDao()
    private val messages = db.messageDao()
    private val seen = db.olmDao()

    private class Pending(val groupId: String, val rank: Int, val megolm: ByteArray)

    /** Messages dont la clé de l'auteur n'est pas encore arrivée (perdus au verrouillage : la relève les rapporte). */
    private val pending = ArrayDeque<Pending>()

    /** Blobs à déposer dans la boîte courante pour envoyer [m] dans le groupe [groupId]. */
    suspend fun compose(groupId: String, m: AppMessage.Text): List<ByteArray> {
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
    suspend fun receive(groupId: String, secret: ByteArray, generation: Int, blob: ByteArray) {
        val g = groups.group(groupId)?.takeIf { it.state == GROUP_ACTIVE } ?: return
        val (kind, content) = GroupEnvelope.open(GroupEnvelope.keys(g.id.unhex(), secret).envelope, blob) ?: return
        val active = groups.members(groupId).filter { !it.left }.associateBy { it.rank }
        when (kind) {
            GroupEnvelope.SESSION -> onSession(g, generation, content, active)
            GroupEnvelope.MSG -> {
                val (rank, megolm) = GroupEnvelope.openMsg(content) ?: return
                if (rank == g.myRank || rank !in active) return
                if (!decryptAndStore(g, rank, megolm)) remember(Pending(groupId, rank, megolm))
            }
        }
    }

    private suspend fun onSession(g: GroupEntity, generation: Int, content: ByteArray, active: Map<Int, GroupMemberEntity>) {
        val r = GroupEnvelope.openSession(g.id.unhex(), generation, content) { active[it]?.signingKey } ?: return
        if (r.rank == g.myRank) return
        val inbound = try {
            InboundGroupSession(r.sessionKey)
        } catch (t: FfiException) {
            Log.d(TAG, "clé de session refusée : ${t.message}")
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
            val m = AppMessage.decode(dec.plaintext) as? AppMessage.Text ?: return true
            messages.insertIfAbsent(
                MessageEntity(
                    m.id.hex(), g.id, "$SENDER_RANK${rank}", m.body, minOf(m.sentAt, now), MessageStatus.DELIVERED.code,
                    if (m.ttlSeconds > 0) now + m.ttlSeconds * 1000 else null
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
