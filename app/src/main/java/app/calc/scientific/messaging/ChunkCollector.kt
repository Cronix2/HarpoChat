// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

/**
 * Morceaux d'une photo relevés dans sa boîte éphémère : un par index, jusqu'à [expected].
 *
 * Les réponses d'un même lot de relève arrivent dans le désordre (délais du mélange). Le lot
 * suivant reprend après l'id du morceau d'index le plus haut vu dans ce lot : si ce n'était pas
 * le plus récent côté réplique, on ne reçoit que des doublons, jamais de trou.
 */
class ChunkCollector(val expected: Int, private val indexOf: (ByteArray) -> Int?) {
    private val byIndex = arrayOfNulls<ByteArray>(expected)
    private var cursorIndex = -1
    private var cursor: ByteArray? = null

    var count = 0; private set
    /** Morceaux nouveaux depuis le début du lot courant. */
    var batchNew = 0; private set
    val complete get() = count == expected

    /** Ajoute un morceau reçu (id propre à la réplique) ; true s'il était nouveau. */
    @Synchronized
    fun add(blob: ByteArray, id: ByteArray): Boolean {
        val i = runCatching { indexOf(blob) }.getOrNull() ?: return false
        if (i !in 0 until expected) return false
        if (i > cursorIndex) { cursorIndex = i; cursor = id }
        if (byIndex[i] != null) return false
        byIndex[i] = blob
        count++
        batchNew++
        return true
    }

    @Synchronized fun batchCursor(): ByteArray? = cursor

    @Synchronized
    fun newBatch() {
        cursorIndex = -1; cursor = null; batchNew = 0
    }

    @Synchronized fun missing(): List<Int> = byIndex.indices.filter { byIndex[it] == null }

    /** Morceaux dans l'ordre des index (seulement des morceaux présents). */
    @Synchronized fun chunks(): List<ByteArray> = byIndex.filterNotNull()
}
