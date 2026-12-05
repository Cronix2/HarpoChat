// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlin.math.max

/** Message vocal vu par la bulle : état du transfert, durée et forme d'onde annoncées. */
data class VoiceUi(
    val state: PhotoState,
    val durationMs: Int,
    val waveform: ByteArray?,
    val done: Int = 0,
    val total: Int = 0
)

/** Contenu vocal d'une bulle : bouton, forme d'onde avec la progression de lecture, durée ou état. */
@Composable
internal fun VoiceContent(voice: VoiceUi, isMine: Boolean, playing: Boolean, progress: Float, onLongPress: (() -> Unit)?, onTap: () -> Unit) {
    val icon = when {
        voice.state == PhotoState.REMOTE || voice.state == PhotoState.DOWNLOAD_FAILED -> LineIcons.Download
        voice.state == PhotoState.SEND_FAILED -> LineIcons.Refresh
        playing -> LineIcons.Pause
        else -> LineIcons.Play
    }
    val label = when (voice.state) {
        PhotoState.SENDING -> if (voice.total > 0) "Envoi ${voice.done}/${voice.total}" else "Envoi…"
        PhotoState.SEND_FAILED -> "Échec de l'envoi, toucher pour réessayer"
        PhotoState.REMOTE -> "${duration(voice.durationMs)} · toucher pour télécharger"
        PhotoState.DOWNLOADING -> if (voice.total > 0) "Téléchargement ${voice.done}/${voice.total}" else "Téléchargement…"
        PhotoState.DOWNLOAD_FAILED -> "Échec du téléchargement, toucher pour réessayer"
        PhotoState.READY -> duration(voice.durationMs)
    }
    val accent = if (isMine) Palette.MintText else Palette.Mint
    Row(
        Modifier.width(240.dp).then(
            if (onLongPress != null) Modifier.combinedClickable(role = Role.Button, onClickLabel = "Lire le message vocal", onClick = onTap, onLongClick = onLongPress)
            else Modifier.bouncyClickable(role = Role.Button, onClick = onTap)
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(38.dp).background(if (isMine) Palette.MintPanel else Palette.SurfaceHigh, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, if (playing) "Pause" else "Lire", tint = accent, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Waveform(voice.waveform, if (playing) progress else if (voice.state == PhotoState.READY) 0f else transfer(voice), accent, Modifier.fillMaxWidth().height(26.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = if (isMine) Palette.MintBubbleMeta else Palette.Muted)
        }
    }
}

private fun transfer(v: VoiceUi): Float = if (v.total > 0) v.done.toFloat() / v.total else 0f

/** Forme d'onde en barres ; la partie déjà lue (ou transférée) est en couleur d'accent. */
@Composable
internal fun Waveform(levels: ByteArray?, progress: Float, accent: Color, modifier: Modifier = Modifier) {
    val bars = levels ?: ByteArray(32) { 40 }
    Canvas(modifier) {
        val gap = 2.dp.toPx()
        val w = max(1f, (size.width - gap * (bars.size - 1)) / bars.size)
        bars.forEachIndexed { i, b ->
            val level = (b.toInt() and 0xff) / 255f
            val h = max(3.dp.toPx(), size.height * (0.15f + 0.85f * level))
            val x = i * (w + gap)
            val played = (i + 0.5f) / bars.size <= progress
            drawRoundRect(
                color = if (played) accent else accent.copy(alpha = 0.35f),
                topLeft = Offset(x, (size.height - h) / 2),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2, w / 2)
            )
        }
    }
}

/** Durée « m:ss ». */
internal fun duration(ms: Int): String {
    val s = (ms + 500) / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
