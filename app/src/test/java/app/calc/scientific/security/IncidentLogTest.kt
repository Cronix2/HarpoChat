// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class IncidentLogTest {
    private val t0 = 1_800_000_000_000L

    @Test fun un_incident_garde_le_lieu_le_type_et_un_detail_court() {
        val i = IncidentLog.of(t0, "envoi", IOException("lien fermé\npar le nœud " + "x".repeat(300)))
        assertEquals("envoi", i.where)
        assertEquals("IOException", i.kind)
        assertFalse(i.detail.contains('\n'))
        assertTrue(i.detail.length <= IncidentLog.DETAIL_MAX)
        assertTrue(i.detail.startsWith("lien fermé par le nœud"))
    }

    @Test fun une_longue_suite_hexadecimale_est_masquee() {
        // Une clé ou un identifiant ne doit pas finir dans le journal.
        val i = IncidentLog.of(t0, "relève", IllegalStateException("boîte 9f86d081884c7d659a2feaa0c55ad015 absente"))
        assertEquals("boîte … absente", i.detail)
    }

    @Test fun la_meme_erreur_repetee_n_ajoute_pas_de_ligne() {
        val a = IncidentLog.of(t0, "lien", IOException("coupé"))
        val b = IncidentLog.of(t0 + 5_000, "lien", IOException("coupé"))
        val log = IncidentLog.append(IncidentLog.append(emptyList(), a), b)
        assertEquals(1, log.size)
        assertEquals(2, log[0].count)
        assertEquals(t0 + 5_000, log[0].time)
    }

    @Test fun une_autre_erreur_ajoute_une_ligne() {
        val log = IncidentLog.append(IncidentLog.append(emptyList(), IncidentLog.of(t0, "lien", IOException("coupé"))), IncidentLog.of(t0 + 1, "envoi", IOException("coupé")))
        assertEquals(listOf("lien", "envoi"), log.map { it.where })
    }

    @Test fun seules_les_50_dernieres_sont_gardees() {
        var log = emptyList<Incident>()
        repeat(60) { log = IncidentLog.append(log, IncidentLog.of(t0 + it, "lieu $it", IOException("e"))) }
        assertEquals(IncidentLog.MAX, log.size)
        assertEquals("lieu 10", log.first().where)
        assertEquals("lieu 59", log.last().where)
    }

    @Test fun encodage_aller_retour() {
        val log = listOf(
            Incident(t0, "envoi", "IOException", "tab\tet ligne", 3),
            Incident(t0 + 1, "relève", "FfiException", "", 1)
        )
        val back = IncidentLog.decode(IncidentLog.encode(log))
        assertEquals(2, back.size)
        assertEquals(Incident(t0, "envoi", "IOException", "tab et ligne", 3), back[0])
        assertEquals(log[1], back[1])
    }

    @Test fun texte_illisible_donne_un_journal_vide() {
        assertTrue(IncidentLog.decode(null).isEmpty())
        assertTrue(IncidentLog.decode("n'importe quoi").isEmpty())
    }

    @Test fun rapport_a_copier() {
        val log = listOf(Incident(t0, "envoi", "IOException", "coupé", 2))
        val text = IncidentLog.report(log, "1.4.0", "v0.5.0", java.util.TimeZone.getTimeZone("UTC"))
        assertTrue(text.startsWith("Version 1.4.0, noyau v0.5.0"))
        assertTrue(text.contains("2027-01-15 08:00:00  envoi  IOException ×2  coupé"))
    }

    @Test fun app_verrouillee_les_incidents_attendent_la_session() {
        Incidents.clear()
        Incidents.record("relève", IOException("coupé"), now = t0)
        Incidents.record("relève", IOException("coupé"), now = t0 + 1)
        val got = ArrayList<Incident>()
        Incidents.attach { got += it }
        assertEquals(1, got.size)
        assertEquals(2, got[0].count)
        Incidents.record("envoi", IOException("refusé"), now = t0 + 2)
        assertEquals(2, got.size)
        Incidents.detach()
        Incidents.record("envoi", IOException("refusé"), now = t0 + 3)
        assertEquals(2, got.size)
        // L'effacement vide aussi ce qui attendait en mémoire.
        Incidents.clear()
        Incidents.attach { got += it }
        assertEquals(2, got.size)
        Incidents.clear()
    }
}
