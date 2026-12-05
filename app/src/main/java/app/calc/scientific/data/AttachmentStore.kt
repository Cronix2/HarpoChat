// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import androidx.room.withTransaction

/**
 * Octets d'une pièce jointe dans la base chiffrée. Jusqu'à 1 Mio (photos, vocaux) : dans sa ligne ;
 * au-delà (vidéos) : en parts de 1 Mio, car une ligne Android ne doit pas dépasser 2 Mo.
 */
object AttachmentStore {
    const val PART = 1 shl 20

    /** Range [data] pour [messageId] (la ligne de la pièce jointe existe déjà). */
    suspend fun put(db: AppDatabase, messageId: String, data: ByteArray) = db.withTransaction {
        val dao = db.attachmentDao()
        dao.deleteParts(messageId, PART_PLAIN)
        if (data.size <= PART) {
            dao.setDataOnly(messageId, data)
        } else {
            dao.clearData(messageId)
            var i = 0
            while (i * PART < data.size) {
                dao.insertPart(AttachmentPartEntity(messageId, PART_PLAIN, i, data.copyOfRange(i * PART, minOf(data.size, (i + 1) * PART))))
                i++
            }
        }
    }

    /** Octets de [messageId], ou null s'ils ne sont pas (encore) là. */
    suspend fun get(db: AppDatabase, messageId: String): ByteArray? {
        val dao = db.attachmentDao()
        dao.data(messageId)?.let { return it }
        val parts = dao.parts(messageId, PART_PLAIN)
        if (parts.isEmpty()) return null
        val out = ByteArray(parts.sumOf { it.data.size })
        var p = 0
        for (part in parts) { System.arraycopy(part.data, 0, out, p, part.data.size); p += part.data.size }
        return out
    }
}
