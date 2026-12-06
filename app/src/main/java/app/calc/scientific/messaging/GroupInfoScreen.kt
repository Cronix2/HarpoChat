// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.compose.material3.rememberModalBottomSheetState
import app.calc.scientific.ui.Avatars
import app.calc.scientific.ui.AvatarArt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.data.GROUP_ACTIVE
import app.calc.scientific.data.GroupEntity
import app.calc.scientific.data.GroupMemberEntity
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.GroupMemberKey
import app.calc.scientific.e2e.unhex
import app.calc.scientific.security.Session
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.ui.unit.IntSize
import app.calc.scientific.ui.Avatar
import app.calc.scientific.ui.Motion
import app.calc.scientific.ui.bouncyClickable
import app.calc.scientific.ui.Chip
import app.calc.scientific.ui.GroupLabel
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.MintPanel
import app.calc.scientific.ui.ScreenHeader
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.launch

/**
 * Nom affiché de chaque membre actif, tel que je le vois : « Vous », puis mon surnom local,
 * puis le nom de mon contact s'il en est un, puis le nom généré (le même chez tous ceux qui ne le
 * connaissent pas).
 */
fun memberNames(group: GroupEntity, members: List<GroupMemberEntity>, contactTitles: Map<String, String>): Map<Int, String> {
    val generated = GroupNames.assign(group.id.unhex(), members.map { GroupMemberKey(it.rank, it.signingKey) })
    val myKey = Crypto.ed25519Public(group.signingSeed)
    return members.associate { m ->
        m.rank to when {
            m.signingKey.contentEquals(myKey) -> "Vous"
            !m.localName.isNullOrBlank() -> m.localName
            m.contactThreadId != null && contactTitles[m.contactThreadId] != null -> contactTitles.getValue(m.contactThreadId)
            else -> generated.getValue(m.rank)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoScreen(session: Session, groupId: String, onBack: () -> Unit, onInvite: () -> Unit, onDissolved: () -> Unit, onOpenMedia: () -> Unit = {}) {
    val post = session.post
    val group by remember(groupId) { post.group(groupId) }.collectAsStateWithLifecycle(initialValue = null)
    val members by remember(groupId) { post.groupMembers(groupId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val pending by remember(groupId) { post.outgoingGroupInvites(groupId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val thread by remember(groupId) { session.repo.thread(groupId) }.collectAsStateWithLifecycle(initialValue = null)
    val summaries by remember { session.repo.summaries() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var selected by remember { mutableStateOf<GroupMemberEntity?>(null) }
    var confirmDissolve by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    // Dernière action qui n'a pas abouti : affichée dans la page.
    var error by remember { mutableStateOf<String?>(null) }
    val ui = rememberCoroutineScope()
    fun act(then: () -> Unit = {}, block: suspend () -> Unit) {
        error = null
        ui.launch { error = actionError(block); if (error == null) then() }
    }

    val g = group ?: return Column(Modifier.fillMaxSize().background(Palette.Ink)) { ScreenHeader("Groupe", onBack) }
    val active = members.filter { !it.left }
    val titles = remember(summaries) { summaries.associate { it.id to it.title } }
    val names = remember(g, members, titles) { memberNames(g, active, titles) }
    val arts = remember(g, members, summaries) {
        val generated = GroupNames.assign(g.id.unhex(), active.map { GroupMemberKey(it.rank, it.signingKey) })
        val identities = summaries.associate { it.id to it.peerIdentity }
        active.associate { m ->
            m.rank to (m.contactThreadId?.let { identities[it] }?.let(Avatars::forContact) ?: Avatars.forMember(generated.getValue(m.rank), m.signingKey))
        }
    }
    val admin = g.isAdmin && g.state == GROUP_ACTIVE
    // Transfert du rôle : refus reçu (côté administrateur), et si je pourrais reprendre le rôle (côté membre).
    var refusal by remember { mutableStateOf<Int?>(null) }
    var canTakeOver by remember { mutableStateOf(false) }
    LaunchedEffect(g.transferOffer, g.isAdmin, members) {
        refusal = if (g.isAdmin && g.transferOffer < 0) post.lastGroupTransferRefusal(groupId) else null
        canTakeOver = post.canTakeOverGroup(groupId)
    }

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        ScreenHeader(thread?.title.orEmpty(), onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().animateContentSize(Motion.soft(IntSize.VisibilityThreshold))
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            error?.let { Notice(it) }
            TransferPanel(g, names, refusal, canTakeOver, onAnswer = { yes -> act { post.answerGroupTransfer(groupId, yes) } })
            SecondaryButton("Photos, vidéos et vocaux", onOpenMedia, Modifier.fillMaxWidth(), icon = LineIcons.Image)
            GroupLabel(if (active.size > 1) "${active.size} membres" else "1 membre")
            active.forEach { m ->
                val name = names[m.rank].orEmpty()
                val me = name == "Vous" && m.signingKey.contentEquals(Crypto.ed25519Public(g.signingSeed))
                MemberRow(name, arts[m.rank], admin = m.rank == g.adminRank, contact = m.contactThreadId != null && m.localName == null, onClick = if (me) null else ({ selected = m }))
            }
            if (pending.isNotEmpty()) {
                GroupLabel("Invitations envoyées")
                pending.forEach { p -> Text(titles[p.threadId] ?: "Contact", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted) }
            }
            Text(
                "Les noms viennent de votre téléphone : vos contacts sous le nom que vous leur avez donné, les autres sous un nom généré, le même pour tous ceux qui ne les connaissent pas.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint
            )
            if (!g.isAdmin && g.state == GROUP_ACTIVE) {
                if (!confirmLeave) {
                    SecondaryButton("Quitter le groupe", { confirmLeave = true }, Modifier.fillMaxWidth(), danger = true)
                } else {
                    Text("Quitter ce groupe ? Vous ne recevrez plus ses messages.", style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SecondaryButton("Annuler", { confirmLeave = false }, Modifier.weight(1f))
                        SecondaryButton("Quitter", {
                            confirmLeave = false
                            act(onDissolved) { post.leaveGroup(groupId) }
                        }, Modifier.weight(1f), danger = true)
                    }
                }
            }
            if (admin) {
                PrimaryButton("Inviter des contacts", onInvite, Modifier.fillMaxWidth(), icon = LineIcons.Users)
                SecondaryButton("Renommer le groupe", { renaming = true }, Modifier.fillMaxWidth())
                if (!confirmDissolve) {
                    SecondaryButton("Dissoudre le groupe", { confirmDissolve = true }, Modifier.fillMaxWidth(), danger = true)
                } else {
                    Text("Dissoudre définitivement ?", style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SecondaryButton("Annuler", { confirmDissolve = false }, Modifier.weight(1f))
                        SecondaryButton("Dissoudre", {
                            confirmDissolve = false
                            act(onDissolved) { post.dissolveGroup(groupId) }
                        }, Modifier.weight(1f), danger = true)
                    }
                }
            }
        }
    }

    if (renaming) {
        ModalBottomSheet(onDismissRequest = { renaming = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
            RenameGroupSheet(thread?.title.orEmpty()) { n -> renaming = false; act { post.renameGroup(groupId, n) } }
        }
    }

    selected?.let { m ->
        ModalBottomSheet(onDismissRequest = { selected = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
            MemberSheet(
                current = names[m.rank].orEmpty(),
                localName = m.localName,
                canRemove = admin && m.rank != g.myRank,
                onRename = { n -> selected = null; act { post.renameMember(groupId, m.rank, n) } },
                onRemove = { selected = null; act { post.removeFromGroup(groupId, m.rank) } },
                // Seulement vers un de mes contacts : c'est par notre conversation privée que part l'offre.
                onTransfer = if (admin && m.contactThreadId != null && g.transferOffer < 0) ({ selected = null; act { post.offerGroupTransfer(groupId, m.rank) } }) else null
            )
        }
    }
}

@Composable
private fun MemberRow(name: String, art: AvatarArt?, admin: Boolean, contact: Boolean, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.bouncyClickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Avatar(name, size = 42.dp, highlighted = contact, art = art)
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (admin) Chip("Administrateur", fg = Palette.Muted, bg = Palette.Surface)
        if (contact) Chip("Contact")
    }
}

@Composable
private fun RenameGroupSheet(current: String, onRename: (String) -> Unit) {
    var draft by remember { mutableStateOf(current) }
    Column(
        Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Renommer le groupe", style = MaterialTheme.typography.titleLarge)
        Box(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Palette.Surface, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 15.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { v -> if (v.toByteArray(Charsets.UTF_8).size <= AppMessage.GROUP_NAME_MAX_BYTES) draft = v.replace("\n", " ") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Mint),
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text("Le nouveau nom est envoyé à tous les membres.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        PrimaryButton("Renommer", { onRename(draft) }, Modifier.fillMaxWidth(), enabled = draft.isNotBlank() && draft.trim() != current)
    }
}

@Composable
private fun MemberSheet(
    current: String, localName: String?, canRemove: Boolean, onRename: (String?) -> Unit, onRemove: () -> Unit,
    onTransfer: (() -> Unit)? = null
) {
    var draft by remember { mutableStateOf(localName.orEmpty()) }
    var confirmTransfer by remember { mutableStateOf(false) }
    Column(
        Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(current, style = MaterialTheme.typography.titleLarge)
        GroupLabel("Renommer pour moi")
        Box(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Palette.Surface, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 15.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (draft.isEmpty()) Text("Surnom visible sur ce téléphone seulement", style = MaterialTheme.typography.bodyMedium, color = Palette.Faint)
            BasicTextField(
                value = draft,
                onValueChange = { if (it.length <= 40) draft = it.replace("\n", " ") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Mint),
                modifier = Modifier.fillMaxWidth()
            )
        }
        PrimaryButton("Renommer pour moi", { onRename(draft.ifBlank { null }) }, Modifier.fillMaxWidth())
        if (onTransfer != null) {
            if (!confirmTransfer) {
                SecondaryButton("Transférer le rôle d'administrateur", { confirmTransfer = true }, Modifier.fillMaxWidth())
            } else {
                Text(
                    "Proposer à $current de devenir administrateur ? S'il accepte, vous redevenez un membre comme les autres.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.TextSoft
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecondaryButton("Annuler", { confirmTransfer = false }, Modifier.weight(1f))
                    PrimaryButton("Proposer", onTransfer, Modifier.weight(1f))
                }
            }
        }
        if (canRemove) SecondaryButton("Retirer du groupe", onRemove, Modifier.fillMaxWidth(), danger = true)
    }
}

/** Transfert du rôle d'administrateur : offre en attente, refus reçu, ou offre à accepter. */
@Composable
private fun TransferPanel(g: GroupEntity, names: Map<Int, String>, refusal: Int?, canTakeOver: Boolean, onAnswer: (Boolean) -> Unit) {
    when {
        g.isAdmin && g.transferOffer >= 0 -> Notice("Rôle d'administrateur proposé à ${names[g.transferOffer] ?: "ce membre"} : en attente de sa réponse.")
        g.isAdmin && refusal == AppMessage.GroupTransferAnswer.NOT_CONTACT_OF_ALL ->
            Notice("Le transfert n'a pas pu se faire : ce membre ne connaît pas tous les autres, il ne pourrait pas leur transmettre les clés du groupe.")
        g.isAdmin && refusal != null -> Notice("Le membre a refusé de devenir administrateur.")
        !g.isAdmin && g.state == GROUP_ACTIVE && g.transferOffer >= 0 -> MintPanel {
            Text("L'administrateur vous propose de devenir administrateur du groupe.", style = MaterialTheme.typography.bodyLarge)
            if (!canTakeOver) {
                Text(
                    "Vous ne connaissez pas tous les membres : vous ne pourriez pas leur transmettre les clés du groupe. Vous pouvez seulement refuser.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SecondaryButton("Refuser", { onAnswer(false) }, Modifier.weight(1f))
                if (canTakeOver) PrimaryButton("Accepter", { onAnswer(true) }, Modifier.weight(1f))
            }
        }
    }
}

