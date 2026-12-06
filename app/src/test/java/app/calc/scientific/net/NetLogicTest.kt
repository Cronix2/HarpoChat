// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import app.calc.scientific.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class NetLogicTest {

    @Test fun `le bloc d'amorçage embarqué se révèle en CBOR v1`() {
        val cbor = Roots.reveal(BuildConfig.LAYOUT_TABLE)
        // { "v": 1, "roots": [...] } : map(2), texte "v", entier 1, texte "roots"
        assertEquals("a2617601", cbor.copyOfRange(0, 4).hex())
        assertEquals("roots", String(cbor, 5, 5))
    }

    @Test fun `aucune adresse ne se lit en clair dans le bloc obscurci`() {
        val raw = java.util.Base64.getDecoder().decode(BuildConfig.LAYOUT_TABLE)
        assertFalse(String(raw, Charsets.ISO_8859_1).contains("wss://"))
    }

    @Test fun `les intervalles de Poisson ont la bonne moyenne`() {
        val r = Random(42)
        val n = 20_000
        val mean = (1..n).sumOf { CoverSchedule.nextDelayMs(0.5, r.nextDouble()) } / n.toDouble()
        assertEquals(2000.0, mean, 60.0) // λ = 0,5/s → 2 s en moyenne
    }

    @Test fun `un tirage limite ne donne pas un intervalle infini`() {
        assertTrue(CoverSchedule.nextDelayMs(0.5, 1.0) < Long.MAX_VALUE / 2)
        assertEquals(0L, CoverSchedule.nextDelayMs(0.5, 0.0))
    }

    @Test fun `un loop revenu donne un aller-retour, un loop inconnu est ignoré`() {
        val t = LoopTracker()
        t.onSent("a", now = 1_000, routeDelaysMs = 200, nodesExceptGateway = listOf("n1"))
        assertFalse(t.onReturned("zz", 1_100))
        assertTrue(t.onReturned("a", 1_450))
        assertEquals(450L, t.medianRttMs())
        assertFalse(t.onReturned("a", 1_500)) // pas deux fois
    }

    @Test fun `un loop non revenu après délais plus 10 s est perdu`() {
        val t = LoopTracker()
        t.onSent("a", now = 0, routeDelaysMs = 300, nodesExceptGateway = listOf("n1"))
        t.expire(10_299)
        assertEquals(0, t.lost)
        t.expire(10_300)
        assertEquals(1, t.lost)
        assertNull(t.medianRttMs())
    }

    @Test fun `un loop revenu après son échéance est reconnu mais reste perdu`() {
        val t = LoopTracker(graceMs = 1_000)
        t.onSent("a", now = 0, routeDelaysMs = 0, nodesExceptGateway = emptyList())
        t.expire(2_000)
        assertTrue(t.onReturned("a", 5_000)) // pas pris pour une réponse inconnue
        assertEquals(1, t.lost)
        assertNull(t.medianRttMs())
        assertFalse(t.onReturned("a", 6_000))
    }

    @Test fun `un nœud qui perd plus de 75 pour cent sur 10 essais devient suspect`() {
        val t = LoopTracker()
        repeat(8) { t.onSent("l$it", 0, 0, listOf("bad", "good")) }
        repeat(2) { t.onSent("r$it", 0, 0, listOf("bad")) }
        repeat(2) { t.onReturned("r$it", 10) }
        t.expire(20_000)
        // bad : 10 essais, 8 pertes (80 %) ; good : 8 essais seulement
        assertEquals(setOf("bad"), t.suspects())
    }

    @Test fun `sous 10 essais aucun nœud n'est suspect`() {
        val t = LoopTracker()
        repeat(9) { t.onSent("l$it", 0, 0, listOf("n")) }
        t.expire(20_000)
        assertTrue(t.suspects().isEmpty())
    }

    @Test fun un_media_de_4_mio_ralentit_le_flux_large() {
        assertEquals(10.0, CoverSchedule.largeRate(slowPending = 0), 0.0)
        assertEquals(5.0, CoverSchedule.largeRate(slowPending = 1), 0.0)
        assertEquals(5.0, CoverSchedule.largeRate(slowPending = 3), 0.0)
    }

    @Test fun apres_le_verrouillage_le_debit_reste_rapide_puis_baisse() {
        // Service d'arrière-plan : 0,1/s, mais 1/s pendant la fenêtre de démarrage (rattrapage, abonnements).
        assertEquals(1.0, CoverSchedule.downRate(0.1, 4.0, boosted = false, nowMs = 10_000, warmUntilMs = 45_000), 0.0)
        assertEquals(0.1, CoverSchedule.downRate(0.1, 4.0, boosted = false, nowMs = 45_000, warmUntilMs = 45_000), 0.0)
        // Une relève de pièce jointe l'emporte toujours.
        assertEquals(4.0, CoverSchedule.downRate(0.1, 4.0, boosted = true, nowMs = 100_000, warmUntilMs = 45_000), 0.0)
        // Premier plan : jamais en dessous de son débit.
        assertEquals(1.0, CoverSchedule.downRate(1.0, 4.0, boosted = false, nowMs = 0, warmUntilMs = 0), 0.0)
        assertEquals(45_000L, CoverSchedule.BACKGROUND_WARMUP_MS)
    }

    @Test fun app_verrouillee_au_rythme_de_l_app_ouverte() {
        // Décision du porteur du projet (2026-12-06), feu vert de l'équipe serveur : 0,5 paquet/s
        // dans chaque sens app verrouillée, pour environ 2 s de latence au lieu de 10 s.
        assertEquals(0.5, CoverSchedule.UP_RATE_BACKGROUND_HZ, 0.0)
        assertEquals(0.5, CoverSchedule.DOWN_RATE_BACKGROUND_HZ, 0.0)
        // Toujours aucun loop app verrouillée : leurs retours rallongeraient l'attente d'un PUSH.
        assertFalse(CoverSchedule.LOOPS_IN_BACKGROUND)
    }
}
