// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.ui.AvatarArt
import app.calc.scientific.ui.art
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.e2e.SafetyCode
import app.calc.scientific.security.AppLock
import app.calc.scientific.security.Session
import app.calc.scientific.ui.Avatar
import app.calc.scientific.ui.MintPanel
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.ScreenHeader
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.launch

/** Ce que l'écran sait du code : en calcul, absent (contact d'avant Olm) ou prêt. */
private sealed class CodeState {
    data object Loading : CodeState()
    data object Legacy : CodeState()
    data class Ready(val code: String) : CodeState()
}

/** Dernier événement à signaler sous le code. */
private enum class Outcome { MATCHED, MISMATCH, NOT_A_CODE }

/**
 * Vérification d'un contact en personne, après coup : chacun affiche le même code de sécurité
 * (QR et 60 chiffres) s'il n'y a pas eu d'intermédiaire lors de l'ajout. Scanner le QR de l'autre
 * marque le contact vérifié ; sans scanner, on compare les chiffres à l'œil. Rien n'est envoyé.
 */
@Composable
fun VerifyContactScreen(session: Session, appLock: AppLock, threadId: String, onBack: () -> Unit) {
    val repo = session.repo
    val thread by remember(threadId) { repo.thread(threadId) }.collectAsStateWithLifecycle(initialValue = null)
    val summaries by remember { repo.summaries() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var state by remember { mutableStateOf<CodeState>(CodeState.Loading) }
    var outcome by remember { mutableStateOf<Outcome?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    // Le marquage survit à la sortie de l'écran, pas au verrouillage.
    val scope = session.scope

    LaunchedEffect(threadId) {
        // Verrouillage pendant le calcul : la session Olm est fermée, l'écran va disparaître.
        val code = runCatching { session.post.safetyCode(threadId) }.getOrElse { return@LaunchedEffect }
        state = code?.let { CodeState.Ready(it) } ?: CodeState.Legacy
    }

    val name = thread?.title.orEmpty()
    val verified = thread?.verified == true
    fun mark(value: Boolean) { scope.launch { repo.setVerified(threadId, value) } }

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        ScreenHeader("Vérifier le contact", onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Identity(name, verified, summaries.firstOrNull { it.id == threadId }?.art())
            when (val s = state) {
                CodeState.Loading -> Unit
                CodeState.Legacy -> Notice("Ce contact a été ajouté avec l'ancien chiffrement : il n'a pas de code de sécurité. Refaites l'ajout pour pouvoir le vérifier.")
                is CodeState.Ready -> {
                    Text(
                        if (verified) "Ce code doit être le même sur le téléphone de $name."
                        else "Retrouvez $name en personne. Scannez le QR affiché sur son téléphone, ou comparez les 60 chiffres : ils doivent être identiques.",
                        style = MaterialTheme.typography.bodyMedium, color = Palette.Muted, textAlign = TextAlign.Center
                    )
                    CodeQr(s.code)
                    Digits(s.code)
                    when (outcome) {
                        Outcome.MATCHED -> Success("Codes identiques : $name est vérifié.")
                        Outcome.MISMATCH -> Notice("Les codes ne correspondent pas. Ne marquez pas ce contact comme vérifié : quelqu'un a pu s'interposer lors de l'ajout. Refaites l'ajout en personne.")
                        Outcome.NOT_A_CODE -> Notice("Ce QR n'est pas un code de vérification. Sur le téléphone de $name, ouvrez la conversation puis « Vérifier le contact ».")
                        null -> Unit
                    }
                    if (verified) {
                        SecondaryButton("Retirer la vérification", { outcome = null; mark(false) }, Modifier.fillMaxWidth(), danger = true)
                    } else if (confirming) {
                        Confirm(name, onCancel = { confirming = false }, onConfirm = { confirming = false; outcome = Outcome.MATCHED; mark(true) })
                    } else {
                        PrimaryButton("Scanner son code", { outcome = null; scanning = true }, Modifier.fillMaxWidth(), icon = LineIcons.Scan)
                        SecondaryButton("Les codes sont identiques", { outcome = null; confirming = true }, Modifier.fillMaxWidth())
                    }
                    Text(
                        "La vérification reste sur ce téléphone : votre contact vérifie de son côté.",
                        style = MaterialTheme.typography.bodySmall, color = Palette.Faint, textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    if (scanning) {
        val code = (state as? CodeState.Ready)?.code
        QrScanScreen(
            hint = "Visez le QR du code de sécurité affiché sur le téléphone de $name.",
            onCode = { text ->
                scanning = false
                if (code != null) outcome = when (SafetyCode.check(code, text)) {
                    SafetyCode.Scan.MATCH -> Outcome.MATCHED.also { mark(true) }
                    SafetyCode.Scan.MISMATCH -> Outcome.MISMATCH
                    SafetyCode.Scan.NOT_A_CODE -> Outcome.NOT_A_CODE
                }
            },
            onClose = { scanning = false },
            onExternal = appLock::expectExternalActivity
        )
    }
}

@Composable
private fun Identity(name: String, verified: Boolean, art: AvatarArt?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Avatar(name, size = 64.dp, highlighted = verified, art = art)
        Text(name, style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(if (verified) LineIcons.ShieldCheck else LineIcons.Warning, null, tint = if (verified) Palette.Mint else Palette.Amber, modifier = Modifier.size(15.dp))
            Text(if (verified) "Vérifié en personne" else "Non vérifié", style = MaterialTheme.typography.labelMedium, color = if (verified) Palette.Mint else Palette.Amber)
        }
    }
}

@Composable
private fun CodeQr(code: String) {
    val bitmap = remember(code) { renderQr(code, 720) }
    Box(Modifier.background(Color(0xFFF4F6F5), RoundedCornerShape(22.dp)).padding(14.dp), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = "QR du code de sécurité", modifier = Modifier.size(216.dp))
        else Box(Modifier.size(216.dp))
    }
}

/** 60 chiffres en 4 lignes de 3 groupes, lus ligne par ligne. */
@Composable
private fun Digits(code: String) {
    val groups = SafetyCode.groups(code)
    Column(
        Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(16.dp)).padding(vertical = 14.dp)
            .semantics { contentDescription = "Code de sécurité : " + groups.joinToString(", ") { it.toList().joinToString(" ") } },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        groups.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { g -> Text(g, fontFamily = FontFamily.Monospace, fontSize = 20.sp, letterSpacing = 1.sp, color = Palette.MintText) }
            }
        }
    }
}

@Composable
private fun Confirm(name: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(1.dp, Palette.Line, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Avez-vous comparé les 60 chiffres avec ceux du téléphone de $name, en personne ?",
            style = MaterialTheme.typography.bodyMedium, color = Palette.TextSoft
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Annuler", onCancel, Modifier.weight(1f))
            PrimaryButton("Oui, identiques", onConfirm, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Success(text: String) {
    MintPanel(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(LineIcons.CheckCircle, null, tint = Palette.Mint, modifier = Modifier.size(16.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.MintText)
        }
    }
}
