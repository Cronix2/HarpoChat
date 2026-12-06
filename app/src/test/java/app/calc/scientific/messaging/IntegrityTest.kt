// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntegrityTest {
    private val h = 3_600_000L
    private val t0 = 1_800_000_000_000L

    @Test fun premiere_alerte_toujours_affichee() = assertTrue(Integrity.shouldNotify(null, t0))

    @Test fun une_seule_ligne_par_heure() {
        assertFalse(Integrity.shouldNotify(t0, t0 + h - 1))
        assertTrue(Integrity.shouldNotify(t0, t0 + h))
    }

    @Test fun horloge_reculee_ne_bloque_pas_les_alertes() = assertTrue(Integrity.shouldNotify(t0, t0 - 10 * h))

    @Test fun remis_ou_lu_rien_a_signaler() {
        assertNull(Integrity.deliveryNote(Integrity.STATUS_DELIVERED, t0, t0 + 30 * 24 * h))
        assertNull(Integrity.deliveryNote(Integrity.STATUS_READ, t0, t0 + 30 * 24 * h))
    }

    @Test fun envoye_depuis_moins_d_un_jour_rien_a_signaler() =
        assertNull(Integrity.deliveryNote(Integrity.STATUS_SENT, t0, t0 + 24 * h - 1))

    @Test fun envoye_depuis_un_jour_pas_encore_remis() =
        assertEquals("pas encore remis", Integrity.deliveryNote(Integrity.STATUS_SENT, t0, t0 + 24 * h))

    @Test fun envoye_depuis_sept_jours_non_remis() =
        assertEquals("non remis", Integrity.deliveryNote(Integrity.STATUS_SENT, t0, t0 + 7 * 24 * h))
}
