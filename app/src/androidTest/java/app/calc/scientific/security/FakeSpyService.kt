// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/** Service d'accessibilité qui ne fait rien, mais qui pourrait lire l'écran : il doit déclencher l'alerte. */
class FakeSpyService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}
