// SPDX-License-Identifier: MIT
package app.calc.scientific.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.calc.scientific.security.AppLock
import app.calc.scientific.security.Session
import app.calc.scientific.setup.CodeStep
import app.calc.scientific.setup.CodeStepScreen
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.launch

/**
 * Choix du code leurre (depuis le vrai espace seulement). Il doit différer du code secret et du
 * code d'effacement ; l'espace factice est recréé, garni à sa première ouverture.
 */
@Composable
fun DecoyCodeScreen(session: Session, appLock: AppLock, onBack: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (done) return DecoyDone(onBack)
    CodeStepScreen(
        step = CodeStep(
            "Code leurre", "Choisissez un code leurre",
            "Tapé sur la calculatrice puis validé par un appui long sur « = », il ouvre un espace factice : quelques conversations banales, aucun réseau. Rien n'y montre l'existence de celui-ci."
        ),
        stepIndex = 0, stepCount = 1, busy = busy, externalError = error,
        top = { Box(Modifier.padding(start = 0.dp)) { IconAction(LineIcons.Back, "Retour", onBack) } },
        onDone = { pin ->
            busy = true
            error = null
            scope.launch {
                val ok = appLock.setDecoy(pin)
                if (ok) session.repo.putSetting(KEY_DECOY, "1")
                busy = false
                if (ok) done = true else error = "C'est déjà votre code secret ou votre code d'effacement : choisissez-en un autre."
            }
        }
    )
}

@Composable
private fun DecoyDone(onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Palette.Ink).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
    ) {
        Box(Modifier.size(72.dp).background(Palette.MintAvatar, CircleShape), contentAlignment = Alignment.Center) {
            Icon(LineIcons.Check, null, tint = Palette.Mint, modifier = Modifier.size(32.dp))
        }
        Text("Code leurre enregistré", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Sur la calculatrice, ce code suivi d'un appui long ouvre l'espace factice. Le code secret ouvre toujours celui-ci, le code d'effacement efface toujours tout.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.Muted, textAlign = TextAlign.Center
        )
        Spacer(Modifier.size(8.dp))
        PrimaryButton("Terminé", onBack, Modifier.fillMaxWidth())
    }
}
