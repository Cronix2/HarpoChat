// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import app.calc.scientific.media.video.MemorySource
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Vidéo d'un message : état du transfert, durée, dimensions et taille annoncées. */
data class VideoUi(
    val state: PhotoState,
    val durationMs: Int,
    val width: Int,
    val height: Int,
    val length: Int,
    val done: Int = 0,
    val total: Int = 0
) {
    /** Les octets sont sur ce téléphone (reçue, ou celle que j'envoie). */
    val local: Boolean get() = state == PhotoState.READY || state == PhotoState.SENDING || state == PhotoState.SEND_FAILED
}

/**
 * Contenu vidéo d'une bulle : cadre aux proportions de la vidéo, première image (une fois la vidéo
 * sur le téléphone, extraite en mémoire), bouton de lecture ou de téléchargement, et état.
 */
@Composable
internal fun VideoContent(id: String, video: VideoUi, isMine: Boolean, load: suspend (String) -> ByteArray?, onLongPress: (() -> Unit)?, onTap: () -> Unit) {
    var poster by remember(id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(id, video.local) {
        if (video.local && poster == null) poster = withContext(Dispatchers.IO) { load(id)?.let(::firstFrame) }
    }
    val label = when (video.state) {
        PhotoState.SENDING -> if (video.total > 0) "Envoi ${video.done}/${video.total}" else "Envoi…"
        PhotoState.SEND_FAILED -> "Échec de l'envoi, toucher pour réessayer"
        PhotoState.REMOTE -> "Vidéo · ${duration(video.durationMs)} · ${size(video.length)} · toucher pour télécharger"
        PhotoState.DOWNLOADING -> if (video.total > 0) "Téléchargement ${video.done}/${video.total}" else "Téléchargement…"
        PhotoState.DOWNLOAD_FAILED -> "Échec du téléchargement, toucher pour réessayer"
        PhotoState.READY -> "Vidéo · ${duration(video.durationMs)}"
    }
    val icon = when (video.state) {
        PhotoState.REMOTE, PhotoState.DOWNLOAD_FAILED -> LineIcons.Download
        PhotoState.SEND_FAILED -> LineIcons.Refresh
        else -> LineIcons.Play
    }
    val ratio = if (video.width > 0 && video.height > 0) video.width.toFloat() / video.height else 16f / 9f
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.width(if (ratio >= 1f) 240.dp else 170.dp).aspectRatio(ratio)
                .clip(RoundedCornerShape(14.dp)).background(Palette.Ink)
                .then(
                    if (onLongPress != null) Modifier.combinedClickable(role = Role.Button, onClickLabel = "Lire la vidéo", onClick = onTap, onLongClick = onLongPress)
                    else Modifier.bouncyClickable(role = Role.Button, onClick = onTap)
                ),
            contentAlignment = Alignment.Center
        ) {
            poster?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Box(Modifier.size(48.dp).background(Palette.Scrim, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Palette.Text, modifier = Modifier.size(22.dp))
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (isMine) Palette.MintBubbleMeta else Palette.Muted)
    }
}

/** Première image, réduite pour la bulle ; les octets lus sont effacés aussitôt. */
internal fun firstFrame(mp4: ByteArray): Bitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(MemorySource(mp4))
        r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
            val scale = 480f / maxOf(full.width, full.height)
            if (scale >= 1f) full else full.scale((full.width * scale).toInt(), (full.height * scale).toInt()).also { full.recycle() }
        }
    } catch (t: Throwable) {
        null
    } finally {
        runCatching { r.release() }
        mp4.fill(0)
    }
}

private fun size(bytes: Int): String = String.format(Locale.FRANCE, "%.1f Mo", bytes / 1_000_000f)
