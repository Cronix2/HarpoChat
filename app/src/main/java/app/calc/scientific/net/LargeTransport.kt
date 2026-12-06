// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import app.calc.scientific.messaging.ChunkCollector

/**
 * Transport des morceaux d'une pièce jointe (paquets LARGE) dans une boîte éphémère dérivée de
 * `box` (le secret de la pièce jointe) et de `epoch`. Implémenté par [MeshClient].
 */
interface LargeTransport {
    /** Dépose chaque blob sur chaque réplique ; rend la main quand toutes les copies sont parties. */
    suspend fun putLarge(box: ByteArray, epoch: Long, blobs: List<ByteArray>, slow: Boolean = false)

    /**
     * Relève la boîte jusqu'à ce que [collector] soit complet, ou abandonne (aucun progrès).
     * [onProgress] reçoit le nombre de morceaux réunis. Rend vrai si la collecte est complète.
     */
    suspend fun fetchLarge(box: ByteArray, epoch: Long, collector: ChunkCollector, onProgress: (Int) -> Unit): Boolean

    /**
     * Index des morceaux présents sur les répliques, par une relève « en-têtes seulement » (E28,
     * nœuds v0.5.0) : quelques octets par morceau au lieu du morceau entier. Null si une réplique ne
     * répond pas (nœud plus ancien) : l'appelant revient alors à [fetchLarge].
     */
    suspend fun presentChunks(box: ByteArray, epoch: Long): Set<Int>? = null
}
