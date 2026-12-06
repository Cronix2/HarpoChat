// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.ui.AvatarArt
import app.calc.scientific.ui.art
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.security.Session
import app.calc.scientific.ui.Avatar
import app.calc.scientific.ui.GroupLabel
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.ScreenHeader
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Création d'un groupe ([groupId] nul) ou invitation de contacts dans un groupe existant.
 * Seuls les contacts chiffrés par Olm sont proposés ; un groupe compte 30 membres au plus.
 */
@Composable
fun NewGroupScreen(session: Session, groupId: String?, onBack: () -> Unit, onDone: (String) -> Unit) {
    val post = session.post
    val contacts by remember { post.olmContacts() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val arts by remember { session.repo.summaries() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val members by remember(groupId) { groupId?.let(post::groupMembers) ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val pending by remember(groupId) { groupId?.let(post::outgoingGroupInvites) ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    val picked = remember { mutableStateListOf<String>() }
    val ui = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }

    val active = members.filter { !it.left }
    val excluded = active.mapNotNull { it.contactThreadId }.toSet() + pending.map { it.threadId }
    val shown = contacts.filter { it.id !in excluded }
    val room = AppMessage.GROUP_MAX_MEMBERS - (if (groupId == null) 1 else active.size + pending.size)
    val creating = groupId == null

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        ScreenHeader(if (creating) "Nouveau groupe" else "Inviter des contacts", onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (creating) {
                GroupLabel("Nom du groupe")
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Palette.Surface, RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (name.isEmpty()) Text("Nom du groupe", style = MaterialTheme.typography.bodyLarge, color = Palette.Faint)
                    BasicTextField(
                        value = name,
                        onValueChange = { v -> if (v.toByteArray(Charsets.UTF_8).size <= AppMessage.GROUP_NAME_MAX_BYTES) name = v.replace("\n", " ") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                        cursorBrush = SolidColor(Palette.Mint),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    "Les membres voient combien vous êtes, pas qui vous êtes. Chacun apparaît sous un nom généré, sauf pour ceux qui le connaissent déjà.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted
                )
            }
            GroupLabel("Inviter des contacts")
            if (shown.isEmpty()) {
                Text(
                    "Aucun contact à inviter. Seuls les contacts ajoutés depuis la mise à jour du chiffrement peuvent rejoindre un groupe.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted
                )
            }
            shown.forEach { t ->
                val on = t.id in picked
                ContactPick(t.title, arts.firstOrNull { it.id == t.id }?.art(), on, enabled = on || picked.size < room) { if (on) picked.remove(t.id) else picked.add(t.id) }
            }
            if (room <= 0) Text("Le groupe est complet (30 membres).", style = MaterialTheme.typography.bodySmall, color = Palette.Amber)
            error?.let { Notice(it) }
        }
        PrimaryButton(
            text = if (creating) "Créer le groupe" else "Inviter",
            enabled = picked.isNotEmpty() && (!creating || name.isNotBlank()),
            onClick = {
                val chosen = picked.toList()
                error = null
                ui.launch {
                    var done: String? = null
                    error = actionError {
                        done = if (creating) post.createGroup(name, chosen) else groupId!!.also { post.inviteToGroup(it, chosen) }
                    }
                    done?.let(onDone)
                }
            },
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp)
        )
    }
}

/**
 * Création d'une liste de diffusion ([listId] nul) ou ajout de destinataires à une liste
 * existante. Chaque destinataire reçoit les messages dans sa conversation privée avec moi, sans
 * voir les autres ; une liste compte [PostOffice.MAX_BROADCAST] destinataires au plus.
 */
@Composable
fun NewBroadcastScreen(session: Session, listId: String?, onBack: () -> Unit, onDone: (String) -> Unit) {
    val post = session.post
    val contacts by remember { post.olmContacts() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val arts by remember { session.repo.summaries() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val current by remember(listId) { listId?.let(post::broadcastMembers) ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    val picked = remember { mutableStateListOf<String>() }
    val ui = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    val creating = listId == null
    val shown = contacts.filter { it.id !in current }
    val room = PostOffice.MAX_BROADCAST - current.size

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        ScreenHeader(if (creating) "Nouvelle diffusion" else "Ajouter des destinataires", onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (creating) {
                GroupLabel("Nom de la liste")
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Palette.Surface, RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (name.isEmpty()) Text("Diffusion", style = MaterialTheme.typography.bodyLarge, color = Palette.Faint)
                    BasicTextField(
                        value = name,
                        onValueChange = { v -> if (v.length <= 40) name = v.replace("\n", " ") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
                        cursorBrush = SolidColor(Palette.Mint),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    "Chacun reçoit le message dans votre conversation privée, sans voir les autres destinataires.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted
                )
            }
            GroupLabel("Destinataires")
            if (shown.isEmpty()) Text("Aucun contact à ajouter.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            shown.forEach { t ->
                val on = t.id in picked
                ContactPick(t.title, arts.firstOrNull { it.id == t.id }?.art(), on, enabled = on || picked.size < room) { if (on) picked.remove(t.id) else picked.add(t.id) }
            }
            if (room <= 0) Text("La liste est complète (${PostOffice.MAX_BROADCAST} destinataires).", style = MaterialTheme.typography.bodySmall, color = Palette.Amber)
            error?.let { Notice(it) }
        }
        PrimaryButton(
            text = if (creating) "Créer la liste" else "Ajouter",
            enabled = picked.isNotEmpty(),
            onClick = {
                val chosen = picked.toList()
                error = null
                ui.launch {
                    var done: String? = null
                    error = actionError {
                        done = if (creating) post.createBroadcast(name, chosen) else listId!!.also { post.addToBroadcast(it, chosen) }
                    }
                    done?.let(onDone)
                }
            },
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp)
        )
    }
}

@Composable
private fun ContactPick(title: String, art: AvatarArt?, on: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Avatar(title, size = 42.dp, art = art)
        Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) Palette.Text else Palette.Faint, modifier = Modifier.weight(1f))
        Box(
            Modifier.size(24.dp)
                .background(if (on) Palette.Mint else Palette.Ink, CircleShape)
                .border(1.5.dp, if (on) Palette.Mint else Palette.Faint, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (on) Icon(LineIcons.Check, null, tint = Palette.OnMint, modifier = Modifier.size(15.dp))
        }
    }
}
