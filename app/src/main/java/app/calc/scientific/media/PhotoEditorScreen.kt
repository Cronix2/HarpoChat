// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.calc.scientific.ui.Chip
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Pinceau : rayon en fraction du grand côté de la photo, pour qu'il couvre autant quelle que soit sa taille. */
private const val BRUSH_FINE = 0.015f
private const val BRUSH_LARGE = 0.04f
private const val MAX_ZOOM = 6f

/**
 * Éditeur de photo : les visages détectés arrivent masqués. Un appui sur un visage le démasque
 * ou le remasque, un appui ailleurs ou un trait du doigt masque à la main, deux doigts zooment.
 * Tout se passe en mémoire ; l'envoi arrive avec le transport des pièces jointes.
 */
@Composable
fun PhotoEditorScreen(draft: PhotoDraft<Bitmap>, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val photo = draft.image
    if (photo == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val faces by draft.faces.collectAsState()
    val image = remember(photo) { photo.asImageBitmap() }
    val noise = remember(photo) { noiseFor(photo.width, photo.height) }
    val state = remember(faces) { faces?.let { list -> PhotoEditState(list.map(MaskGeometry::faceEllipse)) } }
    var rev by remember { mutableIntStateOf(0) }
    var large by remember { mutableStateOf(true) }
    // Relus à chaque modification (rev) : l'état de l'éditeur n'est pas observable par lui-même.
    val canUndo = rev >= 0 && state?.canUndo == true
    val counter = if (rev >= 0) counterText(state) else ""

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        Row(
            Modifier.statusBarsPadding().fillMaxWidth().padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconAction(LineIcons.Close, "Fermer sans envoyer", onClose)
            Text("Photo", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { state?.undo(); rev++ }, enabled = canUndo) {
                Text("Annuler", color = if (canUndo) Palette.Mint else Palette.Faint)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(0.dp))) {
            MaskCanvas(image, noise, state, rev, brushRadius = max(photo.width, photo.height) * if (large) BRUSH_LARGE else BRUSH_FINE) { rev++ }
            androidx.compose.animation.AnimatedVisibility(faces == null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Palette.Scrim), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(color = Palette.Mint, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Text("Recherche des visages…", color = Palette.Text)
                    }
                }
            }
        }

        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                counter,
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextSoft,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                Text("Pinceau", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
                BrushChoice("Fin", !large) { large = false }
                BrushChoice("Large", large) { large = true }
            }
            PrimaryButton("Envoyer", onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth(), icon = LineIcons.Send)
            Text(
                "L'envoi des photos arrive avec la prochaine version du réseau.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center
            )
        }
    }
}

private fun counterText(state: PhotoEditState?): String = when {
    state == null -> " "
    state.faces.isEmpty() -> "Aucun visage trouvé, masquez à la main si besoin"
    else -> buildString {
        append(if (state.hiddenCount <= 1) "${state.hiddenCount} visage masqué" else "${state.hiddenCount} visages masqués")
        if (state.visibleCount > 0) append(" · ${state.visibleCount} visible${if (state.visibleCount > 1) "s" else ""}")
    }
}

@Composable
private fun BrushChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        if (selected) Chip(label) else Chip(label, fg = Palette.Muted, bg = Palette.Surface)
    }
}

/** Bruit de prévisualisation, aux mêmes grains que la gravure ; la gravure finale retire un nouvel aléa. */
private fun noiseFor(w: Int, h: Int): ImageBitmap {
    val px = IntArray(w * h)
    MaskBaker.bake(px, w, h, listOf(Mask.Stroke(listOf(w / 2f to h / 2f), hypot(w.toFloat(), h.toFloat()))))
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
private fun MaskCanvas(image: ImageBitmap, noise: ImageBitmap, state: PhotoEditState?, rev: Int, brushRadius: Float, onEdited: () -> Unit) {
    var view by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(0f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var live by remember { mutableStateOf<List<Pair<Float, Float>>?>(null) }
    val fit = if (view == IntSize.Zero) 0f else min(view.width.toFloat() / image.width, view.height.toFloat() / image.height)

    /** Garde l'image dans la vue : centrée si elle est plus petite, bord à bord sinon. */
    fun clampOffset(o: Offset, s: Float): Offset {
        fun axis(v: Float, img: Float, size: Float) = if (img * s <= size) (size - img * s) / 2 else v.coerceIn(size - img * s, 0f)
        return Offset(axis(o.x, image.width.toFloat(), view.width.toFloat()), axis(o.y, image.height.toFloat(), view.height.toFloat()))
    }
    if (fit > 0f && scale == 0f) { scale = fit; offset = clampOffset(Offset.Zero, fit) }
    val shader = remember(noise) { ShaderBrush(ImageShader(noise)) }

    Canvas(
        Modifier.fillMaxSize()
            .onSizeChanged { view = it; scale = 0f }
            .semantics { contentDescription = "Photo à masquer. Toucher un visage pour le démasquer, glisser pour masquer." }
            .pointerInput(state, brushRadius, fit) {
                if (state == null) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val points = arrayListOf(down.position)
                    var multi = false
                    var moved = false
                    do {
                        val ev = awaitPointerEvent()
                        if (ev.changes.count { it.pressed } >= 2) {
                            multi = true; live = null
                            val z = ev.calculateZoom(); val pan = ev.calculatePan(); val c = ev.calculateCentroid()
                            val s2 = (scale * z).coerceIn(fit, fit * MAX_ZOOM)
                            offset = clampOffset(c - (c - offset) * (s2 / scale) + pan, s2)
                            scale = s2
                            ev.changes.forEach { it.consume() }
                        } else if (!multi) {
                            val ch = ev.changes.first()
                            if (!moved && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                            if (moved) {
                                points += ch.position
                                live = points.map { viewToImage(it.x, it.y, scale, offset.x, offset.y) }
                            }
                            ch.consume()
                        }
                    } while (ev.changes.any { it.pressed })
                    if (!multi) {
                        val img = points.map { viewToImage(it.x, it.y, scale, offset.x, offset.y) }
                        when {
                            moved -> state.addStroke(Mask.Stroke(img, brushRadius))
                            !state.tap(img[0].first, img[0].second) -> state.addStroke(Mask.Stroke(listOf(img[0]), brushRadius))
                        }
                        onEdited()
                    }
                    live = null
                }
            }
    ) {
        if (scale <= 0f) return@Canvas
        rev // relire l'état à chaque modification
        withTransform({ translate(offset.x, offset.y); scale(scale, scale, Offset.Zero) }) {
            drawImage(image)
            if (state == null) return@withTransform
            state.faces.forEachIndexed { i, e ->
                val r = Rect(e.cx - e.rx, e.cy - e.ry, e.cx + e.rx, e.cy + e.ry)
                if (i in state.hidden) {
                    clipPath(Path().apply { addOval(r) }) { drawImage(noise) }
                } else {
                    val w = 2.dp.toPx() / scale
                    drawOval(Palette.Mint, r.topLeft, r.size, style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * w, 3 * w))))
                }
            }
            (state.strokes + listOfNotNull(live?.let { Mask.Stroke(it, brushRadius) })).forEach { s ->
                val path = Path().apply {
                    moveTo(s.points[0].first, s.points[0].second)
                    if (s.points.size == 1) lineTo(s.points[0].first + 0.01f, s.points[0].second)
                    s.points.drop(1).forEach { lineTo(it.first, it.second) }
                }
                drawPath(path, shader, style = Stroke(2 * s.radius, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
