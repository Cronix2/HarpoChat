// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import android.media.MediaDataSource

/** Vidéo lue depuis la mémoire par `MediaExtractor`, `MediaPlayer` ou `MediaMetadataRetriever` : rien sur le disque. */
class MemorySource(private val data: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= data.size) return -1
        val n = minOf(size.toLong(), data.size - position).toInt()
        System.arraycopy(data, position.toInt(), buffer, offset, n)
        return n
    }

    override fun getSize(): Long = data.size.toLong()

    /** Les octets appartiennent à l'appelant, qui les efface. */
    override fun close() = Unit
}
