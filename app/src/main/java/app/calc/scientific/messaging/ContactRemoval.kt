// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.withTransaction
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.GROUP_ACTIVE
import app.calc.scientific.data.GROUP_PENDING
import kotlinx.coroutines.flow.first

/**
 * Suppression d'un contact, sur ce téléphone seulement (le contact n'en est pas prévenu) :
 * conversation, messages, pièces jointes, envois en attente, invitations, clés et session Olm.
 * Sa boîte n'est plus surveillée (la liste des boîtes suit la table des contacts).
 *
 * Refusée tant qu'un groupe en dépend : les clés d'un groupe passent par la conversation privée
 * entre l'administrateur et chaque membre. Supprimer l'administrateur d'un de mes groupes m'en
 * couperait ; supprimer un membre d'un groupe que j'administre le couperait, lui.
 */
object ContactRemoval {
    /** Groupe qui empêche la suppression, et le rôle qu'y tient le contact. */
    data class Blocker(val groupTitle: String, val contactIsAdmin: Boolean)

    suspend fun blocker(db: AppDatabase, threadId: String): Blocker? {
        val groups = db.groupDao().allGroupsFlow().first()
        for (g in groups) {
            val title = db.threadDao().thread(g.id)?.title ?: "Groupe"
            if (!g.isAdmin && g.adminThreadId == threadId && (g.state == GROUP_ACTIVE || g.state == GROUP_PENDING)) return Blocker(title, true)
            if (g.isAdmin && g.state == GROUP_ACTIVE && db.groupDao().members(g.id).any { !it.left && it.contactThreadId == threadId }) return Blocker(title, false)
        }
        return null
    }

    /** Supprime le contact actuel [threadId] ; false s'il n'y a pas de contact ou si un groupe en dépend. */
    suspend fun delete(db: AppDatabase, threadId: String): Boolean = db.withTransaction {
        val peer = db.pairingDao().peer(threadId) ?: return@withTransaction false
        if (peer.peerIdentity != null && blocker(db, threadId) != null) return@withTransaction false
        purge(db, threadId, peer.boxOut)
        true
    }

    /** Tout ce qui concerne le contact, dans la transaction de l'appelant. */
    internal suspend fun purge(db: AppDatabase, threadId: String, boxOut: ByteArray) {
        db.outboxDao().deleteForBox(boxOut)
        db.messageDao().deleteThread(threadId)
        db.attachmentDao().purgeOrphans()
        db.groupDao().deleteInvitesWith(threadId)
        db.groupDao().forgetContact(threadId)
        db.broadcastDao().forgetContact(threadId)
        db.pairingDao().deletePeer(threadId)
        db.threadDao().delete(threadId)
    }
}
