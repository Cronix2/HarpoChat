// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.ui.ChatMsg
import app.calc.scientific.ui.GroupLabel
import app.calc.scientific.ui.IconAction
import app.calc.scientific.data.ThreadSummary
import app.calc.scientific.data.THREAD_BROADCAST
import androidx.compose.foundation.layout.size
import app.calc.scientific.ui.AvatarArt
import app.calc.scientific.ui.Avatar
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import app.calc.scientific.ui.art
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.background
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.data.EphemeralChoice
import app.calc.scientific.data.GROUP_ACTIVE
import app.calc.scientific.data.GROUP_DISSOLVED
import app.calc.scientific.data.GROUP_LEFT
import app.calc.scientific.data.GROUP_FULL
import app.calc.scientific.data.GROUP_PENDING
import app.calc.scientific.data.GROUP_REMOVED
import app.calc.scientific.data.GroupInviteEntity
import app.calc.scientific.data.THREAD_GROUP
import app.calc.scientific.security.Session
import app.calc.scientific.ui.ChatScreen
import app.calc.scientific.ui.MintPanel
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import app.calc.scientific.data.ATT_DOWNLOADING
import app.calc.scientific.data.ATT_DOWNLOAD_FAILED
import app.calc.scientific.data.ATT_REMOTE
import app.calc.scientific.data.ATT_UPLOADING
import app.calc.scientific.data.ATT_UPLOAD_FAILED
import app.calc.scientific.data.AttachmentMeta
import app.calc.scientific.ui.PhotoState
import app.calc.scientific.ui.CaptureWatcher
import app.calc.scientific.ui.PhotoUi
import androidx.compose.runtime.DisposableEffect
import app.calc.scientific.data.KIND_PHOTO
import app.calc.scientific.data.KIND_VOICE
import app.calc.scientific.media.voice.AacCodec
import app.calc.scientific.media.voice.VoiceMorph
import app.calc.scientific.media.voice.VoicePlayer
import app.calc.scientific.ui.VoiceUi
import app.calc.scientific.ui.VideoUi
import app.calc.scientific.data.KIND_VIDEO
import app.calc.scientific.data.AttachmentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Conversation [threadId] : titre, vérification et durée éphémère viennent de la base. */
@Composable
fun ChatRoute(
    session: Session,
    threadId: String,
    onBack: () -> Unit,
    onOpenGroupInfo: (String) -> Unit,
    onAddRecipients: () -> Unit = {},
    onOpenThread: (String) -> Unit,
    onCamera: () -> Unit = {},
    onGallery: () -> Unit = {},
    onVoice: () -> Unit = {},
    onVerify: () -> Unit = {},
    onAddContact: () -> Unit = {},
    onVideo: () -> Unit = {},
    onVideoGallery: () -> Unit = {},
    onOpenVideo: (String) -> Unit = {},
    onOpenMedia: () -> Unit = {}
) {
    val repo = session.repo
    val post = session.post
    val thread by remember(threadId) { repo.thread(threadId) }.collectAsStateWithLifecycle(initialValue = null)
    val messages by remember(threadId) { repo.messages(threadId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val invites by remember(threadId) { post.incomingGroupInvites(threadId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val group by remember(threadId) { post.group(threadId) }.collectAsStateWithLifecycle(initialValue = null)
    val members by remember(threadId) { post.groupMembers(threadId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    // Contact d'avant Olm : conversation archivée, en lecture seule.
    val legacy by remember(threadId) { post.isLegacy(threadId) }.collectAsStateWithLifecycle(initialValue = false)
    val summaries by remember { repo.summaries() }.collectAsStateWithLifecycle(initialValue = emptyList())
    // Photos du fil (sans leurs JPEG) et progression des transferts en cours.
    val photoRows by remember(threadId) { session.db.attachmentDao().metaForThreadFlow(threadId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val transfers by post.attachments.progress.collectAsStateWithLifecycle()
    val photos = remember(photoRows, transfers) {
        photoRows.filter { it.kind == KIND_PHOTO }.associate { it.messageId to it.toUi(transfers[it.messageId]) }
    }
    val voices = remember(photoRows, transfers) {
        photoRows.filter { it.kind == KIND_VOICE }.associate { it.messageId to it.toVoiceUi(transfers[it.messageId]) }
    }
    val videos = remember(photoRows, transfers) {
        photoRows.filter { it.kind == KIND_VIDEO }.associate { it.messageId to it.toVideoUi(transfers[it.messageId]) }
    }
    // Lecture des vocaux : un seul à la fois, arrêtée en quittant la conversation (et au verrouillage).
    val uiScope = rememberCoroutineScope()
    val player = remember { VoicePlayer(uiScope) }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    val playing by player.playing.collectAsStateWithLifecycle()
    val position by player.position.collectAsStateWithLifecycle()

    var renaming by remember { mutableStateOf(false) }

    // Tout message affiché est lu.
    // Accusés de lecture envoyés dans la portée de session (ils survivent à la sortie de l'écran).
    LaunchedEffect(threadId, messages.size) { session.scope.launch { post.markRead(threadId) } }

    val isGroup = thread?.kind == THREAD_GROUP
    val isBroadcast = thread?.kind == THREAD_BROADCAST
    val recipients by remember(threadId) { post.broadcastMembers(threadId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    var showRecipients by remember { mutableStateOf(false) }
    val count = members.count { !it.left }
    // Noms des auteurs tels que je les vois (membres partis compris, pour leurs anciens messages).
    val names = remember(group, members, summaries) {
        group?.let { g -> memberNames(g, members, summaries.associate { it.id to it.title }) }.orEmpty()
    }
    // Membres actifs que je peux mentionner (pas moi).
    val mentionable = remember(group, members, names) {
        members.filter { !it.left && it.rank != group?.myRank }.mapNotNull { m -> names[m.rank]?.let { m.rank to it } }
    }
    // Tentative de capture pendant que la conversation est affichée : signalée aux interlocuteurs.
    CaptureWatcher { kind ->
        val active = if (isGroup) group?.state == GROUP_ACTIVE else thread != null && !legacy && !isBroadcast
        if (active) session.scope.launch { post.reportCapture(threadId, kind) }
    }
    // Citations d'un message rangé dans un autre fil (une liste de diffusion, chez l'expéditeur).
    var quoted by remember(threadId) { mutableStateOf(emptyMap<String, ChatMsg>()) }
    LaunchedEffect(messages) {
        val known = messages.mapTo(HashSet()) { it.id }
        val missing = messages.mapNotNull { it.replyTo }.filter { it !in known && it !in quoted }
        if (missing.isNotEmpty()) quoted = quoted + missing.mapNotNull { id -> repo.messageUi(id)?.let { id to it } }
    }
    ChatScreen(
        quoted = quoted,
        title = thread?.title.orEmpty(),
        verified = thread?.verified == true,
        ephemeral = EphemeralChoice.of(thread?.ephemeralSeconds ?: 0),
        messages = messages,
        // Envoi dans la portée de session : il survit à la navigation, pas au verrouillage.
        // Dans un groupe, « @Nom » devient la mention du membre (chacun la verra avec ses propres noms).
        onSend = { text, replyTo -> session.scope.launch { post.send(threadId, if (isGroup) Mentions.encode(text, mentionable) else text, replyTo) } },
        onEphemeralChange = { c ->
            session.scope.launch { if (isGroup) post.setGroupTtl(threadId, c.seconds) else repo.setEphemeral(threadId, c.seconds) }
        },
        onBack = onBack,
        // Hors d'un groupe actif (en attente, retiré, dissous), la liste locale n'est plus à jour : pas de compte.
        subtitle = when {
            isBroadcast -> "Diffusion · ${recipients.size} destinataire${if (recipients.size > 1) "s" else ""}"
            !isGroup -> null
            group?.state != GROUP_ACTIVE -> "Groupe"
            count > 1 -> "$count membres"
            else -> "1 membre"
        },
        // Groupe : la fiche ; contact : sa fiche (renommage et vérification).
        onTitleClick = when {
            isGroup && group != null -> ({ onOpenGroupInfo(threadId) })
            isBroadcast -> ({ showRecipients = true })
            !isGroup && thread != null -> ({ renaming = true })
            else -> null
        },
        banner = if (legacy) ({
            LegacyBanner(onAddContact = onAddContact, onDelete = {
                // Dans la portée de session : la suppression survit à la sortie de l'écran.
                val job = session.scope.launch { post.deleteLegacyContact(threadId) }
                uiScope.launch { job.join(); onBack() }
            })
        }) else if (isGroup && group?.let { !it.isAdmin && it.state == GROUP_ACTIVE && it.transferOffer >= 0 } == true) ({
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                MintPanel {
                    Text("L'administrateur vous propose de devenir administrateur.", style = MaterialTheme.typography.bodyMedium)
                    PrimaryButton("Voir la proposition", { onOpenGroupInfo(threadId) }, Modifier.fillMaxWidth())
                }
            }
        }) else if (!isGroup && invites.isNotEmpty()) ({
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                invites.forEach { inv -> InviteCard(inv, session, onOpenThread) }
            }
        }) else null,
        showTrust = !isGroup && !isBroadcast && !legacy,
        onVerify = if (!isGroup && !isBroadcast && thread != null) onVerify else null,
        onCamera = onCamera,
        onGallery = onGallery,
        photoOf = { photos[it] },
        onPhotoAction = { id ->
            when (photos[id]?.state) {
                PhotoState.REMOTE, PhotoState.DOWNLOAD_FAILED -> post.attachments.download(id)
                PhotoState.SEND_FAILED -> post.attachments.retry(id)
                else -> Unit
            }
        },
        loadPhoto = { id -> session.db.attachmentDao().data(id) },
        onVoice = onVoice,
        videoOf = { videos[it] },
        loadVideo = { id -> AttachmentStore.get(session.db, id) },
        onVideoTap = { id ->
            when (videos[id]?.state) {
                PhotoState.REMOTE, PhotoState.DOWNLOAD_FAILED -> post.attachments.download(id)
                PhotoState.SEND_FAILED -> post.attachments.retry(id)
                PhotoState.READY, PhotoState.SENDING -> onOpenVideo(id)
                else -> Unit
            }
        },
        onVideo = if (legacy) null else onVideo,
        onVideoGallery = if (legacy) null else onVideoGallery,
        voiceOf = { voices[it] },
        voicePlaying = playing,
        voiceProgress = position,
        onVoiceTap = { id ->
            val v = voices[id]
            when (v?.state) {
                PhotoState.REMOTE, PhotoState.DOWNLOAD_FAILED -> post.attachments.download(id)
                PhotoState.SEND_FAILED -> post.attachments.retry(id)
                PhotoState.READY, PhotoState.SENDING -> if (playing == id) player.stop() else uiScope.launch {
                    // Décodé en mémoire à chaque lecture, coupé à la durée annoncée.
                    val pcm = withContext(Dispatchers.Default) {
                        session.db.attachmentDao().data(id)?.let { AacCodec.decode(it, v.durationMs * (VoiceMorph.FS / 1000)) }
                    }
                    if (pcm != null) player.play(id, pcm) { pcm.fill(0) }
                }
                else -> Unit
            }
        },
        // Conversation archivée : plus rien ne part, la suppression ne vaut que pour moi.
        onDeleteForEveryone = if (legacy) null else ({ id -> session.scope.launch { post.deleteForEveryone(threadId, id) } }),
        onDeleteForMe = { id -> session.scope.launch { post.deleteForMe(id) } },
        inputNotice = if (legacy) "Conversation archivée" else if (!isGroup) null else when (group?.state) {
            null, GROUP_PENDING -> "En attente de l'administrateur"
            GROUP_REMOVED -> "Vous avez été retiré du groupe"
            GROUP_DISSOLVED -> "Ce groupe a été dissous"
            GROUP_LEFT -> "Vous avez quitté le groupe"
            GROUP_FULL -> "Ce groupe était complet : l'administrateur peut vous réinviter"
            else -> null
        },
        // Dans un groupe, la durée de vie est réglée par l'administrateur.
        ephemeralEditable = !isGroup || (group?.isAdmin == true && group?.state == GROUP_ACTIVE),
        mentionNames = mentionable.map { it.second },
        mentionName = if (isGroup) ({ r -> names[r] }) else null,
        avatar = summaries.firstOrNull { it.id == threadId }?.art(),
        authorOf = if (isGroup) ({ m -> m.sender.removePrefix(GroupMail.SENDER_RANK).toIntOrNull()?.let { names[it] } ?: "Membre" }) else null
    )
    if (showRecipients) {
        BroadcastSheet(
            title = thread?.title.orEmpty(),
            recipients = recipients.mapNotNull { id -> summaries.firstOrNull { it.id == id } },
            onDismiss = { showRecipients = false },
            onAdd = { showRecipients = false; onAddRecipients() },
            onRemove = { id -> session.scope.launch { post.removeFromBroadcast(threadId, id) } },
            onRename = { n -> session.scope.launch { repo.renameThread(threadId, n) } },
            onDelete = {
                showRecipients = false
                val job = session.scope.launch { post.deleteBroadcast(threadId) }
                uiScope.launch { job.join(); onBack() }
            }
        )
    }
    if (renaming && !isBroadcast) {
        thread?.let { t ->
            ContactSheet(
                t.title, t.verified, summaries.firstOrNull { it.id == threadId }?.art(),
                onDismiss = { renaming = false },
                onVerify = if (legacy) null else ({ renaming = false; onVerify() }),
                mediaCount = photoRows.size,
                onMedia = { renaming = false; onOpenMedia() },
                // Dans la portée de session : la suppression survit à la fermeture de la fiche.
                onDelete = if (legacy) null else ({
                    val job = session.scope.async { post.deleteContact(threadId) }
                    job.await().also { if (it == null) { renaming = false; onBack() } }
                })
            ) { n ->
                renaming = false
                session.scope.launch { repo.renameThread(threadId, n) }
            }
        }
    }
}

/**
 * Fiche d'un contact : le renommer (le nom n'est visible que sur ce téléphone, et dans les groupes
 * pour moi) et ouvrir sa vérification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactSheet(
    current: String,
    verified: Boolean,
    art: AvatarArt?,
    onDismiss: () -> Unit,
    onVerify: (() -> Unit)?,
    mediaCount: Int,
    onMedia: () -> Unit,
    onDelete: (suspend () -> ContactRemoval.Blocker?)?,
    onRename: (String) -> Unit
) {
    var draft by remember { mutableStateOf(current) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf<ContactRemoval.Blocker?>(null) }
    val ui = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Identité : image, nom, état de vérification.
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Avatar(current, size = 72.dp, highlighted = verified, art = art)
                Text(current, style = MaterialTheme.typography.headlineSmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(if (verified) LineIcons.ShieldCheck else LineIcons.Warning, null, tint = if (verified) Palette.Mint else Palette.Amber, modifier = Modifier.size(16.dp))
                    Text(if (verified) "Vérifié en personne" else "Ajouté à distance", style = MaterialTheme.typography.labelLarge, color = if (verified) Palette.Mint else Palette.Amber)
                }
            }
            // Actions rapides.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickAction(LineIcons.Brush, "Renommer", Modifier.weight(1f)) { renaming = !renaming }
                QuickAction(LineIcons.Image, if (mediaCount > 0) "Médias · $mediaCount" else "Médias", Modifier.weight(1f), onMedia)
                // Un contact ajouté en personne est vérifié d'office : le code ne sert qu'aux contacts invités à distance.
                if (onVerify != null && !verified) QuickAction(LineIcons.ShieldCheck, "Vérifier", Modifier.weight(1f), onVerify)
            }
            AnimatedVisibility(renaming) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Palette.Surface, RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = draft,
                            onValueChange = { if (it.length <= 40) draft = it.replace("\n", " ") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                            cursorBrush = SolidColor(Palette.Mint),
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Nom du contact" }
                        )
                    }
                    Text("Visible sur ce téléphone seulement.", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                    PrimaryButton("Enregistrer", { onRename(draft.trim()) }, Modifier.fillMaxWidth(), enabled = draft.isNotBlank() && draft.trim() != current)
                }
            }
            if (onDelete != null) {
                HorizontalDivider(color = Palette.Line)
                AnimatedContent(targetState = blocked to confirmDelete, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) }, label = "suppression") { (b, confirming) ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when {
                            b != null -> Text(
                                if (b.contactIsAdmin) "Il administre « ${b.groupTitle} » : quittez d'abord ce groupe."
                                else "Il est membre de « ${b.groupTitle} », que vous administrez : retirez-le d'abord du groupe.",
                                style = MaterialTheme.typography.bodySmall, color = Palette.Amber
                            )
                            !confirming -> SecondaryButton("Supprimer le contact", { confirmDelete = true }, Modifier.fillMaxWidth(), danger = true, icon = LineIcons.Trash)
                            else -> {
                                Text(
                                    "Conversation, médias et clés seront effacés de ce téléphone. Pour vous réécrire, il faudra refaire l'ajout.",
                                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SecondaryButton("Annuler", { confirmDelete = false }, Modifier.weight(1f))
                                    SecondaryButton("Supprimer", {
                                        ui.launch { blocked = onDelete(); confirmDelete = false }
                                    }, Modifier.weight(1f), danger = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Fiche d'une liste de diffusion : nom, destinataires (retirer, ajouter), suppression de la liste. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BroadcastSheet(
    title: String,
    recipients: List<ThreadSummary>,
    onDismiss: () -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit
) {
    var draft by remember { mutableStateOf(title) }
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(LineIcons.Broadcast, null, tint = Palette.Mint, modifier = Modifier.size(24.dp))
                Text("Liste de diffusion", style = MaterialTheme.typography.titleLarge)
            }
            Text("Chacun reçoit vos messages dans sa conversation privée avec vous, sans voir les autres.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).background(Palette.Surface, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 13.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { if (it.length <= 40) draft = it.replace("\n", " ") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                        cursorBrush = SolidColor(Palette.Mint),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Nom de la liste" }
                    )
                }
                if (draft.isNotBlank() && draft.trim() != title) SecondaryButton("Enregistrer", { onRename(draft.trim()) })
            }
            GroupLabel("${recipients.size} destinataire${if (recipients.size > 1) "s" else ""}")
            recipients.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(r.title, size = 40.dp, highlighted = r.verified, art = r.art())
                    Text(r.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    IconAction(LineIcons.Close, "Retirer ${r.title}", { onRemove(r.id) }, tint = Palette.Muted)
                }
            }
            if (recipients.size < PostOffice.MAX_BROADCAST) SecondaryButton("Ajouter des destinataires", onAdd, Modifier.fillMaxWidth(), icon = LineIcons.Plus)
            HorizontalDivider(color = Palette.Line)
            if (!confirmDelete) SecondaryButton("Supprimer la liste", { confirmDelete = true }, Modifier.fillMaxWidth(), danger = true, icon = LineIcons.Trash)
            else {
                Text("La liste et ses messages disparaissent de ce téléphone. Les conversations privées restent.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecondaryButton("Annuler", { confirmDelete = false }, Modifier.weight(1f))
                    SecondaryButton("Supprimer", onDelete, Modifier.weight(1f), danger = true)
                }
            }
        }
    }
}

/** Bouton d'action rapide de la fiche : icône au-dessus d'un libellé court. */
@Composable
private fun QuickAction(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onClick)
            .background(Palette.Surface, RoundedCornerShape(16.dp)).padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, null, tint = Palette.Mint, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = Palette.Text, textAlign = TextAlign.Center)
    }
}

@Composable
private fun InviteCard(inv: GroupInviteEntity, session: Session, onOpenThread: (String) -> Unit) {
    val ui = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    MintPanel {
        Text("Invitation au groupe ${inv.name}", style = MaterialTheme.typography.bodyLarge)
        Text(if (inv.memberCount > 1) "${inv.memberCount} membres" else "1 membre", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        error?.let { Notice(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("Refuser", {
                error = null
                val job = session.scope.async { actionError { session.post.declineGroup(inv.groupId, inv.threadId) } }
                ui.launch { error = job.await() }
            }, Modifier.weight(1f))
            PrimaryButton("Rejoindre", {
                error = null
                // Acceptation dans la portée de session (elle survit à la navigation), puis ouverture du groupe.
                val job = session.scope.async { actionError { session.post.acceptGroup(inv.groupId, inv.threadId) } }
                ui.launch { error = job.await(); if (error == null) onOpenThread(inv.groupId) }
            }, Modifier.weight(1f))
        }
    }
}

/**
 * Bandeau d'un contact d'avant Olm : l'ancien chiffrement a disparu, la conversation est archivée.
 * On peut refaire l'ajout, ou supprimer le contact (confirmation dans le bandeau).
 */
@Composable
private fun LegacyBanner(onAddContact: () -> Unit, onDelete: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(
            Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(18.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!confirming) {
                Text("Ancien chiffrement", style = MaterialTheme.typography.titleSmall, color = Palette.Text)
                Text(
                    "Ce contact a été ajouté avant le chiffrement actuel. La conversation est archivée : vous pouvez la relire, mais plus rien ne part ni n'arrive. Refaites l'ajout pour continuer à vous écrire.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecondaryButton("Supprimer", { confirming = true }, Modifier.weight(1f), danger = true)
                    PrimaryButton("Ajouter à nouveau", onAddContact, Modifier.weight(1f))
                }
            } else {
                Text("Supprimer ce contact ?", style = MaterialTheme.typography.titleSmall, color = Palette.Text)
                Text(
                    "La conversation, ses photos et ses vocaux seront effacés de ce téléphone. Votre contact n'en saura rien.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecondaryButton("Annuler", { confirming = false }, Modifier.weight(1f))
                    SecondaryButton("Supprimer", onDelete, Modifier.weight(1f), danger = true)
                }
            }
        }
    }
}

/** État d'une vidéo pour la bulle. */
private fun AttachmentMeta.toVideoUi(p: AttachmentPost.Progress?): VideoUi = toUi(p).let {
    VideoUi(it.state, durationMs, width, height, length, it.done, it.total)
}

/** État d'un vocal pour la bulle. */
private fun AttachmentMeta.toVoiceUi(p: AttachmentPost.Progress?): VoiceUi = toUi(p).let {
    VoiceUi(it.state, durationMs, waveform, it.done, it.total)
}

/** État d'une photo pour la bulle. */
private fun AttachmentMeta.toUi(p: AttachmentPost.Progress?): PhotoUi = PhotoUi(
    state = when (state) {
        ATT_UPLOADING -> PhotoState.SENDING
        ATT_UPLOAD_FAILED -> PhotoState.SEND_FAILED
        ATT_REMOTE -> PhotoState.REMOTE
        ATT_DOWNLOADING -> PhotoState.DOWNLOADING
        ATT_DOWNLOAD_FAILED -> PhotoState.DOWNLOAD_FAILED
        else -> PhotoState.READY // ATT_SENT, ATT_READY
    },
    width = width, height = height, length = length,
    done = p?.done ?: 0, total = p?.total ?: 0
)
