// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import kotlinx.coroutines.CompletableDeferred

/**
 * Lot de relève LARGE d'une pièce jointe (E27), envoyé avec [surbs] SURB.
 *
 * La réplique consomme les SURB dans l'ordre de la liste, en suivant l'ordre de dépôt de la boîte,
 * et un blob LARGE prend un SURB à lui seul. Les réponses reviennent dans le désordre (délais du
 * mélange), mais chacune revient sur un SURB de rang connu : le dernier blob de la réponse de rang
 * le plus élevé est le curseur exact du lot suivant (`buildFetchAfter`), sans aucun doublon.
 * Une réponse perdue laisse un trou que la relève comble en repartant du début.
 */
class LargeRound(val surbs: Int, private val onBlob: (blob: ByteArray, id: ByteArray) -> Unit) {
    /** Terminé à la réponse finale (`more = false`) ou quand chaque SURB a répondu. */
    val done = CompletableDeferred<Unit>()
    private var replies = 0
    private var bestRank = -1
    @Volatile var cursor: ByteArray? = null; private set
    /** La dernière réponse annonce une suite (relève à reprendre après [cursor]). */
    @Volatile var more = false; private set
    /** Au moins une réponse est revenue. */
    @Volatile var answered = false; private set

    /** Réponse revenue sur le SURB de rang [rank] (0 = premier de la liste). */
    @Synchronized
    fun reply(rank: Int, blobs: List<Pair<ByteArray, ByteArray>>, more: Boolean) {
        answered = true
        this.more = more
        blobs.forEach { (b, id) -> runCatching { onBlob(b, id) } }
        if (blobs.isNotEmpty() && rank > bestRank) { bestRank = rank; cursor = blobs.last().second }
        if (++replies >= surbs || !more) done.complete(Unit)
    }
}
