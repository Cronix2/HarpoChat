// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import androidx.compose.material3.rememberModalBottomSheetState
import app.calc.scientific.messaging.Integrity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import app.calc.scientific.data.EphemeralChoice
import app.calc.scientific.messaging.Mentions
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* ---------- Modèle ---------- */

enum class MessageStatus(val code: Int, val label: String) {
    SENDING(0, "envoi…"), SENT(1, "envoyé"), DELIVERED(2, "remis"), READ(3, "lu");

    companion object {
        fun fromCode(code: Int) = entries.firstOrNull { it.code == code } ?: SENT
    }
}

data class ChatMsg(
    val id: String,
    val text: String,
    /** Epoch millis. */
    val time: Long,
    val isMine: Boolean,
    val status: MessageStatus = MessageStatus.SENT,
    /** Date de destruction si le fil est éphémère. */
    val expiresAt: Long? = null,
    /** Auteur tel que stocké (« me », un contact, ou « rank:N » dans un groupe). */
    val sender: String = ""
)

/* ---------- Écran ---------- */

@Composable
fun ChatScreen(
    title: String,
    verified: Boolean,
    ephemeral: EphemeralChoice,
    messages: List<ChatMsg>,
    onSend: (String) -> Unit,
    onEphemeralChange: (EphemeralChoice) -> Unit,
    onBack: () -> Unit,
    /** Remplace la ligne « Messages conservés » (par exemple « 3 membres »). */
    subtitle: String? = null,
    /** Toucher le titre ouvre la fiche (groupe). */
    onTitleClick: (() -> Unit)? = null,
    /** Bandeau sous l'en-tête (invitations de groupe). */
    banner: (@Composable () -> Unit)? = null,
    /** Ligne de vérification du contact (pas pour un groupe). */
    showTrust: Boolean = true,
    /** Toucher la ligne « non vérifié » ouvre la vérification du contact. */
    onVerify: (() -> Unit)? = null,
    /** Si non nul, la saisie est remplacée par ce texte. */
    inputNotice: String? = null,
    ephemeralEditable: Boolean = true,
    avatar: AvatarArt? = null,
    /** Nom de l'auteur affiché au-dessus d'une bulle reçue (groupe), ou null. */
    authorOf: ((ChatMsg) -> String?)? = null,
    /** Membres mentionnables (groupe) : noms tels que je les vois, proposés après « @ ». */
    mentionNames: List<String> = emptyList(),
    /** Nom d'un rang mentionné, pour afficher les mentions d'un message (groupe). */
    mentionName: ((Int) -> String?)? = null,
    /** Photo anonymisée : caméra intégrée ou galerie (null : indisponible). */
    onCamera: (() -> Unit)? = null,
    onGallery: (() -> Unit)? = null,
    /** Message vocal à voix transformée (null : indisponible). */
    onVoice: (() -> Unit)? = null,
    /** Vidéo anonymisée : caméra de l'app, ou galerie (null : indisponible). */
    onVideo: (() -> Unit)? = null,
    onVideoGallery: (() -> Unit)? = null,
    /** Vocal d'un message (null : pas un vocal). */
    voiceOf: (String) -> VoiceUi? = { null },
    /** Vocal en cours de lecture et son avancement. */
    voicePlaying: String? = null,
    voiceProgress: Float = 0f,
    /** Appui sur un vocal : lire, arrêter, télécharger ou renvoyer selon son état. */
    onVoiceTap: (String) -> Unit = {},
    /** Vidéo d'un message (null : pas une vidéo), ses octets pour la première image, et l'appui. */
    videoOf: (String) -> VideoUi? = { null },
    loadVideo: suspend (String) -> ByteArray? = { null },
    onVideoTap: (String) -> Unit = {},
    /** Photo d'un message (null : message texte). */
    photoOf: (String) -> PhotoUi? = { null },
    /** Appui sur une photo qui n'est pas prête : télécharger ou renvoyer. */
    onPhotoAction: (String) -> Unit = {},
    /** JPEG d'une photo disponible sur ce téléphone. */
    loadPhoto: suspend (String) -> ByteArray? = { null },
    /** Suppression d'un de mes messages chez tout le monde, ou d'un message chez moi seulement. */
    onDeleteForEveryone: ((String) -> Unit)? = null,
    onDeleteForMe: ((String) -> Unit)? = null
) {
    var acting by remember { mutableStateOf<ChatMsg?>(null) }
    var viewing by remember { mutableStateOf<String?>(null) }
    // Valeur avec sélection : choisir une mention replace le curseur en fin de texte.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val draft = field.text
    var showAttach by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    // Premier affichage des messages : en place d'un coup (ni fondu en cascade, ni défilement depuis le haut).
    // Ensuite, chaque nouveau message arrive en fondu et la liste glisse jusqu'à lui.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(messages.size) {
        if (messages.isEmpty()) return@LaunchedEffect
        if (settled) listState.animateScrollToItem(messages.size) else { listState.scrollToItem(messages.size); settled = true }
    }

    NoKeyboardLearning {
        Column(Modifier.fillMaxSize().background(Palette.Ink).imePadding()) {
            ChatHeader(title, verified, ephemeral, onEphemeralChange, onBack, subtitle, onTitleClick, ephemeralEditable, avatar)
            banner?.invoke()
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp)
            ) {
                if (showTrust) item(key = "trust") { TrustLine(verified, onVerify) }
                items(messages, key = { it.id }) { m ->
                    // Une bulle arrive en fondu et pousse les autres avec un léger ressort.
                    Box(if (settled) Modifier.animateItem(Motion.soft(), Motion.soft(IntOffset.VisibilityThreshold), Motion.soft()) else Modifier) {
                        if (m.sender.startsWith(SYSTEM_PREFIX)) {
                            SystemLine(systemText(m, title, authorOf), alert = m.text == Integrity.REJECTED)
                        } else {
                            Bubble(
                                m, if (m.isMine) null else authorOf?.invoke(m), mentionName, photoOf(m.id), loadPhoto,
                                onLongPress = if (onDeleteForMe != null) ({ acting = m }) else null,
                                voice = voiceOf(m.id),
                                voicePlaying = voicePlaying == m.id,
                                voiceProgress = voiceProgress,
                                onVoiceTap = { onVoiceTap(m.id) },
                                video = videoOf(m.id),
                                loadVideo = loadVideo,
                                onVideoTap = { onVideoTap(m.id) }
                            ) { p ->
                                if (p.state == PhotoState.READY) viewing = m.id else onPhotoAction(m.id)
                            }
                        }
                    }
                }
            }
            if (inputNotice != null) {
                InputNotice(inputNotice)
            } else {
                // « @… » en fin de saisie : propose les membres dont le nom commence ainsi.
                val partial = draft.substringAfterLast(' ').substringAfterLast('\n')
                val suggestions = if (partial.startsWith("@")) {
                    mentionNames.filter { it.startsWith(partial.drop(1), ignoreCase = true) }.take(5)
                } else emptyList()
                AnimatedVisibility(
                    visible = suggestions.isNotEmpty(),
                    enter = expandVertically(Motion.soft(IntSize.VisibilityThreshold)) + fadeIn(),
                    exit = shrinkVertically(Motion.soft(IntSize.VisibilityThreshold)) + fadeOut()
                ) {
                    MentionSuggestions(suggestions) { name ->
                        val text = draft.dropLast(partial.length) + "@$name "
                        field = TextFieldValue(text, TextRange(text.length))
                    }
                }
                Composer(
                    draft = field,
                    onDraft = { field = it },
                    onSend = { onSend(draft.trim()); field = TextFieldValue("") },
                    onAttach = { showAttach = true },
                    // Micro de la barre de saisie : directement l'enregistrement, sinon la feuille.
                    onMic = onVoice ?: { showAttach = true }
                )
            }
        }
    }
    viewing?.let { id -> PhotoViewer(id, loadPhoto) { viewing = null } }
    acting?.let { m ->
        MessageActions(
            mine = m.isMine,
            onDismiss = { acting = null },
            onDeleteForEveryone = onDeleteForEveryone?.takeIf { m.isMine }?.let { f -> { acting = null; f(m.id) } },
            onDeleteForMe = { acting = null; onDeleteForMe?.invoke(m.id) }
        )
    }
    if (showAttach) AttachSheet(
        onDismiss = { showAttach = false },
        onCamera = onCamera?.let { f -> { showAttach = false; f() } },
        onGallery = onGallery?.let { f -> { showAttach = false; f() } },
        onVoice = onVoice?.let { f -> { showAttach = false; f() } },
        onVideo = onVideo?.let { f -> { showAttach = false; f() } },
        onVideoGallery = onVideoGallery?.let { f -> { showAttach = false; f() } }
    )
}

@Composable
private fun ChatHeader(
    title: String,
    verified: Boolean,
    ephemeral: EphemeralChoice,
    onEphemeralChange: (EphemeralChoice) -> Unit,
    onBack: () -> Unit,
    subtitle: String?,
    onTitleClick: (() -> Unit)?,
    ephemeralEditable: Boolean,
    avatar: AvatarArt?
) {
    var menu by remember { mutableStateOf(false) }
    Column {
        Row(
            Modifier.statusBarsPadding().fillMaxWidth().padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconAction(LineIcons.Back, "Retour", onBack)
            Avatar(title, size = 40.dp, highlighted = verified, art = avatar)
            Column(
                Modifier.weight(1f).then(
                    if (onTitleClick != null) Modifier.clickable(role = Role.Button, onClickLabel = "Voir la fiche", onClick = onTitleClick) else Modifier
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    if (verified) Icon(LineIcons.ShieldCheck, "Contact vérifié", tint = Palette.Mint, modifier = Modifier.size(15.dp))
                }
                Text(
                    subtitle ?: if (ephemeral == EphemeralChoice.OFF) "Messages conservés" else "Messages éphémères · ${ephemeral.short}",
                    style = MaterialTheme.typography.labelSmall, color = Palette.Muted
                )
            }
            Box {
                Row(
                    Modifier
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .clickable(enabled = ephemeralEditable, role = Role.Button, onClickLabel = "Changer la durée des messages") { menu = true }
                        .padding(vertical = 4.dp)
                        .background(Palette.MintPanel, RoundedCornerShape(18.dp))
                        .border(1.dp, Palette.MintPanelLine, RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(LineIcons.Timer, null, tint = Palette.Mint, modifier = Modifier.size(15.dp))
                    Text(ephemeral.short, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = Palette.Mint)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Palette.Sheet) {
                    Text(
                        "Durée de vie des messages",
                        style = MaterialTheme.typography.labelMedium, color = Palette.Muted,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    EphemeralChoice.entries.forEach { c ->
                        DropdownMenuItem(
                            text = { Text(c.label) },
                            trailingIcon = { if (c == ephemeral) Icon(LineIcons.Check, null, tint = Palette.Mint, modifier = Modifier.size(18.dp)) },
                            onClick = { menu = false; onEphemeralChange(c) }
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = Palette.Line)
    }
}

@Composable
private fun InputNotice(text: String) {
    Column(Modifier.navigationBarsPadding()) {
        HorizontalDivider(color = Palette.Line)
        Text(
            text,
            style = MaterialTheme.typography.bodySmall, color = Palette.Muted, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp)
        )
    }
}

@Composable
private fun TrustLine(verified: Boolean, onVerify: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
        if (verified) {
            Text("Contact vérifié en personne · chiffré de bout en bout", style = MaterialTheme.typography.labelSmall, color = Palette.Faint)
        } else {
            Row(
                Modifier.clip(RoundedCornerShape(12.dp)).background(Palette.AmberBg)
                    .then(if (onVerify != null) Modifier.clickable(role = Role.Button, onClickLabel = "Vérifier le contact", onClick = onVerify) else Modifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(LineIcons.Warning, null, tint = Palette.Amber, modifier = Modifier.size(16.dp))
                Text(
                    "Contact non vérifié : comparez vos codes de sécurité en personne.",
                    style = MaterialTheme.typography.labelSmall, color = Palette.Amber,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (onVerify != null) Text("Vérifier", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = Palette.Amber)
            }
        }
    }
}

@Composable
private fun Bubble(
    m: ChatMsg,
    author: String? = null,
    mentionName: ((Int) -> String?)? = null,
    photo: PhotoUi? = null,
    loadPhoto: suspend (String) -> ByteArray? = { null },
    onLongPress: (() -> Unit)? = null,
    voice: VoiceUi? = null,
    voicePlaying: Boolean = false,
    voiceProgress: Float = 0f,
    onVoiceTap: () -> Unit = {},
    video: VideoUi? = null,
    loadVideo: suspend (String) -> ByteArray? = { null },
    onVideoTap: () -> Unit = {},
    onPhotoTap: (PhotoUi) -> Unit = {}
) {
    val shape = if (m.isMine) RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp) else RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.isMine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier
                .widthIn(max = 290.dp)
                .clip(shape)
                .then(if (onLongPress != null) Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress, onLongClickLabel = "Actions sur le message") else Modifier)
                .background(if (m.isMine) Palette.MintBubble else Palette.Surface, shape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (author != null) Text(author, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = Palette.Mint)
            val textColor = if (m.isMine) Palette.MintText.copy(alpha = 0.95f) else Palette.Text
            if (photo != null) {
                PhotoContent(m.id, photo, m.isMine, loadPhoto, onLongPress) { onPhotoTap(photo) }
            } else if (voice != null) {
                VoiceContent(voice, m.isMine, voicePlaying, voiceProgress, onLongPress, onVoiceTap)
            } else if (video != null) {
                VideoContent(m.id, video, m.isMine, loadVideo, onLongPress, onVideoTap)
            } else if (mentionName == null) {
                Text(m.text, style = MaterialTheme.typography.bodyMedium, color = textColor)
            } else {
                Text(withMentions(m.text, mentionName), style = MaterialTheme.typography.bodyMedium, color = textColor)
            }
            Text(
                // Conversation privée (pas de mentions) : un message jamais remis est signalé.
                meta(m, private = mentionName == null),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize * 0.92f),
                color = if (m.isMine) Palette.MintBubbleMeta else Palette.Faint,
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}

/** Mentions affichées « @Nom » selon les noms de ce téléphone, en couleur d'accent. */
private fun withMentions(body: String, nameOf: (Int) -> String?): AnnotatedString = buildAnnotatedString {
    Mentions.parse(body).forEach { p ->
        when (p) {
            is Mentions.Part.Text -> append(p.text)
            is Mentions.Part.Mention -> withStyle(SpanStyle(color = Palette.Mint, fontWeight = FontWeight.SemiBold)) {
                append("@" + (nameOf(p.rank) ?: "Membre"))
            }
        }
    }
}

@Composable
private fun MentionSuggestions(names: List<String>, onPick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Palette.Sheet).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        names.forEach { n ->
            Text(
                "@$n",
                style = MaterialTheme.typography.labelLarge, color = Palette.Mint,
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button) { onPick(n) }
                    .background(Palette.MintPanel, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

private fun meta(m: ChatMsg, private: Boolean): String {
    val parts = mutableListOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(m.time)))
    if (m.isMine) parts += (if (private) Integrity.deliveryNote(m.status.code, m.time, System.currentTimeMillis()) else null) ?: m.status.label
    m.expiresAt?.let { parts += "disparaît dans ${remaining(it - System.currentTimeMillis())}" }
    return parts.joinToString(" · ")
}

private fun remaining(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(1)
    return when {
        min < 60 -> "$min min"
        min < 48 * 60 -> "${min / 60} h"
        else -> "${min / (24 * 60)} j"
    }
}

@Composable
private fun Composer(draft: TextFieldValue, onDraft: (TextFieldValue) -> Unit, onSend: () -> Unit, onAttach: () -> Unit, onMic: () -> Unit) {
    Column(Modifier.navigationBarsPadding()) {
        HorizontalDivider(color = Palette.Line)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RoundAction(LineIcons.Plus, "Joindre une photo, un message vocal ou un fichier", onAttach)
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).background(Palette.Surface, RoundedCornerShape(22.dp))
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (draft.text.isEmpty()) Text("Message", style = MaterialTheme.typography.bodyMedium, color = Palette.Faint)
                BasicTextField(
                    value = draft,
                    onValueChange = onDraft,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = Palette.Text),
                    cursorBrush = SolidColor(Palette.Mint),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            // Micro et envoi s'échangent avec un petit rebond au lieu de clignoter.
            AnimatedContent(
                targetState = draft.text.isBlank(),
                transitionSpec = {
                    (scaleIn(Motion.soft(), initialScale = 0.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut())
                },
                label = "envoi"
            ) { empty ->
                if (empty) RoundAction(LineIcons.Mic, "Message vocal", onMic, filled = true)
                else RoundAction(LineIcons.Send, "Envoyer", onSend, filled = true)
            }
        }
    }
}

@Composable
private fun RoundAction(icon: ImageVector, description: String, onClick: () -> Unit, filled: Boolean = false) {
    val press = rememberPress()
    IconButton(
        onClick = onClick,
        interactionSource = press,
        modifier = Modifier.pressScale(press).size(44.dp).background(if (filled) Palette.Mint else Palette.Surface, CircleShape)
    ) {
        Icon(icon, description, tint = if (filled) Palette.OnMint else Palette.Text, modifier = Modifier.size(20.dp))
    }
}

/** Pièces jointes : photos anonymisées et voix transformée actives ; fichiers annoncés. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttachSheet(
    onDismiss: () -> Unit, onCamera: (() -> Unit)?, onGallery: (() -> Unit)?, onVoice: (() -> Unit)?,
    onVideo: (() -> Unit)?, onVideoGallery: (() -> Unit)?
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
        Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Joindre", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
            AttachRow(LineIcons.Camera, "Caméra", "Visages masqués avant l'envoi, rien n'est enregistré", onCamera)
            AttachRow(LineIcons.Image, "Galerie", "Visages masqués et position retirée avant l'envoi", onGallery)
            AttachRow(LineIcons.Mic, "Message vocal", "Voix transformée sur ce téléphone avant l'envoi", onVoice)
            AttachRow(LineIcons.Video, "Vidéo", "Visages masqués et voix transformée, rien n'est enregistré", onVideo)
            AttachRow(LineIcons.VideoFile, "Vidéo de la galerie", "Visages masqués, voix transformée, 30 secondes au plus", onVideoGallery)
            AttachRow(LineIcons.File, "Fichier", "Métadonnées retirées")
            Text(
                "Les fichiers arrivent avec une prochaine version.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun AttachRow(icon: ImageVector, title: String, hint: String, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.bouncyClickable(role = Role.Button, onClick = onClick) else Modifier).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(40.dp).background(Palette.Surface, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Palette.Mint, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        if (onClick == null) Chip("Bientôt", fg = Palette.Muted, bg = Palette.Surface)
        else Icon(LineIcons.ChevronRight, null, tint = Palette.Faint, modifier = Modifier.size(18.dp))
    }
}

/** Préfixe de l'auteur d'une ligne système (signalement de capture). */
private const val SYSTEM_PREFIX = "sys:"

/** Texte d'une ligne système : « Capture d'écran signalée » chez moi, « Bob a tenté… » chez l'autre. */
private fun systemText(m: ChatMsg, title: String, authorOf: ((ChatMsg) -> String?)?): String {
    if (m.text == Integrity.REJECTED) return "Un message reçu a été rejeté : il avait été modifié en chemin ou ne venait pas de votre contact."
    val recording = m.text.endsWith("recording")
    val author = m.sender.removePrefix(SYSTEM_PREFIX)
    if (author == "me") return if (recording) "Enregistrement de l'écran signalé" else "Capture d'écran signalée"
    val name = authorOf?.invoke(m.copy(sender = author)) ?: title
    return if (recording) "$name a tenté d'enregistrer l'écran" else "$name a tenté une capture d'écran"
}

@Composable
private fun SystemLine(text: String, alert: Boolean = false) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.background(Palette.Surface, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(LineIcons.Warning, null, tint = if (alert) Palette.Amber else Palette.Muted, modifier = Modifier.size(14.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, color = if (alert) Palette.Amber else Palette.Muted, textAlign = TextAlign.Center)
        }
    }
}

/** Actions d'un message : supprimer pour tout le monde (mes messages), ou pour moi. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageActions(mine: Boolean, onDismiss: () -> Unit, onDeleteForEveryone: (() -> Unit)?, onDeleteForMe: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
        Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Message", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 4.dp))
            if (onDeleteForEveryone != null) {
                SecondaryButton("Supprimer pour tout le monde", onDeleteForEveryone, Modifier.fillMaxWidth(), danger = true, icon = LineIcons.Trash)
            }
            SecondaryButton("Supprimer pour moi", onDeleteForMe, Modifier.fillMaxWidth(), icon = LineIcons.Trash)
            Text(
                if (mine) "Pour tout le monde : le message disparaît aussi chez les autres, sans laisser de trace."
                else "Vous ne pouvez supprimer chez les autres que vos propres messages.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint
            )
        }
    }
}
