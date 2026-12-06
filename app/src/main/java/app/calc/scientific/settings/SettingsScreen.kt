// SPDX-License-Identifier: MIT
package app.calc.scientific.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.BuildConfig
import app.calc.scientific.bg.BackgroundPrefs
import app.calc.scientific.bg.ResultService
import app.calc.scientific.data.ChatRepository
import app.calc.scientific.data.DemoData
import app.calc.scientific.data.EphemeralChoice
import app.calc.scientific.messaging.ReadReceipts
import app.calc.scientific.security.AppLock
import app.calc.scientific.security.AttemptGuard
import app.calc.scientific.security.Inactivity
import app.calc.scientific.security.Session
import app.calc.scientific.security.SpyWatch
import app.calc.scientific.ui.GroupLabel
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.ScreenHeader
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.rememberSpyState
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import app.calc.scientific.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Réglages (refonte du 2026-12-06) : des lignes courtes, une icône, une valeur ; une demi-ligne
 * d'explication seulement là où elle évite une erreur. Le détail de la protection est replié dans
 * une feuille. Dans l'espace factice, seuls les réglages sans effet sur l'appareil apparaissent.
 */
@Composable
fun SettingsScreen(session: Session, appLock: AppLock, onBack: () -> Unit, onChangeCodes: () -> Unit, onDecoy: () -> Unit = {}, onIncidents: () -> Unit = {}) {
    val repo = session.repo
    val scope = rememberCoroutineScope()
    val level = remember { appLock.protectionLevel() }
    val defaultTtl by repo.settingFlow(ChatRepository.KEY_DEFAULT_EPHEMERAL).collectAsStateWithLifecycle(initialValue = null)
    var confirmWipe by remember { mutableStateOf(false) }
    var showProtection by remember { mutableStateOf(false) }
    var showCredits by remember { mutableStateOf(false) }
    // Code leurre : son existence n'est notée que dans la vraie base (le coffre ne la révèle pas).
    val decoyOn by repo.settingFlow(KEY_DECOY).collectAsStateWithLifecycle(initialValue = null)
    var readReceipts by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { readReceipts = ReadReceipts.enabled(session.db) }
    val ctx = LocalContext.current
    var inactivityDays by remember { mutableIntStateOf(Inactivity.days(ctx)) }
    var guardOn by remember { mutableStateOf(AttemptGuard.enabled(ctx)) }
    var background by remember { mutableStateOf(BackgroundPrefs.isEnabled(ctx)) }
    // Économie de batterie (mode Doze) : l'exclusion rend la réception app verrouillée plus fiable.
    val power = remember { ctx.getSystemService(PowerManager::class.java) }
    var unrestricted by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(ctx.packageName)) }
    val askBattery = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        appLock.expectExternalActivity(false)
        unrestricted = power.isIgnoringBatteryOptimizations(ctx.packageName)
    }
    // La demande de permission s'affiche par-dessus l'app : pas de verrouillage pendant ce temps.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        appLock.expectExternalActivity(false)
    }
    fun toggleBackground() {
        background = !background
        BackgroundPrefs.setEnabled(ctx, background)
        if (background) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                appLock.expectExternalActivity(true)
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            ResultService.start(ctx)
        } else {
            ResultService.stop(ctx)
        }
    }
    val (spyServices, obscured) = rememberSpyState()
    val spying = SpyWatch.level(spyServices.filter { !it.reader }, false) != SpyWatch.Level.NONE || obscured

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        ScreenHeader("Réglages", onBack) {
            IconAction(LineIcons.Lock, "Verrouiller maintenant", appLock::lock)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            ProtectionCard(level.hardware, spying) { showProtection = true }

            SettingsGroup("Apparence") {
                ChoiceRow(
                    if (Palette.isLight) LineIcons.Sun else LineIcons.Moon, "Thème", Palette.mode.label,
                    ThemeMode.entries.map { it.label }
                ) { i ->
                    val m = ThemeMode.entries[i]
                    Palette.mode = m
                    scope.launch(Dispatchers.IO) { repo.putSetting(ChatRepository.KEY_THEME, m.key) }
                }
            }

            SettingsGroup("Confidentialité") {
                ChoiceRow(
                    LineIcons.Timer, "Messages éphémères par défaut", EphemeralChoice.of(defaultTtl?.toLongOrNull() ?: 0).short,
                    EphemeralChoice.entries.map { it.label }
                ) { i ->
                    val c = EphemeralChoice.entries[i]
                    scope.launch(Dispatchers.IO) { repo.putSetting(ChatRepository.KEY_DEFAULT_EPHEMERAL, c.seconds.toString()) }
                }
                Divider()
                SwitchRow(LineIcons.CheckDouble, "Accusés de lecture", "Réciproques : vous voyez « lu » seulement si vous l'envoyez", readReceipts) {
                    readReceipts = it
                    scope.launch(Dispatchers.IO) { ReadReceipts.setEnabled(session.db, it) }
                }
            }

            if (!session.decoy) {
                SettingsGroup("Sécurité") {
                    NavRow(LineIcons.Key, "Code secret et code d'effacement", "Modifier", onClick = onChangeCodes)
                    Divider()
                    Box {
                        var decoyMenu by remember { mutableStateOf(false) }
                        NavRow(LineIcons.EyeOff, "Code leurre", if (decoyOn == "1") "Activé" else "Désactivé", "Ouvre un espace factice sans réseau") {
                            if (decoyOn == "1") decoyMenu = true else onDecoy()
                        }
                        DropdownMenu(expanded = decoyMenu, onDismissRequest = { decoyMenu = false }, containerColor = Palette.Sheet) {
                            DropdownMenuItem(text = { Text("Changer le code leurre") }, onClick = { decoyMenu = false; onDecoy() })
                            DropdownMenuItem(text = { Text("Retirer le code leurre") }, onClick = {
                                decoyMenu = false
                                scope.launch { appLock.clearDecoy(); repo.putSetting(KEY_DECOY, "") }
                            })
                        }
                    }
                    Divider()
                    SwitchRow(LineIcons.Shield, "Bloquer après 5 essais ratés", "Pause de 1 min, puis 5, 15 et 60 min", guardOn) {
                        guardOn = it
                        AttemptGuard.setEnabled(ctx, it)
                    }
                    Divider()
                    ChoiceRow(
                        LineIcons.Trash, "Effacer après inactivité", if (inactivityDays == 0) "Désactivé" else "$inactivityDays jours",
                        Inactivity.CHOICES.map { d -> if (d == 0) "Désactivé" else "$d jours sans ouvrir l'espace privé" },
                        hint = "Tout est effacé en silence si l'espace privé n'est pas ouvert"
                    ) { i ->
                        val d = Inactivity.CHOICES[i]
                        inactivityDays = d
                        Inactivity.setDays(ctx, d)
                    }
                }

                SettingsGroup("Réception") {
                    SwitchRow(LineIcons.Download, "Réception en arrière-plan", if (background) "Messages reçus même app verrouillée" else "Messages reçus à l'ouverture", background) { toggleBackground() }
                    if (background) {
                        Divider()
                        NavRow(LineIcons.Refresh, "Réception plus fiable", if (unrestricted) "Activée" else "À autoriser", "Exclut l'app de l'économie de batterie") {
                            if (!unrestricted) {
                                appLock.expectExternalActivity(true)
                                askBattery.launch(batteryIntent(ctx))
                            }
                        }
                    }
                }

                // Journal des incidents : jamais dans l'espace factice, qui ne reçoit rien de l'appareil.
                val incidents by session.incidents.log.collectAsStateWithLifecycle(initialValue = emptyList())
                SettingsGroup("Diagnostic") {
                    NavRow(LineIcons.Info, "Journal des incidents", if (incidents.isEmpty()) "Aucun" else incidents.sumOf { it.count }.toString(), onClick = onIncidents)
                }
            }

            SettingsGroup("À propos") {
                NavRow(LineIcons.Calculator, "Version", BuildConfig.VERSION_NAME, null, chevron = false) {}
                Divider()
                NavRow(LineIcons.File, "Crédits et licences", "", onClick = { showCredits = true })
            }

            if (BuildConfig.DEBUG) {
                SettingsGroup("Démonstration (build debug)") {
                    NavRow(LineIcons.Plus, "Créer des conversations de démo", "", onClick = { scope.launch(Dispatchers.IO) { DemoData.seed(repo) } })
                }
            }

            SecondaryButton("Tout effacer maintenant", { confirmWipe = true }, Modifier.fillMaxWidth(), danger = true, icon = LineIcons.Trash)
        }
    }

    if (confirmWipe) {
        WipeSheet(onDismiss = { confirmWipe = false }) {
            confirmWipe = false
            scope.launch { appLock.wipeNow() }
        }
    }
    if (showProtection) ProtectionSheet(level, spyServices, obscured) { showProtection = false }
    if (showCredits) CreditsSheet { showCredits = false }
}

/* ---------- Éléments ---------- */

@Composable
private fun ProtectionCard(hardware: Boolean, spying: Boolean, onClick: () -> Unit) {
    val alert = spying || !hardware
    Row(
        Modifier.fillMaxWidth().background(if (alert) Palette.AmberBg else Palette.MintPanel, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClickLabel = "Voir le détail de la protection", onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(Modifier.size(44.dp).background(if (alert) Palette.Surface else Palette.MintAvatar, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Icon(if (alert) LineIcons.Warning else LineIcons.ShieldCheck, null, tint = if (alert) Palette.Amber else Palette.Mint, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                when { spying -> "Écran surveillé"; hardware -> "Protection maximale"; else -> "Protection renforcée" },
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                when { spying -> "Un service ou une fenêtre peut voir l'écran"; hardware -> "5 protections actives sur 5"; else -> "4 sur 5 : pas de puce sécurisée" },
                style = MaterialTheme.typography.labelMedium, color = if (alert) Palette.Amber else Palette.Mint
            )
        }
        Icon(LineIcons.ChevronRight, null, tint = Palette.Faint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GroupLabel(title, Modifier.padding(start = 4.dp))
        Column(Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(18.dp))) { content() }
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = Palette.Line, modifier = Modifier.padding(start = 52.dp))

@Composable
private fun RowLabel(label: String, hint: String?, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        if (!hint.isNullOrEmpty()) Text(hint, style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
    }
}

/** Ligne qui ouvre un écran ou une action : icône, libellé, valeur, chevron. */
@Composable
private fun NavRow(icon: ImageVector, label: String, value: String, hint: String? = null, chevron: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = chevron, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, null, tint = Palette.Mint, modifier = Modifier.size(22.dp))
        RowLabel(label, hint, Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        if (chevron) Icon(LineIcons.ChevronRight, null, tint = Palette.Faint, modifier = Modifier.size(16.dp))
    }
}

/** Ligne oui/non : toute la ligne bascule l'interrupteur. */
@Composable
private fun SwitchRow(icon: ImageVector, label: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = Role.Switch) { onChange(!checked) }
            .semantics { stateDescription = if (checked) "Activé" else "Désactivé" }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, null, tint = Palette.Mint, modifier = Modifier.size(22.dp))
        RowLabel(label, hint, Modifier.weight(1f))
        Switch(
            checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Palette.OnMint, checkedTrackColor = Palette.Mint,
                uncheckedThumbColor = Palette.Muted, uncheckedTrackColor = Palette.SurfaceHigh, uncheckedBorderColor = Palette.Line
            )
        )
    }
}

/** Ligne à choix : un menu propose les valeurs possibles. */
@Composable
private fun ChoiceRow(icon: ImageVector, label: String, value: String, choices: List<String>, hint: String? = null, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        NavRow(icon, label, value, hint) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Palette.Sheet) {
            choices.forEachIndexed { i, c -> DropdownMenuItem(text = { Text(c) }, onClick = { open = false; onPick(i) }) }
        }
    }
}

@Composable
private fun Check(text: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(if (ok) LineIcons.Check else LineIcons.Info, null, tint = if (ok) Palette.Mint else Palette.Amber, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.TextSoft)
    }
}

/** Détail de la protection, calculé à partir de l'état réel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProtectionSheet(level: app.calc.scientific.security.ProtectionLevel, spyServices: List<SpyWatch.Service>, obscured: Boolean, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
        Column(Modifier.navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Protection", style = MaterialTheme.typography.titleLarge)
            Check("Clé protégée par : ${level.label}", ok = level.hardware)
            Check("Verrouillage dès que l'app quitte l'écran", ok = true)
            Check("Captures et enregistrement d'écran bloqués", ok = true)
            Check("Clavier sans apprentissage", ok = true)
            Check("Aucune sauvegarde hors du téléphone", ok = true)
            when (SpyWatch.level(spyServices.filter { !it.reader }, false)) {
                SpyWatch.Level.NONE -> if (spyServices.isEmpty()) Check("Aucun service ne lit l'écran", ok = true)
                    else Check("Outil d'accessibilité actif : ${spyServices.joinToString { it.label }}", ok = false)
                else -> Check("Service pouvant lire l'écran : ${spyServices.filter { !it.reader }.joinToString { it.label }}", ok = false)
            }
            Check(if (obscured) "Une fenêtre s'est affichée par-dessus l'app" else "Aucune fenêtre par-dessus l'app", ok = !obscured)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreditsSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
        Column(Modifier.navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Crédits et licences", style = MaterialTheme.typography.titleLarge)
            Text("Version ${BuildConfig.VERSION_NAME}, noyau ${BuildConfig.CORE_VERSION}", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
            Text(
                "Images des contacts : dessins de game-icons.net, par Lorc, Delapouite, Caro Asercion, Skoll, DarkZaitzev et Cathelineau, sous licence Creative Commons BY 3.0.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextSoft
            )
            Text("Lecture des QR codes : ZXing (Apache 2.0). Chiffrement : vodozemac (Apache 2.0) et SQLCipher (BSD).", style = MaterialTheme.typography.bodyMedium, color = Palette.TextSoft)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WipeSheet(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.Sheet) {
        Column(Modifier.navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(LineIcons.Trash, null, tint = Palette.Danger, modifier = Modifier.size(28.dp))
            Text("Tout effacer ?", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Conversations, contacts et clés seront détruits définitivement. L'application redeviendra une calculatrice vierge, à reconfigurer.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.Muted
            )
            HorizontalDivider(color = Palette.Line)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Annuler", onDismiss, Modifier.weight(1f))
                SecondaryButton("Tout effacer", onConfirm, Modifier.weight(1f), danger = true)
            }
        }
    }
}

/**
 * Demande d'exclusion de l'économie de batterie. L'app n'est pas distribuée par une boutique : la
 * demande directe est permise, et elle n'est faite qu'à la demande de l'utilisateur.
 */
@SuppressLint("BatteryLife")
private fun batteryIntent(ctx: Context) =
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${ctx.packageName}".toUri())

/** Réglage de la vraie base : un code leurre a été choisi (« 1 »). */
const val KEY_DECOY = "decoy_on"
