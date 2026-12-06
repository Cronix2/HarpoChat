// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.security.SpyWatch
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette

/** État de la surveillance de l'écran, relu à chaque retour au premier plan. */
@Composable
fun rememberSpyState(): Pair<List<SpyWatch.Service>, Boolean> {
    val ctx = LocalContext.current
    var services by remember { mutableStateOf(SpyWatch.services(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { services = SpyWatch.services(ctx) }
    val obscured by SpyWatch.obscured.collectAsStateWithLifecycle()
    return services to obscured
}

/**
 * Bandeau d'alerte en tête des conversations : service qui peut lire l'écran (alerte), lecteur
 * d'écran (en douceur, masquable), ou appui reçu à travers la fenêtre d'une autre app.
 */
@Composable
fun SpyBanner() {
    val ctx = LocalContext.current
    val (services, obscured) = rememberSpyState()
    var readerSeen by remember { mutableStateOf(false) }
    val unknown = services.filter { !it.reader }
    val readers = services.filter { it.reader }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (unknown.isNotEmpty()) {
            Card(
                alert = true,
                title = "Un service peut lire votre écran",
                text = "${unknown.joinToString { it.label }} voit tout ce qui s'affiche, messages déchiffrés compris. Le blocage des captures ne l'arrête pas. Désactivez-le si vous ne l'avez pas activé vous-même.",
                action = "Réglages d'accessibilité"
            ) { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        if (obscured) {
            Card(
                alert = true,
                title = "Fenêtre par-dessus l'app",
                text = "Une autre app affichait une fenêtre au-dessus de celle-ci pendant que vous touchiez l'écran. Elle a pu voir où vous appuyiez, y compris pendant la saisie du code.",
                action = "Compris"
            ) { SpyWatch.clearObscured() }
        }
        if (unknown.isEmpty() && readers.isNotEmpty() && !readerSeen) {
            Card(
                alert = false,
                title = "Outil d'accessibilité actif",
                text = "${readers.joinToString { it.label }} voit ce qui s'affiche, messages compris. Il se déclare outil d'aide (lecteur d'écran, menu d'accessibilité) : gardez-le si vous l'utilisez, et pensez à la lecture à voix haute si quelqu'un est près de vous.",
                action = "Compris"
            ) { readerSeen = true }
        }
    }
}

@Composable
private fun Card(alert: Boolean, title: String, text: String, action: String, onAction: () -> Unit) {
    val tint = if (alert) Palette.Amber else Palette.Muted
    Column(
        Modifier.fillMaxWidth().background(if (alert) Palette.AmberBg else Palette.Surface, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (alert) LineIcons.Warning else LineIcons.Eye, null, tint = tint, modifier = Modifier.size(18.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (alert) Palette.Amber else Palette.Text)
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.TextSoft)
        SecondaryButton(action, onAction, Modifier.fillMaxWidth())
    }
}
