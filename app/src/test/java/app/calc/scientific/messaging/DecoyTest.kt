// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoyTest {
    private val h = 3_600_000L
    private val now = 1_800_000_000_000L

    @Test fun conversations_credibles_et_datees_dans_le_passe() {
        val convs = Decoy.script(now)
        assertTrue(convs.size >= 4)
        convs.forEach { c ->
            assertTrue(c.messages.isNotEmpty())
            assertTrue(c.messages.all { it.time < now })
            assertEquals(c.messages.sortedBy { it.time }, c.messages)
            assertTrue("les deux parlent", c.messages.any { it.mine } || c.messages.size == 1)
        }
        // La plus récente date de moins d'une heure : l'espace a l'air utilisé.
        assertTrue(convs.maxOf { c -> c.messages.last().time } > now - h)
    }

    @Test fun rafraichi_quand_les_conversations_ont_vieilli() {
        assertFalse(Decoy.stale(now - 47 * h, now))
        assertTrue(Decoy.stale(now - 49 * h, now))
        assertTrue(Decoy.stale(null, now))
    }

    @Test fun messages_de_relance_recents_et_varies() {
        val a = Decoy.followUp(0, now)
        val b = Decoy.followUp(1, now)
        assertTrue(a.isNotEmpty())
        assertTrue(a.all { it.time in (now - 6 * h) until now })
        assertEquals(a.sortedBy { it.time }, a)
        assertTrue(a.map { it.body } != b.map { it.body })
    }

    @Test fun aucun_emoji() {
        val all = Decoy.script(now).flatMap { it.messages } + (0 until 10).flatMap { Decoy.followUp(it, now) }
        assertTrue(all.none { m -> m.body.any { Character.getType(it) == Character.SURROGATE.toInt() || it.code in 0x2600..0x27BF } })
    }
}
