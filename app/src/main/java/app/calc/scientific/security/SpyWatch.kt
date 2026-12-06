// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Build
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Alerte d'espionnage (choix du porteur du projet, 2026-12-06).
 *
 * - **Services d'accessibilité actifs** : ils peuvent lire tout ce qui s'affiche, y compris les
 *   messages déchiffrés (le blocage des captures ne les arrête pas). Un lecteur d'écran (retour
 *   vocal ou braille, ou déclaré outil d'accessibilité) est signalé en douceur ; tout autre service,
 *   en alerte.
 * - **Touches reçues à travers une superposition** : une autre app affichait une fenêtre par-dessus
 *   la nôtre pendant un appui (piège à toucher, faux clavier).
 */
object SpyWatch {
    data class Service(val pkg: String, val label: String, val reader: Boolean)

    enum class Level { NONE, READER, ALERT }

    fun level(services: List<Service>, obscured: Boolean): Level = when {
        obscured || services.any { !it.reader } -> Level.ALERT
        services.isNotEmpty() -> Level.READER
        else -> Level.NONE
    }

    /** Lecteur d'écran : retour vocal ou braille, ou service déclaré outil d'accessibilité. */
    fun isReader(feedbackType: Int, tool: Boolean): Boolean =
        tool || feedbackType and (AccessibilityServiceInfo.FEEDBACK_SPOKEN or AccessibilityServiceInfo.FEEDBACK_BRAILLE) != 0

    /** Services d'accessibilité actifs, avec leur nom affiché. */
    fun services(ctx: Context): List<Service> {
        val am = ctx.getSystemService(AccessibilityManager::class.java) ?: return emptyList()
        return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).map { info ->
            val si = info.resolveInfo?.serviceInfo
            val tool = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.isAccessibilityTool
            Service(
                pkg = si?.packageName.orEmpty(),
                label = info.resolveInfo?.loadLabel(ctx.packageManager)?.toString() ?: si?.packageName.orEmpty(),
                reader = isReader(info.feedbackType, tool)
            )
        }.distinctBy { it.pkg + it.label }
    }

    private val _obscured = MutableStateFlow(false)

    /** Un appui est passé à travers la fenêtre d'une autre app depuis le dernier effacement de l'alerte. */
    val obscured: StateFlow<Boolean> = _obscured.asStateFlow()

    /** À appeler pour chaque appui reçu par l'activité. */
    fun onTouch(ev: MotionEvent) {
        if (ev.actionMasked != MotionEvent.ACTION_DOWN) return
        val partly = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ev.flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED != 0
        if (ev.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0 || partly) _obscured.value = true
    }

    /** L'utilisateur a pris connaissance de l'alerte de superposition. */
    fun clearObscured() { _obscured.value = false }
}
