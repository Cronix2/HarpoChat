// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.data.ATT_DOWNLOADING
import app.calc.scientific.data.ATT_DOWNLOAD_FAILED
import app.calc.scientific.data.ATT_REMOTE
import app.calc.scientific.data.ATT_UPLOAD_FAILED
import app.calc.scientific.data.AttachmentStore
import app.calc.scientific.data.KIND_VIDEO
import app.calc.scientific.data.KIND_VOICE
import app.calc.scientific.data.MediaItem
import app.calc.scientific.media.voice.AacCodec
import app.calc.scientific.media.voice.VoiceMorph
import app.calc.scientific.media.voice.VoicePlayer
import app.calc.scientific.security.Session
import app.calc.scientific.ui.PhotoViewer
import app.calc.scientific.ui.ScreenHeader
import app.calc.scientific.ui.bouncyClickable
import app.calc.scientific.ui.decode
import app.calc.scientific.ui.duration
import app.calc.scientific.ui.firstFrame
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Galerie des médias d'une conversation ([threadId]), ou de toutes ([threadId] nul : onglet global,
 * avec le nom de la conversation sur chaque média). Photos et vidéos en grille, vocaux en liste.
 * Rien n'est copié hors de la base : vignettes décodées en mémoire, ouvertes dans les visionneuses de l'app.
 */
@Composable
fun MediaGalleryScreen(session: Session, threadId: String?, onBack: () -> Unit, onOpenVideo: (String) -> Unit) {
    val dao = session.db.attachmentDao()
    val items by remember(threadId) { threadId?.let { dao.mediaFlow(it) } ?: dao.allMediaFlow() }
        .collectAsStateWithLifecycle(initialValue = null)
    val summaries by remember { session.repo.summaries() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val titles = remember(summaries) { summaries.associate { it.id to it.title } }
    val transfers by session.post.attachments.progress.collectAsStateWithLifecycle()
    var voicesTab by rememberSaveable { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    // Vignettes déjà décodées : le défilement ne redécode pas.
    val thumbs = remember { LruCache<String, ImageBitmap>(THUMB_CACHE) }

    val uiScope = rememberCoroutineScope()
    val player = remember { VoicePlayer(uiScope) }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    val playing by player.playing.collectAsStateWithLifecycle()

    fun tap(item: MediaItem) {
        when (item.state) {
            ATT_REMOTE, ATT_DOWNLOAD_FAILED -> session.post.attachments.download(item.messageId)
            ATT_UPLOAD_FAILED -> session.post.attachments.retry(item.messageId)
            ATT_DOWNLOADING -> Unit
            else -> when (item.kind) {
                KIND_VIDEO -> onOpenVideo(item.messageId)
                KIND_VOICE -> if (playing == item.messageId) player.stop() else uiScope.launch {
                    // Décodé en mémoire à chaque lecture, comme dans la conversation.
                    val pcm = withContext(Dispatchers.Default) {
                        dao.data(item.messageId)?.let { AacCodec.decode(it, item.durationMs * (VoiceMorph.FS / 1000)) }
                    }
                    if (pcm != null) player.play(item.messageId, pcm) { pcm.fill(0) }
                }
                else -> viewing = item.messageId
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        ScreenHeader(if (threadId == null) "Médias" else "Médias · ${titles[threadId].orEmpty()}", onBack)
        val all = items
        val visual = remember(all) { MediaGallery.visual(all.orEmpty()) }
        val voices = remember(all) { MediaGallery.voices(all.orEmpty()) }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TabChip("Photos et vidéos · ${visual.size}", !voicesTab) { voicesTab = false }
            TabChip("Vocaux · ${voices.size}", voicesTab) { voicesTab = true }
        }
        AnimatedContent(
            targetState = voicesTab,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "onglet",
            modifier = Modifier.weight(1f)
        ) { onVoices ->
            when {
                all == null -> Box(Modifier.fillMaxSize())
                onVoices && voices.isEmpty() -> Empty("Aucun vocal pour l'instant.")
                !onVoices && visual.isEmpty() -> Empty("Aucune photo ni vidéo pour l'instant.")
                onVoices -> LazyColumn(
                    Modifier.fillMaxSize().navigationBarsPadding(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(voices, key = { it.messageId }) { v ->
                        VoiceRow(v, if (threadId == null) titles[v.threadId] else null, playing == v.messageId, transfers[v.messageId]) { tap(v) }
                    }
                }
                else -> {
                    val sections = remember(visual) { MediaGallery.sections(visual, System.currentTimeMillis()) }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        sections.forEach { s ->
                            item(key = "h-${s.label}", span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    s.label, style = MaterialTheme.typography.labelLarge, color = Palette.Muted,
                                    modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp)
                                )
                            }
                            items(s.items, key = { it.messageId }) { m ->
                                Tile(session, m, thumbs, if (threadId == null) titles[m.threadId] else null, transfers[m.messageId]) { tap(m) }
                            }
                        }
                    }
                }
            }
        }
    }
    viewing?.let { id -> PhotoViewer(id, { dao.data(it) }, onClose = { viewing = null }) }
}

@Composable
private fun TabChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) Palette.OnMint else Palette.TextSoft,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) Palette.Mint else Palette.Surface)
            .bouncyClickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    )
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(LineIcons.Image, null, tint = Palette.Faint, modifier = Modifier.size(36.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        }
    }
}

/** Vignette carrée : image (photo, ou première image d'une vidéo), sinon l'état du transfert. */
@Composable
private fun Tile(
    session: Session,
    m: MediaItem,
    thumbs: LruCache<String, ImageBitmap>,
    caption: String?,
    progress: AttachmentPost.Progress?,
    onTap: () -> Unit
) {
    val local = m.state != ATT_REMOTE && m.state != ATT_DOWNLOADING && m.state != ATT_DOWNLOAD_FAILED
    val image by produceState(thumbs.get(m.messageId), m.messageId, local) {
        if (value == null && local) {
            value = withContext(Dispatchers.IO) {
                if (m.kind == KIND_VIDEO) AttachmentStore.get(session.db, m.messageId)?.let(::firstFrame)?.asImageBitmap()
                else session.db.attachmentDao().data(m.messageId)?.let { decode(it, THUMB_SIDE) }
            }?.also { thumbs.put(m.messageId, it) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
                .bouncyClickable(role = Role.Button, onClick = onTap),
            contentAlignment = Alignment.Center
        ) {
            image?.let { Image(it, if (m.kind == KIND_VIDEO) "Vidéo" else "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            when (m.state) {
                ATT_REMOTE, ATT_DOWNLOAD_FAILED -> Icon(LineIcons.Download, "À télécharger", tint = Palette.Mint, modifier = Modifier.size(24.dp))
                ATT_UPLOAD_FAILED -> Icon(LineIcons.Refresh, "Réessayer l'envoi", tint = Palette.Mint, modifier = Modifier.size(24.dp))
                ATT_DOWNLOADING -> LinearProgressIndicator(
                    progress = { progress?.let { if (it.total > 0) it.done.toFloat() / it.total else 0f } ?: 0f },
                    color = Palette.Mint, trackColor = Palette.MintTrack,
                    modifier = Modifier.fillMaxWidth(0.6f)
                )
                else -> if (image == null) Icon(if (m.kind == KIND_VIDEO) LineIcons.Video else LineIcons.Image, null, tint = Palette.Faint, modifier = Modifier.size(22.dp))
            }
            if (m.kind == KIND_VIDEO) {
                Row(
                    Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(50)).background(Palette.Scrim)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(LineIcons.Play, null, tint = Palette.Text, modifier = Modifier.size(10.dp))
                    Text(duration(m.durationMs), style = MaterialTheme.typography.labelSmall, color = Palette.Text)
                }
            }
        }
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.labelSmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp))
        }
    }
}

@Composable
private fun VoiceRow(v: MediaItem, conversation: String?, playing: Boolean, progress: AttachmentPost.Progress?, onTap: () -> Unit) {
    val icon = when (v.state) {
        ATT_REMOTE, ATT_DOWNLOAD_FAILED -> LineIcons.Download
        ATT_UPLOAD_FAILED -> LineIcons.Refresh
        else -> if (playing) LineIcons.Pause else LineIcons.Play
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.Surface)
            .bouncyClickable(role = Role.Button, onClick = onTap).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(if (playing) Palette.Mint else Palette.SurfaceHigh), contentAlignment = Alignment.Center) {
            Icon(icon, if (playing) "Arrêter" else "Écouter", tint = if (playing) Palette.OnMint else Palette.Mint, modifier = Modifier.size(16.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                listOfNotNull(conversation, if (v.mine) "Vous" else null).joinToString(" · ").ifEmpty { "Vocal reçu" },
                style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(DAY.format(Date(v.time)), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            if (v.state == ATT_DOWNLOADING && progress != null && progress.total > 0) {
                LinearProgressIndicator(
                    progress = { progress.done.toFloat() / progress.total },
                    color = Palette.Mint, trackColor = Palette.MintTrack, modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Text(duration(v.durationMs), style = MaterialTheme.typography.bodyMedium, color = Palette.TextSoft)
        Spacer(Modifier.size(2.dp))
    }
}

private const val THUMB_SIDE = 360
private const val THUMB_CACHE = 90
private val DAY = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.FRENCH)
