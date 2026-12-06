// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InactivityTest {
    private val day = 86_400_000L
    private val t0 = 20_000 * day + 5_000 // un instant quelconque

    @Test fun desactive_jamais_d_effacement() = assertFalse(Inactivity.expired(lastUnlockMs = t0, days = 0, nowMs = t0 + 400 * day))

    @Test fun juste_avant_le_delai() = assertFalse(Inactivity.expired(t0, 7, t0 + 7 * day - 1))

    @Test fun au_dela_du_delai() = assertTrue(Inactivity.expired(t0, 7, t0 + 7 * day))

    @Test fun trente_et_quatre_vingt_dix_jours() {
        assertFalse(Inactivity.expired(t0, 30, t0 + 29 * day))
        assertTrue(Inactivity.expired(t0, 30, t0 + 31 * day))
        assertFalse(Inactivity.expired(t0, 90, t0 + 89 * day))
        assertTrue(Inactivity.expired(t0, 90, t0 + 90 * day))
    }

    @Test fun horloge_reculee_rien() = assertFalse(Inactivity.expired(t0, 7, t0 - 30 * day))

    @Test fun jamais_deverrouille_rien() = assertFalse(Inactivity.expired(lastUnlockMs = 0, days = 7, nowMs = t0))

    @Test fun delais_proposes() = assertEquals(listOf(0, 7, 30, 90), Inactivity.CHOICES)

    @Test fun date_arrondie_au_jour() = assertEquals(20_000 * day, Inactivity.roundToDay(t0))
}
