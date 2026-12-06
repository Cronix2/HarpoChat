// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/** États d'une photo vus par la bulle. */
enum class PhotoState { SENDING, SEND_FAILED, REMOTE, DOWNLOADING, DOWNLOAD_FAILED, READY }

/** Photo d'un message : état, dimensions et taille annoncées, progression du transfert. */
data class PhotoUi(
    val state: PhotoState,
    val width: Int,
    val height: Int,
    val length: Int,
    val done: Int = 0,
    val total: Int = 0
) {
    /** Le JPEG est disponible sur ce téléphone (reçu, ou celui que j'envoie). */
    val hasData get() = state == PhotoState.READY || state == PhotoState.SENDING || state == PhotoState.SEND_FAILED
}

/** Contenu photo d'une bulle : image ou cadre « à télécharger », avec l'état du transfert. */
@Composable
internal fun PhotoContent(id: String, photo: PhotoUi, isMine: Boolean, load: suspend (String) -> ByteArray?, onLongPress: (() -> Unit)?, onTap: () -> Unit) {
    val ratio = if (photo.width > 0 && photo.height > 0) (photo.width.toFloat() / photo.height).coerceIn(0.6f, 1.8f) else 4f / 3f
    val image by produceState<ImageBitmap?>(null, id, photo.hasData) {
        value = if (photo.hasData) withContext(Dispatchers.IO) { load(id)?.let { decode(it, BUBBLE_SIDE) } } else null
    }
    Box(
        Modifier.width(240.dp).aspectRatio(ratio).clip(RoundedCornerShape(14.dp))
            .background(if (isMine) Palette.MintPanel else Palette.SurfaceHigh)
            .then(
                if (onLongPress != null) Modifier.combinedClickable(role = Role.Button, onClick = onTap, onLongClick = onLongPress)
                else Modifier.bouncyClickable(role = Role.Button, onClick = onTap)
            ),
        contentAlignment = Alignment.Center
    ) {
        image?.let { Image(it, "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        val label = when (photo.state) {
            PhotoState.SENDING -> if (photo.total > 0) "Envoi… ${photo.done}/${photo.total}" else "Envoi…"
            PhotoState.SEND_FAILED -> "Échec de l'envoi\nToucher pour réessayer"
            PhotoState.REMOTE -> "Photo · ${size(photo.length)}\nToucher pour télécharger"
            PhotoState.DOWNLOADING -> if (photo.total > 0) "Téléchargement ${photo.done}/${photo.total}" else "Téléchargement…"
            PhotoState.DOWNLOAD_FAILED -> "Échec du téléchargement\nToucher pour réessayer"
            PhotoState.READY -> null
        }
        if (label != null) {
            Column(
                Modifier.fillMaxSize().background(if (image != null) Palette.Scrim else Palette.Scrim.copy(alpha = 0f)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (image == null) Icon(LineIcons.Image, null, tint = Palette.Mint, modifier = Modifier.size(28.dp))
                Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.Text, textAlign = TextAlign.Center)
                if ((photo.state == PhotoState.SENDING || photo.state == PhotoState.DOWNLOADING) && photo.total > 0) {
                    LinearProgressIndicator(
                        progress = { photo.done.toFloat() / photo.total },
                        color = Palette.Mint, trackColor = Palette.MintTrack,
                        modifier = Modifier.fillMaxWidth(0.7f)
                    )
                }
            }
        }
    }
}

/**
 * Photo en plein écran, dans la fenêtre de l'app (une boîte de dialogue aurait sa propre fenêtre,
 * hors de la protection contre les captures). Ni enregistrement ni partage.
 */
@Composable
internal fun PhotoViewer(id: String, load: suspend (String) -> ByteArray?, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val image by produceState<ImageBitmap?>(null, id) {
        value = withContext(Dispatchers.IO) { load(id)?.let { decode(it, VIEWER_SIDE) } }
    }
    Box(Modifier.fillMaxSize().background(Palette.Ink).bouncyClickable(onClick = onClose), contentAlignment = Alignment.Center) {
        image?.let { Image(it, "Photo en plein écran", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        IconAction(LineIcons.Close, "Fermer", onClose, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp))
    }
}

private const val BUBBLE_SIDE = 720
private const val VIEWER_SIDE = 2048

/** Décode un JPEG réduit à [maxSide] px environ (puissance de 2), sans copie sur le disque. */
internal fun decode(bytes: ByteArray, maxSide: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    val bmp: Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    return bmp?.asImageBitmap()
}

private fun size(bytes: Int): String = if (bytes >= 1_000_000) "%.1f Mo".format(bytes / 1_000_000f) else "${(bytes + 999) / 1000} Ko"
