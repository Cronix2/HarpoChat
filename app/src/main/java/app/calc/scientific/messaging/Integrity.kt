// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.hex

/**
 * Intégrité visible (choix du porteur du projet, 2026-12-06 : « rejets et pertes »).
 *
 * - **Rejet** : un blob de la boîte d'un contact dont l'enveloppe ne s'ouvre pas, ou que la session
 *   Olm refuse, a été modifié en chemin ou ne vient pas du contact. Il n'est jamais affiché ; une
 *   ligne système le signale, au plus une par heure et par conversation (un nœud qui enverrait du
 *   bruit en boucle ne peut pas noyer la conversation).
 * - **Perte** : un message privé envoyé mais jamais remis est signalé sous la bulle, après un jour
 *   (« pas encore remis »), puis après 7 jours, la durée de conservation des boîtes (« non remis »).
 */
object Integrity {
    /** Corps et auteur de la ligne système d'un rejet. */
    const val REJECTED = "integrity:rejected"
    const val SENDER = Deletions.SYSTEM + "net"

    const val STATUS_SENT = 1
    const val STATUS_DELIVERED = 2
    const val STATUS_READ = 3

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    /** Nouvelle ligne de rejet ? Pas si la précédente date de moins d'une heure (horloge reculée : oui). */
    fun shouldNotify(lastAt: Long?, now: Long): Boolean = lastAt == null || now < lastAt || now - lastAt >= HOUR

    /** Mention sous un message privé que j'ai envoyé, ou null s'il n'y a rien à signaler. */
    fun deliveryNote(status: Int, sentAt: Long, now: Long): String? = when {
        status != STATUS_SENT -> null
        now - sentAt >= 7 * DAY -> "non remis"
        now - sentAt >= DAY -> "pas encore remis"
        else -> null
    }

    /** Blob rejeté sur la boîte du contact [threadId] : ligne système si la dernière date de plus d'une heure. */
    suspend fun rejected(db: AppDatabase, threadId: String, now: Long, expiresAt: Long?) {
        val dao = db.messageDao()
        if (!shouldNotify(dao.lastTimeFrom(threadId, SENDER), now)) return
        dao.insertIfAbsent(MessageEntity(Crypto.random(16).hex(), threadId, SENDER, REJECTED, now, STATUS_DELIVERED, expiresAt))
    }
}
