// SPDX-License-Identifier: MIT
package app.calc.scientific.media.voice

import app.calc.scientific.ui.SpoilerToggle
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.Waveform
import app.calc.scientific.ui.bouncyClickable
import app.calc.scientific.ui.duration
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Vocal prêt à partir : flux AAC, durée et forme d'onde de la voix transformée. */
class VoiceNote(val adts: ByteArray, val durationMs: Int, val waveform: ByteArray, val pcm: ShortArray)

private sealed class Stage {
    data object Ready : Stage()
    data object Recording : Stage()
    data class Morphing(val progress: Float) : Stage()
    class Preview(val note: VoiceNote) : Stage()
}

/**
 * Message vocal : enregistrement en mémoire, transformation de la voix sur le téléphone, puis
 * aperçu de la **version transformée seulement**. La voix d'origine n'est jamais rejouable ni
 * écrite sur le disque, et elle est effacée dès la transformation finie. Quitter l'écran (ou le
 * verrouillage, qui le détruit) arrête tout et efface les tampons.
 */
@Composable
fun VoiceScreen(onSend: (VoiceNote, Boolean) -> Unit, onClose: () -> Unit, onExternal: (Boolean) -> Unit) {
    var spoiler by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        onExternal(false)
        granted = ok
        asked = true
    }
    fun ask() { onExternal(true); request.launch(Manifest.permission.RECORD_AUDIO) }
    LaunchedEffect(Unit) { if (!granted) ask() }

    var stage by remember { mutableStateOf<Stage>(Stage.Ready) }
    var notice by remember { mutableStateOf<String?>(null) }
    val player = remember { VoicePlayer(scope) }
    lateinit var finish: () -> Unit
    val recorder = remember { VoiceRecorder(onLimit = { scope.launch { finish() } }) }

    fun discard() {
        player.stop()
        (stage as? Stage.Preview)?.note?.let { it.pcm.fill(0); it.adts.fill(0) }
        stage = Stage.Ready
    }

    finish = finish@{
        if (stage != Stage.Recording) return@finish
        val raw = recorder.stop()
        if (raw.size * 1000L / VoiceRecorder.RATE < AppMessage.Voice.MIN_MS) {
            raw.fill(0)
            notice = "Trop court : enregistrez au moins une demi-seconde."
            stage = Stage.Ready
            return@finish
        }
        stage = Stage.Morphing(0f)
        scope.launch {
            val note = withContext(Dispatchers.Default) {
                try {
                    val out = VoiceMorph.transform(raw) { p -> scope.launch { if (stage is Stage.Morphing) stage = Stage.Morphing(p) } }
                    VoiceNote(AacCodec.encode(out), (out.size * 1000L / VoiceRecorder.RATE).toInt(), VoiceMorph.waveform(out), out)
                } finally {
                    raw.fill(0) // la voix d'origine disparaît dès la transformation finie
                }
            }
            if (stage is Stage.Morphing) stage = Stage.Preview(note) else { note.pcm.fill(0); note.adts.fill(0) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            recorder.wipe()
            player.stop()
            (stage as? Stage.Preview)?.note?.let { it.pcm.fill(0) }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)
        ) {
            Text("Message vocal", style = MaterialTheme.typography.headlineSmall)
            when {
                !granted && asked -> Denied(onRetry = ::ask)
                !granted -> Unit
                else -> when (val s = stage) {
                    Stage.Ready -> Ready(notice) {
                        notice = null
                        if (recorder.start()) stage = Stage.Recording
                        else notice = "Le micro est indisponible."
                    }
                    Stage.Recording -> Recording(recorder) { finish() }
                    is Stage.Morphing -> Morphing(s.progress)
                    is Stage.Preview -> Preview(
                        s.note, player, spoiler, { spoiler = it },
                        onSend = { player.stop(); onSend(s.note, spoiler) },
                        onDiscard = ::discard
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Votre voix est transformée sur ce téléphone. Vos mots et votre accent restent audibles.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint, textAlign = TextAlign.Center
            )
        }
        IconAction(LineIcons.Close, "Fermer", onClose, Modifier.statusBarsPadding().padding(8.dp).align(Alignment.TopStart))
    }
}

@Composable
private fun Denied(onRetry: () -> Unit) {
    Text(
        "Sans accès au micro, impossible d'enregistrer un message vocal.",
        style = MaterialTheme.typography.bodyLarge, color = Palette.TextSoft, textAlign = TextAlign.Center
    )
    SecondaryButton("Autoriser le micro", onRetry, Modifier.fillMaxWidth(), icon = LineIcons.Mic)
}

@Composable
private fun Ready(notice: String?, onStart: () -> Unit) {
    RoundButton(LineIcons.Mic, "Commencer l'enregistrement", onStart)
    Text(notice ?: "Toucher pour enregistrer (2 minutes au plus)", style = MaterialTheme.typography.bodyMedium, color = if (notice != null) Palette.Danger else Palette.Muted, textAlign = TextAlign.Center)
}

@Composable
private fun Recording(recorder: VoiceRecorder, onStop: () -> Unit) {
    val level by recorder.level.collectAsState()
    val elapsed by recorder.elapsedMs.collectAsState()
    val pulse by animateFloatAsState(1f + level * 0.25f, label = "niveau")
    Box(Modifier.scale(pulse)) { RoundButton(LineIcons.Stop, "Arrêter l'enregistrement", onStop) }
    Text("${duration(elapsed.toInt())} / ${duration(VoiceRecorder.MAX_MS.toInt())}", style = MaterialTheme.typography.titleMedium, color = Palette.Text)
    Text("Toucher pour arrêter", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
}

@Composable
private fun Morphing(progress: Float) {
    Text("Transformation de la voix…", style = MaterialTheme.typography.bodyLarge, color = Palette.TextSoft)
    LinearProgressIndicator(progress = { progress }, color = Palette.Mint, trackColor = Palette.MintTrack, modifier = Modifier.fillMaxWidth(0.7f))
}

@Composable
private fun Preview(note: VoiceNote, player: VoicePlayer, spoiler: Boolean, onSpoiler: (Boolean) -> Unit, onSend: () -> Unit, onDiscard: () -> Unit) {
    val playing by player.playing.collectAsState()
    val position by player.position.collectAsState()
    val isPlaying = playing == PREVIEW
    RoundButton(if (isPlaying) LineIcons.Pause else LineIcons.Play, if (isPlaying) "Pause" else "Écouter la voix transformée", {
        if (isPlaying) player.stop() else player.play(PREVIEW, note.pcm)
    })
    Waveform(note.waveform, if (isPlaying) position else 0f, Palette.Mint, Modifier.fillMaxWidth().height(36.dp))
    Text(duration(note.durationMs), style = MaterialTheme.typography.titleMedium, color = Palette.Text)
    SpoilerToggle(spoiler, onSpoiler)
    PrimaryButton("Envoyer", onSend, Modifier.fillMaxWidth(), icon = LineIcons.Send)
    SecondaryButton("Supprimer", onDiscard, Modifier.fillMaxWidth(), danger = true, icon = LineIcons.Trash)
}

@Composable
private fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(96.dp).background(Palette.Mint, CircleShape)
            .semantics { contentDescription = description }
            .bouncyClickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = Palette.OnMint, modifier = Modifier.size(36.dp))
    }
}

private const val PREVIEW = "apercu"
