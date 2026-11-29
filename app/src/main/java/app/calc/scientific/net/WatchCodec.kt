// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Liste des boîtes surveillées, telle que la boîte de dépôt la garde pour la réception app verrouillée.
 *
 * - v1 : `n ‖ n×(boîte (32) ‖ depuis (8))`.
 * - v2 : `-2 ‖ n ‖ n×(boîte ‖ depuis ‖ partagée (1) ‖ [jeton (16)])`, pour les boîtes de groupe.
 *
 * L'ancien format se relit toujours : une mise à jour ne perd pas les boîtes déjà surveillées.
 */
object WatchCodec {
    private const val V2 = -2

    fun encode(watches: List<Watch>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(V2)
            d.writeInt(watches.size)
            watches.forEach { w ->
                d.write(w.box)
                d.writeLong(w.sinceMs)
                d.writeBoolean(w.shared)
                if (w.shared) d.write(requireNotNull(w.token) { "boîte partagée sans jeton" })
            }
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): List<Watch> = runCatching {
        DataInputStream(bytes.inputStream()).use { d ->
            val first = d.readInt()
            if (first == V2) {
                List(d.readInt()) {
                    val box = ByteArray(32).also { d.readFully(it) }
                    val since = d.readLong()
                    val shared = d.readBoolean()
                    val token = if (shared) ByteArray(16).also { d.readFully(it) } else null
                    Watch(box, since, shared, token)
                }
            } else {
                List(first) { Watch(ByteArray(32).also { b -> d.readFully(b) }, d.readLong()) }
            }
        }
    }.getOrDefault(emptyList())
}
