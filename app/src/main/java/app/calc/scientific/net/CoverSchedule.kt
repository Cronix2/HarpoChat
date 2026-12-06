// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import kotlin.math.ln
import kotlin.math.roundToLong

/**
 * Rythme du trafic montant (spec §6.3, guide d'intégration §8.2).
 *
 * Les paquets partent aux instants d'un processus de Poisson : l'intervalle suit une loi
 * exponentielle `-ln(1-u)/λ`. À chaque instant, l'app envoie un vrai paquet s'il y en a un
 * en attente, sinon un leurre. Un observateur voit donc le même flux, qu'on écrive ou non.
 */
object CoverSchedule {
    /** Débit montant app ouverte : environ un paquet toutes les deux secondes (spec §13). */
    const val UP_RATE_FOREGROUND_HZ = 0.5

    /** Débit descendant demandé à la gateway (trame CoverRate) app au premier plan. */
    const val DOWN_RATE_FOREGROUND_HZ = 1.0

    /**
     * App verrouillée (réception en arrière-plan) : environ 3,6 Mo/h, 2 s de latence moyenne.
     * Décision du porteur du projet (2026-12-06), feu vert de l'équipe serveur : avant, 0,1/s
     * (environ 0,7 Mo/h, 10 s de latence).
     */
    const val DOWN_RATE_BACKGROUND_HZ = 0.5

    /** Trafic montant app verrouillée : réabonnements et ACK, au milieu des leurres. */
    const val UP_RATE_BACKGROUND_HZ = 0.5

    /**
     * App verrouillée, aucun leurre n'est un loop. Un loop revient par le lien descendant, partagé
     * avec les PUSH : à 0,5/s avec moitié de loops, leurs retours prendraient la moitié du lien et
     * un PUSH attendrait environ 4 s au lieu de 2 s (avis de l'équipe serveur ; file M/M/1, attente
     * moyenne 1/(μ − λ)). Le débit montant ne change pas : un observateur voit le même flux.
     */
    const val LOOPS_IN_BACKGROUND = false

    /** Prochain intervalle, en millisecondes, pour un tirage uniforme [u] dans [0, 1). */
    fun nextDelayMs(rateHz: Double, u: Double): Long {
        require(rateHz > 0) { "débit nul" }
        val v = u.coerceIn(0.0, 1.0 - 1e-12)
        return (-ln(1.0 - v) / rateHz * 1000.0).roundToLong()
    }

    /** Flux LARGE des pièces jointes : 10 paquets/s, 5 tant qu'un média de 4 Mio est en dépôt. */
    const val LARGE_RATE_HZ = 10.0
    const val LARGE_SLOW_HZ = 5.0

    fun largeRate(slowPending: Int): Double = if (slowPending > 0) LARGE_SLOW_HZ else LARGE_RATE_HZ

    /**
     * Après le verrouillage, le service d'arrière-plan garde le débit de premier plan pendant cette
     * fenêtre : le rattrapage et les abonnements reviennent vite, puis il passe au débit réduit.
     * Un observateur voit la baisse de toute façon ; la décaler ne lui apprend rien (avis de l'équipe serveur).
     */
    const val BACKGROUND_WARMUP_MS = 45_000L

    /** Débit descendant demandé : relève en cours, sinon fenêtre de démarrage, sinon débit de base. */
    fun downRate(baseHz: Double, boostHz: Double, boosted: Boolean, nowMs: Long, warmUntilMs: Long): Double = when {
        boosted -> maxOf(baseHz, boostHz)
        nowMs < warmUntilMs -> maxOf(baseHz, DOWN_RATE_FOREGROUND_HZ)
        else -> baseHz
    }
}
