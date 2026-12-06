// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import android.accessibilityservice.AccessibilityServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpyWatchTest {
    private fun svc(reader: Boolean) = SpyWatch.Service("p", "Service", reader)

    @Test fun aucun_service() = assertEquals(SpyWatch.Level.NONE, SpyWatch.level(emptyList(), obscured = false))

    @Test fun lecteur_d_ecran_signale_en_douceur() =
        assertEquals(SpyWatch.Level.READER, SpyWatch.level(listOf(svc(true)), obscured = false))

    @Test fun service_inconnu_en_alerte_meme_avec_un_lecteur() =
        assertEquals(SpyWatch.Level.ALERT, SpyWatch.level(listOf(svc(true), svc(false)), obscured = false))

    @Test fun touche_a_travers_une_superposition_en_alerte() =
        assertEquals(SpyWatch.Level.ALERT, SpyWatch.level(emptyList(), obscured = true))

    @Test fun lecteur_reconnu_a_son_retour_vocal_ou_braille_ou_a_sa_declaration() {
        assertTrue(SpyWatch.isReader(AccessibilityServiceInfo.FEEDBACK_SPOKEN, tool = false))
        assertTrue(SpyWatch.isReader(AccessibilityServiceInfo.FEEDBACK_BRAILLE, tool = false))
        assertTrue(SpyWatch.isReader(AccessibilityServiceInfo.FEEDBACK_GENERIC, tool = true))
        assertFalse(SpyWatch.isReader(AccessibilityServiceInfo.FEEDBACK_GENERIC, tool = false))
        assertFalse(SpyWatch.isReader(AccessibilityServiceInfo.FEEDBACK_HAPTIC or AccessibilityServiceInfo.FEEDBACK_VISUAL, tool = false))
    }
}
