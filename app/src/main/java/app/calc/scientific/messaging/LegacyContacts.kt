// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.withTransaction
import app.calc.scientific.data.AppDatabase

/**
 * Contacts appairés avant Olm (note 2026-12-05-anciens-contacts-design.md) : conversation archivée,
 * plus rien n'est envoyé ni reçu. On peut seulement refaire l'ajout, ou supprimer le contact.
 */
object LegacyContacts {
    /**
     * Supprime l'ancien contact [threadId] de ce téléphone, en une transaction : messages, pièces
     * jointes, envois en attente, traces dans les groupes, clés et conversation.
     * Refuse (false) un contact Olm ou un fil sans contact.
     */
    suspend fun delete(db: AppDatabase, threadId: String): Boolean = db.withTransaction {
        val peer = db.pairingDao().peer(threadId)?.takeIf { it.peerIdentity == null } ?: return@withTransaction false
        ContactRemoval.purge(db, threadId, peer.boxOut)
        true
    }
}
