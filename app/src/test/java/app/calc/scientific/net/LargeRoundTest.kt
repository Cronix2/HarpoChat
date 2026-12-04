// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeRoundTest {
    private fun id(n: Int) = ByteArray(16) { n.toByte() }
    private fun blob(n: Int) = byteArrayOf(n.toByte())

    @Test fun `le curseur est le dernier blob de la réponse revenue sur le SURB de rang le plus élevé`() {
        val got = ArrayList<Int>()
        val r = LargeRound(surbs = 4) { b, _ -> got += b[0].toInt() }
        assertNull(r.cursor)
        // Réponses dans le désordre (délais du mélange).
        r.reply(2, listOf(blob(12) to id(12)), more = true)
        r.reply(0, listOf(blob(10) to id(10)), more = true)
        r.reply(1, listOf(blob(11) to id(11)), more = true)
        assertArrayEquals(id(12), r.cursor)
        assertFalse(r.done.isCompleted)
        // Une réponse groupée : son dernier blob.
        r.reply(3, listOf(blob(13) to id(13), blob(14) to id(14)), more = true)
        assertArrayEquals(id(14), r.cursor)
        assertTrue(r.done.isCompleted) // chaque SURB a répondu
        assertEquals(listOf(12, 10, 11, 13, 14), got)
    }

    @Test fun `la réponse finale termine le lot, les retardataires sont encore reçus`() {
        val got = ArrayList<Int>()
        val r = LargeRound(surbs = 16) { b, _ -> got += b[0].toInt() }
        r.reply(1, listOf(blob(1) to id(1)), more = false)
        assertTrue(r.done.isCompleted)
        r.reply(0, listOf(blob(0) to id(0)), more = true)
        assertEquals(listOf(1, 0), got)
        assertArrayEquals(id(1), r.cursor)
    }

    @Test fun `une réponse vide ne déplace pas le curseur`() {
        val r = LargeRound(surbs = 2) { _, _ -> }
        r.reply(0, listOf(blob(5) to id(5)), more = true)
        r.reply(1, emptyList(), more = false)
        assertArrayEquals(id(5), r.cursor)
    }
}
