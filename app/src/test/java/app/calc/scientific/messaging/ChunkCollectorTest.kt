// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkCollectorTest {
    /** Morceau factice : son premier octet est son index. */
    private fun chunk(i: Int) = byteArrayOf(i.toByte(), 42)
    private fun id(n: Int) = ByteArray(16) { n.toByte() }
    private fun collector(n: Int = 4) = ChunkCollector(n) { b -> b[0].toInt() }

    @Test fun `complet quand tous les index sont là, dans l'ordre`() {
        val c = collector()
        listOf(2, 0, 3, 1).forEach { assertTrue(c.add(chunk(it), id(it))) }
        assertTrue(c.complete)
        assertEquals(listOf(0, 1, 2, 3), c.chunks().map { it[0].toInt() })
    }

    @Test fun `les doublons et les index hors limite sont écartés`() {
        val c = collector()
        assertTrue(c.add(chunk(1), id(1)))
        assertFalse(c.add(chunk(1), id(9)))
        assertFalse(c.add(chunk(7), id(7)))
        assertFalse(ChunkCollector(4) { null }.add(chunk(0), id(0)))
        assertEquals(1, c.count)
        assertEquals(listOf(0, 2, 3), c.missing())
        assertFalse(c.complete)
    }

    @Test fun `le curseur du lot est l'id du morceau d'index le plus haut`() {
        val c = collector(8)
        assertNull(c.batchCursor())
        c.add(chunk(3), id(30)); c.add(chunk(5), id(50)); c.add(chunk(4), id(40))
        assertArrayEquals(id(50), c.batchCursor())
        assertEquals(3, c.batchNew)
        c.newBatch()
        assertNull(c.batchCursor())
        assertEquals(0, c.batchNew)
        // Un doublon ne compte pas comme nouveau, mais peut servir de curseur.
        c.add(chunk(5), id(51))
        assertEquals(0, c.batchNew)
        assertArrayEquals(id(51), c.batchCursor())
    }
}
