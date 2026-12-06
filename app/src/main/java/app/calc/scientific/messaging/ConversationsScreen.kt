// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.data.THREAD_BROADCAST
import app.calc.scientific.ui.CapFontScale
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import app.calc.scientific.ui.SpyBanner
import app.calc.scientific.ui.art
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.calc.scientific.data.THREAD_GROUP
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.ui.unit.IntOffset
import app.calc.scientific.ui.Motion
import app.calc.scientific.ui.bouncyClickable
import app.calc.scientific.ui.pressScale
import app.calc.scientific.ui.rememberPress
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.data.EphemeralChoice
import app.calc.scientific.data.NetworkStatus
import app.calc.scientific.data.SENDER_ME
import app.calc.scientific.data.ThreadSummary
import app.calc.scientific.security.ProtectionLevel
import app.calc.scientific.security.Session
import app.calc.scientific.ui.Avatar
import app.calc.scientific.ui.Chip
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.NoKeyboardLearning
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun ConversationsScreen(
    session: Session,
    protection: ProtectionLevel,
    onOpenThread: (String) -> Unit,
    onAddContact: () -> Unit,
    onNewGroup: () -> Unit,
    onNewBroadcast: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onLock: () -> Unit,
    onOpenMedia: () -> Unit = {}
) {
    // Nul tant que la base n'a pas répondu : ni « aucune conversation » ni apparition en cascade à l'ouverture.
    val loaded by session.repo.summaries().collectAsStateWithLifecycle(initialValue = null)
    val threads = loaded.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    var showNetwork by remember { mutableStateOf(false) }
    val net by session.mesh.status.collectAsStateWithLifecycle()
    val requests by session.post.incomingRequests.collectAsStateWithLifecycle(initialValue = emptyList())
    val directory by remember { session.post.groupDirectory() }.collectAsStateWithLifecycle(initialValue = emptyMap())
    // Noms des membres de chaque groupe tels que je les vois, pour l'aperçu « Nom : message ».
    val groupNames = remember(directory, threads) {
        val titles = threads.associate { it.id to it.title }
        directory.mapValues { (_, gm) -> memberNames(gm.first, gm.second, titles) }
    }
    val shown = remember(threads, query) {
        if (query.isBlank()) threads
        else threads.filter { it.title.contains(query, true) || it.lastBody.orEmpty().contains(query, true) }
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 260.dp)
        ) {
            item(key = "header") {
                Header(query, { query = it }, net, onLock, onOpenSettings, onNetwork = { showNetwork = true }, onMedia = onOpenMedia)
            }
            item(key = "spy") { SpyBanner() }
            if (requests.isNotEmpty()) {
                item(key = "requests") { Box(Modifier.animateItem(Motion.soft(), Motion.soft(IntOffset.VisibilityThreshold), Motion.soft())) { RequestsBanner(requests.size, onAddContact) } }
            }
            if (loaded == null) {
                items(4, key = { "skeleton-$it" }) { SkeletonRow(it) }
            } else if (threads.isEmpty()) {
                item(key = "empty") { EmptyState() }
            } else {
                items(shown, key = { it.id }) { t ->
                    // Une conversation qui remonte en tête glisse à sa place au lieu de sauter.
                    Box(Modifier.animateItem(Motion.soft(), Motion.soft(IntOffset.VisibilityThreshold), Motion.soft())) {
                        ThreadRow(t, groupNames[t.id]) { onOpenThread(t.id) }
                    }
                }
                item(key = "consent") {
                    Text(
                        "Personne ne peut vous écrire sans que vous l'ayez accepté.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.Faint,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 20.dp)
                    )
                }
            }
        }
        CapFontScale { Column(
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val broadcastPress = rememberPress()
            ExtendedFloatingActionButton(
                onClick = onNewBroadcast,
                interactionSource = broadcastPress,
                modifier = Modifier.pressScale(broadcastPress),
                containerColor = Palette.SurfaceHigh,
                contentColor = Palette.Text,
                shape = RoundedCornerShape(28.dp),
                icon = { Icon(LineIcons.Broadcast, null, Modifier.size(20.dp)) },
                text = { Text("Nouvelle diffusion", style = MaterialTheme.typography.labelLarge) }
            )
            val groupPress = rememberPress()
            ExtendedFloatingActionButton(
                onClick = onNewGroup,
                interactionSource = groupPress,
                modifier = Modifier.pressScale(groupPress),
                containerColor = Palette.SurfaceHigh,
                contentColor = Palette.Text,
                shape = RoundedCornerShape(28.dp),
                icon = { Icon(LineIcons.Users, null, Modifier.size(20.dp)) },
                text = { Text("Nouveau groupe", style = MaterialTheme.typography.labelLarge) }
            )
            val addPress = rememberPress()
            ExtendedFloatingActionButton(
                onClick = onAddContact,
                interactionSource = addPress,
                modifier = Modifier.pressScale(addPress),
                containerColor = Palette.Mint,
                contentColor = Palette.OnMint,
                shape = RoundedCornerShape(28.dp),
                icon = { Icon(LineIcons.Plus, null, Modifier.size(20.dp)) },
                text = { Text("Ajouter un contact", style = MaterialTheme.typography.labelLarge) }
            )
        } }
    }

    if (showNetwork) {
        NetworkSheet(session, protection, onDismiss = { showNetwork = false })
    }
}

@Composable
private fun Header(
    query: String,
    onQuery: (String) -> Unit,
    net: NetworkStatus,
    onLock: () -> Unit,
    onSettings: () -> Unit,
    onNetwork: () -> Unit,
    onMedia: () -> Unit
) {
    Column(
        Modifier.statusBarsPadding().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CapFontScale { Text("Conversations", style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)) }
            IconAction(LineIcons.Image, "Médias", onMedia)
            IconAction(LineIcons.Lock, "Verrouiller", onLock)
            IconAction(LineIcons.Settings, "Réglages", onSettings)
        }
        // Indicateur d'état : le détail (trajet, relais, empreinte) s'ouvre d'un geste.
        Row(
            Modifier
                .clickable(role = Role.Button, onClickLabel = "Voir le détail du chiffrement", onClick = onNetwork)
                .padding(vertical = 6.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val (label, tint) = networkSummary(net)
            Box(Modifier.size(7.dp).background(tint, CircleShape))
            Text(label, style = MaterialTheme.typography.bodySmall, color = tint)
            Icon(LineIcons.ChevronRight, null, tint = tint, modifier = Modifier.size(14.dp))
        }
        NoKeyboardLearning {
            Row(
                Modifier.padding(end = 8.dp).fillMaxWidth().height(44.dp).background(Palette.Surface, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(LineIcons.Search, null, tint = Palette.Faint, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("Rechercher", style = MaterialTheme.typography.bodyMedium, color = Palette.Faint)
                    BasicTextField(
                        value = query,
                        onValueChange = onQuery,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Palette.Text),
                        cursorBrush = SolidColor(Palette.Mint),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun ThreadRow(t: ThreadSummary, names: Map<Int, String>?, onClick: () -> Unit) {
    val group = t.kind == THREAD_GROUP
    val broadcast = t.kind == THREAD_BROADCAST
    Row(
        Modifier.fillMaxWidth().bouncyClickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Avatar(t.title, highlighted = t.verified, art = t.art())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(t.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.verified) Icon(LineIcons.ShieldCheck, "Contact vérifié", tint = Palette.Mint, modifier = Modifier.size(15.dp))
            }
            val preview = when {
                t.lastBody == null && group -> if (t.memberCount > 1) "Groupe · ${t.memberCount} membres" else "Groupe"
                t.lastBody == null && broadcast -> "Diffusion · ${t.memberCount} destinataire${if (t.memberCount > 1) "s" else ""}"
                t.lastBody == null -> "Nouvelle conversation"
                t.lastBody == Integrity.REJECTED -> "Message rejeté"
                t.lastSender?.startsWith("sys:") == true ->
                    if (t.lastBody?.endsWith("recording") == true) "Enregistrement de l'écran signalé" else "Capture d'écran signalée"
                group -> {
                    val body = TextFormat.plain(Mentions.plain(t.lastBody) { names?.get(it) })
                    val author = if (t.lastSender == SENDER_ME) "Vous"
                    else t.lastSender?.removePrefix(GroupMail.SENDER_RANK)?.toIntOrNull()?.let { names?.get(it) } ?: "Membre"
                    "$author : $body"
                }
                t.lastSender == SENDER_ME -> "Vous : ${TextFormat.plain(t.lastBody)}"
                else -> TextFormat.plain(t.lastBody)
            }
            Text(
                preview,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize),
                color = if (t.unread > 0) Palette.TextSoft else Palette.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(shortTime(t.lastTime ?: t.createdAt), style = MaterialTheme.typography.labelSmall, color = Palette.Faint)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (group) Icon(LineIcons.Users, "Groupe", tint = Palette.Muted, modifier = Modifier.size(15.dp))
                else if (broadcast) Icon(LineIcons.Broadcast, "Liste de diffusion", tint = Palette.Muted, modifier = Modifier.size(15.dp))
                else if (t.legacy) Chip("Ancien chiffrement", fg = Palette.Muted, bg = Palette.SurfaceHigh)
                else if (!t.verified) Chip("À vérifier", fg = Palette.Amber, bg = Palette.AmberBg)
                if (t.ephemeralSeconds > 0) Chip(EphemeralChoice.of(t.ephemeralSeconds).short)
                if (t.unread > 0) {
                    Box(
                        Modifier.widthIn(min = 20.dp).height(20.dp).background(Palette.Mint, RoundedCornerShape(10.dp)).padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("${t.unread}", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = Palette.OnMint)
                    }
                }
            }
        }
    }
}

/** Ligne d'attente, le temps que la base réponde (quelques dizaines de millisecondes, au plus). */
@Composable
private fun SkeletonRow(i: Int) {
    val pulse by rememberInfiniteTransition(label = "attente").animateFloat(
        0.35f, 0.7f, infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse), label = "pulsation"
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).alpha(pulse),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(Modifier.size(50.dp).background(Palette.Surface, CircleShape))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth(if (i % 2 == 0) 0.55f else 0.4f).height(14.dp).background(Palette.Surface, RoundedCornerShape(7.dp)))
            Box(Modifier.fillMaxWidth(if (i % 2 == 0) 0.8f else 0.7f).height(12.dp).background(Palette.Surface, RoundedCornerShape(6.dp)))
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.size(64.dp).background(Palette.MintAvatar, CircleShape), contentAlignment = Alignment.Center) {
            Icon(LineIcons.ShieldCheck, null, tint = Palette.Mint, modifier = Modifier.size(28.dp))
        }
        Text("Aucune conversation", style = MaterialTheme.typography.titleMedium)
        Text(
            "Ajoutez un contact en personne, avec un QR code. Personne ne peut vous écrire sans votre accord.",
            style = MaterialTheme.typography.bodyMedium, color = Palette.Muted, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
    }
}

private val hourFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dayFmt = DateTimeFormatter.ofPattern("EEE", Locale.FRENCH)
private val dateFmt = DateTimeFormatter.ofPattern("d MMM", Locale.FRENCH)

/** 19:36 aujourd'hui, « Hier », « lun. » cette semaine, « 12 nov. » au-delà. */
internal fun shortTime(epochMs: Long): String {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(epochMs).atZone(zone)
    val today = LocalDate.now(zone)
    return when (val d = date.toLocalDate()) {
        today -> date.format(hourFmt)
        today.minusDays(1) -> "Hier"
        else -> if (d.isAfter(today.minusDays(7))) date.format(dayFmt).replaceFirstChar { it.uppercase() } else date.format(dateFmt)
    }
}

/** Résumé d'une ligne de l'état du réseau, et sa couleur. */
internal fun networkSummary(net: NetworkStatus): Pair<String, Color> = when (net.phase) {
    NetworkStatus.Phase.ONLINE -> when {
        net.totalRelays == 0 -> "Connecté · annuaire en cours" to Palette.Mint
        net.anonymous -> "Réseau anonyme · ${net.activeRelays} relais" to Palette.Mint
        else -> "Réseau de test · ${net.totalRelays} nœud${if (net.totalRelays > 1) "s" else ""}" to Palette.Amber
    }
    NetworkStatus.Phase.CONNECTING -> "Connexion au réseau…" to Palette.Muted
    NetworkStatus.Phase.OFFLINE -> "Hors ligne · nouvel essai automatique" to Palette.Amber
    NetworkStatus.Phase.STOPPED -> "Réseau arrêté" to Palette.Muted
}

/** Demandes d'ajout en attente de ma décision : elles mènent à l'écran d'ajout. */
@Composable
private fun RequestsBanner(count: Int, onOpen: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
            .background(Palette.MintPanel, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(LineIcons.ShieldCheck, null, tint = Palette.Mint, modifier = Modifier.size(18.dp))
        Text(
            if (count == 1) "1 demande de contact à examiner" else "$count demandes de contact à examiner",
            style = MaterialTheme.typography.bodyMedium, color = Palette.MintText, modifier = Modifier.weight(1f)
        )
        Icon(LineIcons.ChevronRight, null, tint = Palette.Mint, modifier = Modifier.size(16.dp))
    }
}
