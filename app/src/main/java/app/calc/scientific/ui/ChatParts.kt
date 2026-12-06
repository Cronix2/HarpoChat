// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.calc.scientific.messaging.ChatDates
import app.calc.scientific.messaging.Integrity
import app.calc.scientific.messaging.Mentions
import app.calc.scientific.messaging.TextFormat
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/* ---------- Glisser un message : vers la droite pour répondre, vers la gauche pour ses infos ---------- */

/**
 * Glissement horizontal d'une bulle (décision du porteur du projet, 2026-12-06, à la manière de
 * WhatsApp). Vers la droite au-delà du seuil : [onReply]. Vers la gauche : la date complète apparaît
 * à côté de la bulle, et au-delà du seuil [onInfo]. Une vibration légère marque le seuil.
 */
@Composable
internal fun SwipeToAct(fullDate: String, onReply: (() -> Unit)?, onInfo: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val threshold = with(density) { 64.dp.toPx() }
    val max = with(density) { 96.dp.toPx() }
    Box(
        Modifier.fillMaxWidth().pointerInput(onReply != null) {
            var crossed = false
            detectHorizontalDragGestures(
                onDragStart = { crossed = false },
                onDragEnd = {
                    val v = offset.value
                    if (v > threshold) onReply?.invoke() else if (v < -threshold) onInfo()
                    scope.launch { offset.animateTo(0f, Motion.soft()) }
                },
                onDragCancel = { scope.launch { offset.animateTo(0f, Motion.soft()) } },
                onHorizontalDrag = { change, drag ->
                    val next = (offset.value + drag).coerceIn(-max, if (onReply != null) max else 0f)
                    if (abs(next) > abs(offset.value) || next == 0f) change.consume()
                    if (!crossed && abs(next) > threshold) { crossed = true; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    if (abs(next) < threshold) crossed = false
                    scope.launch { offset.snapTo(next) }
                }
            )
        }
    ) {
        val p = (abs(offset.value) / threshold).coerceIn(0f, 1f)
        if (offset.value > 0f) {
            Icon(
                LineIcons.Reply, null, tint = Palette.Mint,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 4.dp).size(22.dp).alpha(p)
            )
        } else if (offset.value < 0f) {
            Text(
                fullDate, style = MaterialTheme.typography.labelSmall, color = Palette.Muted,
                modifier = Modifier.align(Alignment.CenterEnd).width(88.dp).alpha(p)
            )
        }
        Box(Modifier.fillMaxWidth().offset { IntOffset(offset.value.roundToInt(), 0) }, content = content)
    }
}

/* ---------- Séparateur de jour ---------- */

@Composable
internal fun DaySeparator(label: String) = CapFontScale {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            label, style = MaterialTheme.typography.labelMedium, color = Palette.Muted,
            modifier = Modifier.background(Palette.Surface, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 5.dp)
        )
    }
}

/* ---------- Coches d'état ---------- */

/**
 * Coches de mes messages : horloge (envoi), une coche (envoyé), deux (remis), deux en couleur
 * d'accent (lu). La description reste lisible par TalkBack.
 */
@Composable
internal fun StatusTicks(status: MessageStatus, tint: Color) {
    val (icon, color) = when (status) {
        MessageStatus.SENDING -> LineIcons.Clock to tint
        MessageStatus.SENT -> LineIcons.Check to tint
        MessageStatus.DELIVERED -> LineIcons.CheckDouble to tint
        MessageStatus.READ -> LineIcons.CheckDouble to Palette.ReadTick
    }
    Icon(icon, status.label.replaceFirstChar { it.uppercase() }, tint = color, modifier = Modifier.size(15.dp))
}

/* ---------- Texte mis en forme ---------- */

/**
 * Texte d'un message mis en forme. Les spoilers non révélés sont masqués (texte transparent sur un
 * pavé) ; TalkBack lit « spoiler masqué » à leur place. Les mentions de groupe sont résolues dans
 * chaque morceau.
 */
@Composable
internal fun FormattedText(body: String, color: Color, mentionName: ((Int) -> String?)?, revealed: Boolean, onReveal: () -> Unit) {
    val blocks = remember(body) { TextFormat.parse(body) }
    val hidden = !revealed && blocks.any { b -> b.runs.any { TextFormat.Style.SPOILER in it.styles } }
    val spoilerBg = Palette.SurfaceHigh
    Column(
        Modifier.then(if (hidden) Modifier.clickable(role = Role.Button, onClickLabel = "Révéler le spoiler", onClick = onReveal) else Modifier),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        blocks.forEach { b ->
            val text = annotated(b.runs, color, mentionName, revealed, spoilerBg)
            val spoken = if (hidden) TextFormat.plain(b.runs.joinToString("") { r -> if (TextFormat.Style.SPOILER in r.styles) "||${r.text}||" else r.text })
                .replace("[spoiler]", "spoiler masqué") else null
            val mod = if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier
            if (b.quote) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(Palette.Mint.copy(alpha = 0.6f), RoundedCornerShape(2.dp)))
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = color.copy(alpha = 0.85f), modifier = mod)
                }
            } else {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = mod)
            }
        }
    }
}

private fun annotated(runs: List<TextFormat.Run>, color: Color, mentionName: ((Int) -> String?)?, revealed: Boolean, spoilerBg: Color): AnnotatedString =
    buildAnnotatedString {
        runs.forEach { r ->
            var style = SpanStyle()
            val decorations = ArrayList<TextDecoration>()
            r.styles.forEach { s ->
                when (s) {
                    TextFormat.Style.BOLD -> style = style.merge(SpanStyle(fontWeight = FontWeight.Bold))
                    TextFormat.Style.ITALIC -> style = style.merge(SpanStyle(fontStyle = FontStyle.Italic))
                    TextFormat.Style.UNDERLINE -> decorations += TextDecoration.Underline
                    TextFormat.Style.STRIKE -> decorations += TextDecoration.LineThrough
                    TextFormat.Style.HIGHLIGHT -> style = style.merge(SpanStyle(background = Palette.Highlight, color = Palette.OnHighlight))
                    TextFormat.Style.SPOILER -> style = style.merge(
                        if (revealed) SpanStyle(background = spoilerBg) else SpanStyle(color = Color.Transparent, background = Palette.SpoilerInk)
                    )
                }
            }
            if (decorations.isNotEmpty()) style = style.merge(SpanStyle(textDecoration = TextDecoration.combine(decorations)))
            withStyle(style) {
                if (mentionName == null) append(r.text) else Mentions.parse(r.text).forEach { p ->
                    when (p) {
                        is Mentions.Part.Text -> append(p.text)
                        is Mentions.Part.Mention -> withStyle(SpanStyle(color = Palette.Mint, fontWeight = FontWeight.SemiBold)) {
                            append("@" + (mentionName(p.rank) ?: "Membre"))
                        }
                    }
                }
            }
        }
    }

/* ---------- Citation dans une bulle et au-dessus de la saisie ---------- */

/** Message cité : auteur et début du texte (spoilers cachés), ou « Message indisponible ». */
@Composable
internal fun QuoteBox(author: String?, preview: String?, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(10.dp)).background(Palette.QuoteBg)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = "Voir le message cité", onClick = onClick) else Modifier)
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(Palette.Mint))
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            if (author != null) Text(author, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = Palette.Mint, maxLines = 1)
            Text(
                preview ?: "Message indisponible", style = MaterialTheme.typography.bodySmall,
                color = if (preview == null) Palette.Faint else Palette.TextSoft, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Réponse en cours de rédaction, au-dessus de la barre de saisie. */
@Composable
internal fun ReplyPreview(author: String, preview: String, onCancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Palette.Sheet).padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(LineIcons.Reply, null, tint = Palette.Mint, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f)) { QuoteBox("Réponse à $author", preview, null) }
        IconAction(LineIcons.Close, "Annuler la réponse", onCancel)
    }
}

/** Aperçu d'un message cité. */
internal fun quotePreview(m: ChatMsg, isMedia: (String) -> String?): String =
    isMedia(m.id) ?: TextFormat.plain(m.text).take(120)

/* ---------- Barre de mise en forme ---------- */

/** Boutons de mise en forme, montrés quand du texte est sélectionné dans la saisie. */
@Composable
internal fun FormatBar(onStyle: (TextFormat.Style) -> Unit, onQuote: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Palette.Sheet).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FormatChip(AnnotatedString("Gras", SpanStyle(fontWeight = FontWeight.Bold))) { onStyle(TextFormat.Style.BOLD) }
        FormatChip(AnnotatedString("Italique", SpanStyle(fontStyle = FontStyle.Italic))) { onStyle(TextFormat.Style.ITALIC) }
        FormatChip(AnnotatedString("Souligné", SpanStyle(textDecoration = TextDecoration.Underline))) { onStyle(TextFormat.Style.UNDERLINE) }
        FormatChip(AnnotatedString("Barré", SpanStyle(textDecoration = TextDecoration.LineThrough))) { onStyle(TextFormat.Style.STRIKE) }
        FormatChip(AnnotatedString("Surligné", SpanStyle(background = Palette.Highlight, color = Palette.OnHighlight))) { onStyle(TextFormat.Style.HIGHLIGHT) }
        FormatChip(AnnotatedString("Citation")) { onQuote() }
        FormatChip(AnnotatedString("Spoiler", SpanStyle(background = Palette.SurfaceHigh))) { onStyle(TextFormat.Style.SPOILER) }
    }
}

@Composable
private fun FormatChip(label: AnnotatedString, onClick: () -> Unit) {
    Text(
        label, style = MaterialTheme.typography.labelLarge, color = Palette.Text,
        modifier = Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick)
            .background(Palette.Surface, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp)
    )
}

/* ---------- Voile d'un média en spoiler ---------- */

/** Couvre un média tant qu'il n'est pas révélé : rien de son contenu n'est visible. */
@Composable
internal fun SpoilerCover(hidden: Boolean, onReveal: () -> Unit, content: @Composable () -> Unit) {
    Box {
        content()
        if (hidden) {
            Box(
                Modifier.matchParentSize().clip(RoundedCornerShape(14.dp)).background(Palette.SpoilerVeil)
                    .clickable(role = Role.Button, onClickLabel = "Révéler le spoiler", onClick = onReveal),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(LineIcons.EyeOff, null, tint = Palette.Text, modifier = Modifier.size(22.dp))
                    Text("Spoiler", style = MaterialTheme.typography.labelLarge, color = Palette.Text)
                    Text("Toucher pour voir", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                }
            }
        }
    }
}

/* ---------- Infos d'un message ---------- */

/** Fiche d'infos d'un message : date complète, état, durée de vie, auteur. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageInfoSheet(m: ChatMsg, author: String?, private: Boolean, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
        Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Infos du message", style = MaterialTheme.typography.titleLarge)
            InfoLine("Envoyé", ChatDates.full(m.time))
            if (!m.isMine && author != null) InfoLine("De", author)
            if (m.isMine) {
                val note = if (private) Integrity.deliveryNote(m.status.code, m.time, System.currentTimeMillis()) else null
                InfoLine("État", (note ?: m.status.label).replaceFirstChar { it.uppercase() })
            }
            m.expiresAt?.let { InfoLine("Disparaît", ChatDates.full(it)) }
            HorizontalDivider(color = Palette.Line)
            Text("Chiffré de bout en bout. L'heure est celle du téléphone de l'expéditeur.", style = MaterialTheme.typography.bodySmall, color = Palette.Faint)
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted, modifier = Modifier.width(84.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/* ---------- Choix « spoiler » avant l'envoi d'un média ---------- */

/** Case « Marquer comme spoiler » : le destinataire devra toucher le média pour le voir. */
@Composable
fun SpoilerToggle(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Switch, onClickLabel = if (checked) "Ne plus marquer comme spoiler" else "Marquer comme spoiler") { onChange(!checked) }
            .background(if (checked) Palette.MintPanel else Palette.Surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(LineIcons.EyeOff, null, tint = if (checked) Palette.Mint else Palette.Muted, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text("Marquer comme spoiler", style = MaterialTheme.typography.bodyMedium)
            Text("Caché jusqu'à ce qu'on le touche", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
        }
        if (checked) Icon(LineIcons.Check, "Activé", tint = Palette.Mint, modifier = Modifier.size(20.dp))
    }
}
