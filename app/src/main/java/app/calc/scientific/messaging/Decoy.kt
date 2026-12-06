// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.withTransaction
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.KvEntity
import app.calc.scientific.data.MessageEntity
import java.util.UUID

/**
 * Espace factice ouvert par le code leurre (décision du porteur du projet, 2026-12-06).
 *
 * Quatre conversations banales, générées sur le téléphone à la première ouverture, avec des contacts
 * qui ont une vraie session Olm vers un compte jetable : l'envoi marche comme d'habitude, mais rien
 * ne quitte le téléphone (lien hors ligne). Quand elles ont vieilli de plus de deux jours, quelques
 * messages récents s'ajoutent à l'ouverture, pour que l'espace ait l'air utilisé.
 */
object Decoy {
    data class Line(val mine: Boolean, val body: String, val time: Long)
    data class Conversation(val verified: Boolean, val messages: List<Line>)

    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN
    private const val DAY = 24 * HOUR
    private const val KEY_SEEDED = "decoy_seeded"
    private const val KEY_FOLLOW = "decoy_follow"

    /** Conversations de départ, datées par rapport à [now]. */
    fun script(now: Long): List<Conversation> {
        fun conv(verified: Boolean, end: Long, vararg lines: Pair<Boolean, String>): Conversation {
            // Une réplique toutes les 4 minutes environ, la dernière à [end].
            val n = lines.size
            return Conversation(verified, lines.mapIndexed { i, (mine, body) -> Line(mine, body, end - (n - 1 - i) * 4 * MIN) })
        }
        return listOf(
            conv(
                true, now - 35 * MIN,
                false to "Tu es toujours partant pour ce soir ?",
                true to "Oui, vers 20 h ça te va ?",
                false to "Parfait. Je ramène le dessert.",
                true to "Top, à tout à l'heure"
            ),
            conv(
                true, now - 3 * HOUR,
                false to "Tu as les notes du cours de mardi ?",
                true to "Oui, je te les envoie ce soir.",
                false to "Merci, tu me sauves."
            ),
            conv(
                false, now - DAY - 2 * HOUR,
                true to "Footing dimanche matin ?",
                false to "Si il ne pleut pas, 9 h au parc.",
                true to "Ça marche."
            ),
            conv(
                false, now - 4 * DAY,
                false to "Merci encore pour hier, c'était super.",
                true to "Avec plaisir, on remet ça bientôt."
            )
        )
    }

    /** Les conversations ont-elles vieilli au point d'avoir l'air abandonnées ? */
    fun stale(newest: Long?, now: Long): Boolean = newest == null || now - newest > 2 * DAY

    private val FOLLOW_UPS = listOf(
        listOf(false to "Tu passes quand tu veux pour récupérer ton livre.", true to "Demain en fin de journée, ça te va ?", false to "Oui, je serai là."),
        listOf(true to "Tu as vu le mail pour la réunion ?", false to "Pas encore, je regarde.", false to "C'est bon pour moi jeudi."),
        listOf(false to "On se fait un ciné ce week-end ?", true to "Bonne idée, samedi soir ?"),
        listOf(true to "Je suis en retard de 10 minutes, désolé.", false to "Pas de souci, je prends un café en attendant."),
        listOf(false to "Tu peux me rappeler le nom du restaurant ?", true to "Le petit italien près de la gare.", false to "Merci !")
    )

    /** Échange récent n° [index] (relance), dans les dernières heures avant [now]. */
    fun followUp(index: Int, now: Long): List<Line> {
        val lines = FOLLOW_UPS[Math.floorMod(index, FOLLOW_UPS.size)]
        val end = now - (20 + 15 * Math.floorMod(index, 4)) * MIN
        return lines.mapIndexed { i, (mine, body) -> Line(mine, body, end - (lines.size - 1 - i) * 5 * MIN) }
    }

    /** À l'ouverture de l'espace factice : le garnir la première fois, puis le rafraîchir s'il a vieilli. */
    suspend fun prepare(post: PostOffice, db: AppDatabase, now: Long) {
        val kv = db.kvDao()
        if (kv.get(KEY_SEEDED) == null) {
            val threads = script(now).map { c -> post.createLocalContact(c.verified) to c }
            db.withTransaction {
                threads.forEach { (thread, c) -> c.messages.forEach { insert(db, thread, it, read = it !== c.messages.last() || it.mine) } }
                kv.put(KvEntity(KEY_SEEDED, now.toString()))
            }
            return
        }
        val newest = db.messageDao().newestTime()
        if (!stale(newest, now)) return
        val thread = db.threadDao().contactThreadIds().randomOrNull() ?: return
        val index = kv.get(KEY_FOLLOW)?.toIntOrNull() ?: 0
        db.withTransaction {
            val lines = followUp(index, now)
            lines.forEach { insert(db, thread, it, read = it !== lines.last() || it.mine) }
            kv.put(KvEntity(KEY_FOLLOW, (index + 1).toString()))
        }
    }

    /** Message rangé tel qu'il le serait après un vrai échange : remis (les miens), lu ou non (les siens). */
    private suspend fun insert(db: AppDatabase, thread: String, l: Line, read: Boolean) {
        val status = if (l.mine) 2 else if (read) 3 else 2
        db.messageDao().insert(MessageEntity(UUID.randomUUID().toString(), thread, if (l.mine) "me" else "peer", l.body, l.time, status))
    }
}
