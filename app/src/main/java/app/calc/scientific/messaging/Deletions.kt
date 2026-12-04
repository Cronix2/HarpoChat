// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.data.SeenBlobEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.hex
import app.calc.scientific.ui.MessageStatus

/**
 * Suppression chez les deux et signalement des captures (note 2026-12-04-suppression-captures-design.md).
 * À appeler dans la transaction du message reçu.
 */
object Deletions {
    /** Corps des lignes système de capture (affichées avec le nom de leur auteur). */
    const val CAPTURE_SCREENSHOT = "capture:screenshot"
    const val CAPTURE_RECORDING = "capture:recording"
    /** Préfixe de l'auteur d'une ligne système : « sys:peer », « sys:me », « sys:rank:2 ». */
    const val SYSTEM = "sys:"

    /**
     * Suppression reçue de [sender] : seuls ses propres messages du fil disparaissent. Les id sont
     * notés, au cas où le message visé arriverait après sa suppression.
     */
    suspend fun apply(db: AppDatabase, threadId: String, sender: String, ids: List<String>, now: Long) {
        db.messageDao().deleteFrom(threadId, sender, ids)
        ids.forEach { db.olmDao().markSeen(SeenBlobEntity(key(threadId, sender, it), now)) }
        db.attachmentDao().purgeOrphans()
    }

    /** Le message [id] de [sender] a-t-il été supprimé avant d'arriver ? */
    suspend fun tombstoned(db: AppDatabase, threadId: String, sender: String, id: String): Boolean =
        db.olmDao().seen(key(threadId, sender, id))

    /** Suppression sur ce téléphone seulement : message, photo, et envoi en attente. */
    suspend fun deleteLocal(db: AppDatabase, messageId: String) {
        db.outboxDao().deleteForMessage(messageId)
        db.messageDao().delete(messageId)
        db.attachmentDao().purgeOrphans()
    }

    /** Signalement de capture reçu de [sender] (« peer » ou « rank:N ») : ligne système, une fois. */
    suspend fun storeCapture(db: AppDatabase, threadId: String, sender: String, m: AppMessage.Capture, now: Long, ttlSeconds: Long): Boolean {
        val row = MessageEntity(
            m.id.hex(), threadId, SYSTEM + sender, if (m.kind == AppMessage.Capture.RECORDING) CAPTURE_RECORDING else CAPTURE_SCREENSHOT,
            minOf(m.sentAt, now), MessageStatus.DELIVERED.code, if (ttlSeconds > 0) now + ttlSeconds * 1000 else null
        )
        return db.messageDao().insertIfAbsent(row) != -1L
    }

    private fun key(threadId: String, sender: String, id: String) = "del:$threadId:$sender:$id"
}
