// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.e2e.AppMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitReplyTest {
    @Test fun sans_reponse_decoupe_ordinaire() =
        assertEquals(listOf("abc", "de"), PostOffice.splitReply("abcde", 3, null))

    @Test fun la_premiere_partie_d_une_reponse_laisse_place_a_la_citation() {
        val max = AppMessage.ID_BYTES + 4
        val parts = PostOffice.splitReply("a".repeat(10), max, "cafe")
        assertEquals(4, parts[0].length)
        assertEquals(10, parts.sumOf { it.length })
        assertTrue(parts.drop(1).all { it.length <= max })
    }

    @Test fun une_courte_reponse_tient_en_une_partie() =
        assertEquals(listOf("oui"), PostOffice.splitReply("oui", AppMessage.MAX_TEXT_BYTES, "cafe"))
}
