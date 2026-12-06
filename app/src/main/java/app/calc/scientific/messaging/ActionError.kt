// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.security.Incidents
import kotlinx.coroutines.CancellationException

/** Message affiché quand une action (de groupe, notamment) n'a pas abouti. */
const val ACTION_FAILED = "L'action n'a pas abouti. Vérifiez la connexion, puis réessayez."

/**
 * Exécute [block] et rend null s'il a réussi, sinon [ACTION_FAILED] à afficher dans la page :
 * une erreur ne doit ni passer inaperçue ni faire planter l'app. L'annulation (verrouillage,
 * sortie de l'écran) remonte telle quelle.
 */
suspend fun actionError(block: suspend () -> Unit): String? = try {
    block()
    null
} catch (e: CancellationException) {
    throw e
} catch (t: Throwable) {
    Incidents.record("action", t)
    ACTION_FAILED
}
