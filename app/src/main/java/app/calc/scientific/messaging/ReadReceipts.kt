// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.withTransaction
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.KvEntity
import app.calc.scientific.e2e.unhex
import app.calc.scientific.ui.MessageStatus

/**
 * Accusés de lecture (« lu »), désactivés par défaut et réciproques : je n'envoie les miens que
 * si je l'ai choisi, et je ne vois ceux des autres que dans ce cas. Un accusé de lecture renseigne
 * aussi l'autre sur mon activité, d'où ce choix laissé à l'utilisateur.
 */
object ReadReceipts {
    private const val KEY = "read_receipts"

    suspend fun enabled(db: AppDatabase): Boolean = db.kvDao().get(KEY) == "1"

    suspend fun setEnabled(db: AppDatabase, on: Boolean) = db.kvDao().put(KvEntity(KEY, if (on) "1" else "0"))

    /**
     * Marque lus les messages reçus de la conversation [threadId] (toujours, pour le compteur des
     * non-lus) ; rend les identifiants à accuser, vide si le réglage est désactivé.
     */
    suspend fun markRead(db: AppDatabase, threadId: String): List<ByteArray> = db.withTransaction {
        val messages = db.messageDao()
        val unread = if (enabled(db)) messages.unreadFromPeers(threadId) else emptyList()
        messages.markThreadRead(threadId)
        unread.map { it.unhex() }
    }

    /** Accusé de lecture reçu pour mes messages [ids] : appliqué seulement si j'envoie les miens. */
    suspend fun apply(db: AppDatabase, ids: List<ByteArray>) {
        if (!enabled(db)) return
        ids.forEach { db.messageDao().raiseStatus(it.joinToString("") { b -> "%02x".format(b) }, MessageStatus.READ.code) }
    }
}
