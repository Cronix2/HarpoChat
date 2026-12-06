// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttemptGuardTest {
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L

    @Test fun quatre_essais_rates_sans_blocage() {
        var s = AttemptGuard.State()
        repeat(4) { s = AttemptGuard.failed(s, t0) }
        assertFalse(AttemptGuard.blocked(s, t0))
    }

    @Test fun blocage_progressif() {
        var s = AttemptGuard.State()
        repeat(5) { s = AttemptGuard.failed(s, t0) }
        assertTrue(AttemptGuard.blocked(s, t0 + min - 1))
        assertFalse(AttemptGuard.blocked(s, t0 + min))
        s = AttemptGuard.failed(s, t0 + min)
        assertTrue(AttemptGuard.blocked(s, t0 + min + 5 * min - 1))
        assertFalse(AttemptGuard.blocked(s, t0 + 6 * min))
        s = AttemptGuard.failed(s, t0 + 6 * min)
        assertEquals(15 * min, s.blockedUntil - (t0 + 6 * min))
        s = AttemptGuard.failed(s, t0 + 30 * min)
        assertEquals(60 * min, s.blockedUntil - (t0 + 30 * min))
        s = AttemptGuard.failed(s, t0 + 100 * min)
        assertEquals(60 * min, s.blockedUntil - (t0 + 100 * min))
    }

    @Test fun bon_code_remet_a_zero() {
        var s = AttemptGuard.State()
        repeat(7) { s = AttemptGuard.failed(s, t0) }
        s = AttemptGuard.succeeded()
        assertEquals(0, s.failures)
        assertFalse(AttemptGuard.blocked(s, t0))
    }

    @Test fun horloge_reculee_reste_bloquee() {
        var s = AttemptGuard.State()
        repeat(5) { s = AttemptGuard.failed(s, t0) }
        // Reculer l'heure du téléphone ne lève pas le blocage.
        assertTrue(AttemptGuard.blocked(s, t0 - 24 * 60 * min))
    }

    @Test fun option_desactivee_jamais_bloque() {
        var s = AttemptGuard.State()
        repeat(20) { s = AttemptGuard.failed(s, t0) }
        assertFalse(AttemptGuard.blocked(s, t0, enabled = false))
    }
}
