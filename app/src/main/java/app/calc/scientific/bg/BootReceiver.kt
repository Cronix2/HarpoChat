// SPDX-License-Identifier: MIT
package app.calc.scientific.bg

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.calc.scientific.CalcApp
import app.calc.scientific.security.Inactivity

/**
 * Démarrage du téléphone : la réception en arrière-plan reprend si l'utilisateur l'a activée, et
 * la tâche d'effacement après inactivité est reprogrammée. Pas de contrôle d'inactivité ici :
 * juste après le démarrage, l'horloge n'est pas toujours encore synchronisée, et une date fausse
 * pourrait déclencher un effacement à tort (la tâche quotidienne et le lancement de l'app s'en chargent).
 * Rien ne s'affiche.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val appLock = (context.applicationContext as CalcApp).appLock
        Inactivity.schedule(context)
        if (BackgroundPrefs.isEnabled(context) && appLock.isConfigured()) ResultService.start(context)
    }
}
