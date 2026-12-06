// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import app.calc.scientific.ui.SpoilerToggle
import app.calc.scientific.security.Incidents
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.calc.scientific.messaging.AttachmentPost
import app.calc.scientific.security.Session
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.bouncyClickable
import app.calc.scientific.ui.duration
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed class Stage {
    data object Working : Stage()
    class Preview(val result: VideoResult) : Stage()
    class Failed(val message: String) : Stage()
}

/**
 * Anonymisation de la vidéo du brouillon de session ([Session.video]), puis aperçu de la **version
 * anonymisée seulement** et envoi. La source (enregistrement brut de la caméra) est effacée dès la
 * fin du traitement ; quitter l'écran, ou le verrouillage qui le détruit, arrête tout et efface tout.
 */
@Composable
fun VideoScreen(session: Session, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val context = LocalContext.current
    val draft = session.video
    val threadId = remember { draft.threadId }
    val source = remember { draft.source }
    var stage by remember { mutableStateOf<Stage>(Stage.Working) }
    var progress by remember { mutableFloatStateOf(0f) }
    var sent by remember { mutableStateOf(false) }
    var spoiler by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (threadId == null || source == null) { onDone(); return@LaunchedEffect }
        stage = try {
            // Carte graphique d'abord, traitement processeur en secours.
            val result = withContext(Dispatchers.Default) {
                when (source) {
                    is VideoDraft.Source.Recorded ->
                        GpuVideoTranscoder.runWithFallback(session.videoFaces, { VideoInput.Memory(source.mp4) }) { progress = it }
                    is VideoDraft.Source.Gallery -> context.contentResolver.openFileDescriptor(source.uri, "r")?.use { pfd ->
                        GpuVideoTranscoder.runWithFallback(session.videoFaces, { VideoInput.File(pfd.fileDescriptor) }) { progress = it }
                    } ?: throw IllegalArgumentException("vidéo introuvable")
                }
            }
            Stage.Preview(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TooLargeException) {
            Stage.Failed("Cette vidéo reste trop lourde une fois compressée. Essayez une vidéo plus courte ou moins détaillée.")
        } catch (t: Throwable) {
            Incidents.record("préparation d'une vidéo", t)
            Stage.Failed("Cette vidéo ne peut pas être lue.")
        } finally {
            // L'enregistrement brut disparaît dès la fin du traitement, réussi ou non.
            draft.clear()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            draft.clear()
            // Vidéo non envoyée : effacée. Envoyée : ses octets appartiennent désormais à l'envoi.
            if (!sent) (stage as? Stage.Preview)?.result?.mp4?.fill(0)
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
        ) {
            Text("Vidéo", style = MaterialTheme.typography.headlineSmall)
            when (val s = stage) {
                Stage.Working -> {
                    Text("Masquage des visages et transformation de la voix…", style = MaterialTheme.typography.bodyLarge, color = Palette.TextSoft, textAlign = TextAlign.Center)
                    LinearProgressIndicator(progress = { progress }, color = Palette.Mint, trackColor = Palette.MintTrack, modifier = Modifier.fillMaxWidth(0.7f))
                    Text("Comptez jusqu'à quelques minutes pour une vidéo de 30 secondes.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted, textAlign = TextAlign.Center)
                }
                is Stage.Failed -> {
                    Text(s.message, style = MaterialTheme.typography.bodyLarge, color = Palette.TextSoft, textAlign = TextAlign.Center)
                    SecondaryButton("Fermer", onDone, Modifier.fillMaxWidth())
                }
                is Stage.Preview -> {
                    Player(s.result, Modifier.weight(1f, fill = false))
                    Text(duration(s.result.durationMs) + " · " + megabytes(s.result.mp4.size), style = MaterialTheme.typography.titleSmall, color = Palette.Text)
                    if (s.result.trimmed) Text("Seules les 30 premières secondes sont gardées.", style = MaterialTheme.typography.bodySmall, color = Palette.Amber, textAlign = TextAlign.Center)
                    SpoilerToggle(spoiler, { spoiler = it })
                    PrimaryButton("Envoyer", {
                        val r = s.result
                        sent = true
                        // Envoi dans la portée de session : il survit à la navigation, pas au verrouillage.
                        session.scope.launch {
                            try {
                                runCatching { session.post.attachments.send(threadId!!, r.mp4, AttachmentPost.Media.Video(r.durationMs, r.width, r.height), spoiler) }
                            } finally {
                                r.mp4.fill(0) // copiée dans la base chiffrée par l'envoi : la version en mémoire disparaît
                            }
                        }
                        onDone()
                    }, Modifier.fillMaxWidth(), icon = LineIcons.Send)
                    SecondaryButton("Supprimer", onDone, Modifier.fillMaxWidth(), danger = true, icon = LineIcons.Trash)
                }
            }
            Text(
                "Les visages sont masqués et la voix transformée. Le décor, les vêtements et les mots restent visibles ou audibles.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint, textAlign = TextAlign.Center
            )
        }
        IconAction(LineIcons.Close, "Fermer", onDone, Modifier.statusBarsPadding().padding(8.dp).align(Alignment.TopStart))
    }
}

/** Lecture de la vidéo anonymisée depuis la mémoire ; toucher lance ou met en pause. */
@Composable
internal fun Player(result: VideoResult, modifier: Modifier = Modifier) = MemoryPlayer(result.mp4, result.width, result.height, modifier)

@Composable
internal fun MemoryPlayer(mp4: ByteArray, width: Int, height: Int, modifier: Modifier = Modifier, autoPlay: Boolean = false) {
    var playing by remember { mutableStateOf(false) }
    val player = remember { MediaPlayer() }
    var ready by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        runCatching {
            player.setDataSource(MemorySource(mp4))
            // Première image affichée avant la lecture.
            player.setOnPreparedListener { ready = true; if (autoPlay) { it.start(); playing = true } else it.seekTo(0) }
            player.setOnCompletionListener { playing = false; it.seekTo(0) }
        }
        onDispose { runCatching { player.stop() }; player.release() }
    }
    Box(
        modifier.fillMaxWidth().heightIn(max = 460.dp).aspectRatio(width.toFloat() / height, matchHeightConstraintsFirst = height > width)
            .clip(RoundedCornerShape(16.dp)).background(Palette.Surface)
            .semantics { contentDescription = if (playing) "Mettre en pause" else "Lire la vidéo" }
            .bouncyClickable(role = Role.Button) {
                if (!ready) return@bouncyClickable
                if (player.isPlaying) { player.pause(); playing = false } else { player.start(); playing = true }
            },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        runCatching { player.setSurface(Surface(st)); player.prepareAsync() }
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { runCatching { player.setSurface(null) }; return true }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        }, modifier = Modifier.fillMaxSize())
        if (!playing) {
            Box(Modifier.size(56.dp).background(Palette.Scrim, CircleShape), contentAlignment = Alignment.Center) {
                Icon(LineIcons.Play, null, tint = Palette.Text, modifier = Modifier.size(26.dp))
            }
        }
    }
}

/** Taille lisible : « 3,4 Mo ». */
internal fun megabytes(bytes: Int): String = String.format(java.util.Locale.FRANCE, "%.1f Mo", bytes / 1_000_000f)
