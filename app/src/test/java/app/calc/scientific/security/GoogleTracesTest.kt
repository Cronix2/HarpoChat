// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleTracesTest {
    @Test fun traces_de_l_ancien_scanner_reconnues() {
        assertTrue(GoogleTraces.isTrace("com.google.android.datatransport.events"))
        assertTrue(GoogleTraces.isTrace("com.google.android.datatransport.events-journal"))
        assertTrue(GoogleTraces.isTrace("com.google.mlkit.internal.xml"))
    }

    @Test fun nos_fichiers_ne_sont_pas_touches() {
        assertFalse(GoogleTraces.isTrace("calc_cache.db"))
        assertFalse(GoogleTraces.isTrace("calc_settings.xml"))
        assertFalse(GoogleTraces.isTrace("calc_inactivity.xml"))
    }
}
