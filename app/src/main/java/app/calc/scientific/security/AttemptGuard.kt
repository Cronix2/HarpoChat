// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import android.content.Context
import androidx.core.content.edit

/**
 * Protection contre le forçage du code (choix du porteur du projet, 2026-12-06) : après 5 essais
 * ratés (appuis longs sur « = »), l'appui long est ignoré 1 minute, puis 5, 15 et 60 minutes à
 * chaque nouvel échec. La calculatrice continue de calculer : rien ne trahit l'espace privé.
 * Le bon code remet le compteur à zéro. Reculer l'horloge du téléphone ne lève pas le blocage.
 *
 * Option active par défaut. L'état est dans des préférences privées, hors de la base (il doit
 * être lu avant le déverrouillage) ; l'effacement le supprime avec le reste.
 */
object AttemptGuard {
    const val FREE_ATTEMPTS = 5
    private val STEPS_MS = longArrayOf(60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)
    private const val PREFS = "calc_guard"

    data class State(val failures: Int = 0, val blockedUntil: Long = 0, val lastFailureAt: Long = 0)

    fun blocked(s: State, now: Long, enabled: Boolean = true): Boolean =
        enabled && s.failures >= FREE_ATTEMPTS && (now < s.blockedUntil || now < s.lastFailureAt)

    fun failed(s: State, now: Long): State {
        val n = s.failures + 1
        val wait = if (n < FREE_ATTEMPTS) 0L else STEPS_MS[minOf(n - FREE_ATTEMPTS, STEPS_MS.size - 1)]
        return State(n, if (wait > 0) now + wait else 0, now)
    }

    /** Code reconnu par le coffre : le secret, celui d'effacement, ou aucun. */
    enum class Code { SECRET, DURESS, DECOY, NONE }

    enum class Verdict { OPEN, DECOY, WIPE, FAIL, IGNORE }

    /**
     * Suite à donner à un code vérifié. Le code d'effacement passe toujours, blocage ou non : sous la
     * contrainte, après des essais faux tapés par un autre, il doit encore tout effacer. Pendant un
     * blocage, le bon code n'ouvre pas et rien n'est compté (même durée, même absence de réaction).
     */
    fun verdict(blocked: Boolean, code: Code): Verdict = when {
        code == Code.DURESS -> Verdict.WIPE
        blocked -> Verdict.IGNORE
        code == Code.SECRET -> Verdict.OPEN
        code == Code.DECOY -> Verdict.DECOY
        else -> Verdict.FAIL
    }

    fun succeeded() = State()

    // ------------------------------------------------------------ préférences

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean("on", true)

    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit { putBoolean("on", on) }

    fun load(ctx: Context): State = prefs(ctx).let { State(it.getInt("n", 0), it.getLong("u", 0), it.getLong("l", 0)) }

    fun save(ctx: Context, s: State) = prefs(ctx).edit { putInt("n", s.failures); putLong("u", s.blockedUntil); putLong("l", s.lastFailureAt) }
}
