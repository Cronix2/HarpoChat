// SPDX-License-Identifier: MIT
package app.calc.scientific.bg

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.calc.scientific.CalcApp
import app.calc.scientific.security.Inactivity

/**
 * Démarrage du téléphone : la réception en arrière-plan reprend si l'utilisateur l'a activée, et
 * l'effacement après inactivité est contrôlé et reprogrammé. Rien ne s'affiche.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val appLock = (context.applicationContext as CalcApp).appLock
        if (appLock.wipeIfInactive()) return
        Inactivity.schedule(context)
        if (BackgroundPrefs.isEnabled(context) && appLock.isConfigured()) ResultService.start(context)
    }
}
