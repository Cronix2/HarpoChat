// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ChatDatesTest {
    private val utc = TimeZone.getTimeZone("UTC")
    // Dimanche 6 décembre 2026, 15:03 UTC.
    private val now = 1_796_569_380_000L
    private val h = 3_600_000L
    private val day = 24 * h

    private fun label(t: Long) = ChatDates.dayLabel(t, now, utc)

    @Test fun aujourd_hui_et_hier() {
        assertEquals("Aujourd'hui", label(now - 2 * h))
        assertEquals("Hier", label(now - day))
    }

    @Test fun jour_de_la_semaine_dans_les_7_derniers_jours() {
        assertEquals("Jeudi", label(now - 3 * day))
        assertEquals("Lundi", label(now - 6 * day))
    }

    @Test fun date_au_dela_puis_annee_si_differente() {
        assertEquals("29 novembre", label(now - 7 * day))
        assertEquals("6 décembre 2025", label(now - 365 * day))
    }

    @Test fun meme_jour() {
        assertTrue(ChatDates.sameDay(now, now - 2 * h, utc))
        assertFalse(ChatDates.sameDay(now, now - 16 * h, utc))
    }

    @Test fun date_complete() = assertEquals("dimanche 6 décembre 2026 à 15:03", ChatDates.full(now, utc))
}
