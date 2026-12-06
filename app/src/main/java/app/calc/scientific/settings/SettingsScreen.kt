// SPDX-License-Identifier: MIT
package app.calc.scientific.settings

import app.calc.scientific.security.SpyWatch
import app.calc.scientific.ui.rememberSpyState
import android.Manifest
import android.provider.Settings
import android.os.PowerManager
import androidx.core.net.toUri
import android.content.Intent
import android.content.Context
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.BuildConfig
import app.calc.scientific.data.ChatRepository
import app.calc.scientific.data.DemoData
import app.calc.scientific.bg.BackgroundPrefs
import app.calc.scientific.messaging.ReadReceipts
import app.calc.scientific.security.Inactivity
import app.calc.scientific.security.AttemptGuard
import app.calc.scientific.bg.ResultService
import app.calc.scientific.data.EphemeralChoice
import app.calc.scientific.security.AppLock
import app.calc.scientific.security.Session
import app.calc.scientific.ui.GroupLabel
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.MintPanel
import app.calc.scientific.ui.NoKeyboardLearning
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.ScreenHeader
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(session: Session, appLock: AppLock, onBack: () -> Unit, onChangeCodes: () -> Unit, onDecoy: () -> Unit = {}, onIncidents: () -> Unit = {}) {
    val repo = session.repo
    val scope = rememberCoroutineScope()
    val level = remember { appLock.protectionLevel() }
    val defaultTtl by repo.settingFlow(ChatRepository.KEY_DEFAULT_EPHEMERAL).collectAsStateWithLifecycle(initialValue = null)
    var confirmWipe by remember { mutableStateOf(false) }
    // Code leurre : son existence n'est notée que dans la vraie base (le coffre ne la révèle pas).
    val decoyOn by repo.settingFlow(KEY_DECOY).collectAsStateWithLifecycle(initialValue = null)
    var decoyMenu by remember { mutableStateOf(false) }
    var ttlMenu by remember { mutableStateOf(false) }
    var readReceipts by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { readReceipts = ReadReceipts.enabled(session.db) }
    val ctx = LocalContext.current
    var inactivityDays by remember { mutableIntStateOf(Inactivity.days(ctx)) }
    var inactivityMenu by remember { mutableStateOf(false) }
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

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        ScreenHeader("Réglages", onBack) {
            IconAction(LineIcons.Lock, "Verrouiller maintenant", appLock::lock)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // --- Bilan de protection, calculé à partir de l'état réel ---
            MintPanel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).background(Palette.MintAvatar, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                        Icon(LineIcons.ShieldCheck, null, tint = Palette.Mint, modifier = Modifier.size(22.dp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (level.hardware) "Protection maximale" else "Protection renforcée", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (level.hardware) "5 protections actives sur 5" else "4 sur 5 : cet appareil n'a pas de puce sécurisée",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (level.hardware) Palette.Mint else Palette.Amber
                        )
                    }
                }
                Check("Clé protégée par : ${level.label}", ok = level.hardware)
                Check("Verrouillage dès que l'app quitte l'écran", ok = true)
                Check("Captures et enregistrement d'écran bloqués", ok = true)
                Check("Clavier sans apprentissage", ok = true)
                Check("Aucune sauvegarde hors du téléphone", ok = true)
                // Surveillance de l'écran : relue à chaque retour au premier plan.
                val (spyServices, obscured) = rememberSpyState()
                when (SpyWatch.level(spyServices.filter { !it.reader }, false)) {
                    SpyWatch.Level.NONE -> if (spyServices.isEmpty()) Check("Aucun service ne lit l'écran", ok = true)
                        else Check("Outil d'accessibilité actif : ${spyServices.joinToString { it.label }}", ok = false)
                    else -> Check("Service pouvant lire l'écran : ${spyServices.filter { !it.reader }.joinToString { it.label }}", ok = false)
                }
                Check(if (obscured) "Une fenêtre s'est affichée par-dessus l'app" else "Aucune fenêtre par-dessus l'app", ok = !obscured)
            }

            if (!session.decoy) {
                Group("Codes") {
                    SettingRow("Code secret et code d'effacement", "Modifier", onClick = onChangeCodes)
                    Box {
                        SettingRow("Code leurre", if (decoyOn == "1") "Activé" else "Désactivé", onClick = { if (decoyOn == "1") decoyMenu = true else onDecoy() })
                        DropdownMenu(expanded = decoyMenu, onDismissRequest = { decoyMenu = false }, containerColor = Palette.Sheet) {
                            DropdownMenuItem(text = { Text("Changer le code leurre") }, onClick = { decoyMenu = false; onDecoy() })
                            DropdownMenuItem(text = { Text("Retirer le code leurre") }, onClick = {
                                decoyMenu = false
                                scope.launch { appLock.clearDecoy(); repo.putSetting(KEY_DECOY, "") }
                            })
                        }
                    }
                    Box {
                        SettingRow(
                            "Effacer après une longue inactivité",
                            if (inactivityDays == 0) "Désactivé" else "$inactivityDays jours",
                            onClick = { inactivityMenu = true }
                        )
                        DropdownMenu(expanded = inactivityMenu, onDismissRequest = { inactivityMenu = false }, containerColor = Palette.Sheet) {
                            Inactivity.CHOICES.forEach { d ->
                                DropdownMenuItem(text = { Text(if (d == 0) "Désactivé" else "$d jours sans ouvrir l'espace privé") }, onClick = {
                                    inactivityMenu = false
                                    inactivityDays = d
                                    Inactivity.setDays(ctx, d)
                                })
                            }
                        }
                    }
                }
                Text(
                    "Si l'espace privé n'est pas ouvert pendant ce délai, tout est effacé en silence, comme avec le code d'effacement. Le décompte repart à chaque ouverture.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Faint, modifier = Modifier.padding(horizontal = 4.dp)
                )
                Group("Essais ratés") {
                    SettingRow("Bloquer après 5 essais ratés", if (guardOn) "Activé" else "Désactivé", onClick = {
                        guardOn = !guardOn
                        AttemptGuard.setEnabled(ctx, guardOn)
                    })
                }
                Text(
                    "Après 5 codes faux, l'appui long sur « = » est ignoré 1 minute, puis 5, 15 et 60 minutes. La calculatrice continue de calculer ; le bon code remet le compteur à zéro.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Faint, modifier = Modifier.padding(horizontal = 4.dp)
                )
                Group("Réception") {
                    SettingRow("Réception en arrière-plan", if (background) "Activée" else "Désactivée", onClick = ::toggleBackground)
                    if (background) {
                        SettingRow("Réception plus fiable", if (unrestricted) "Activée" else "À autoriser", onClick = {
                            if (!unrestricted) {
                                appLock.expectExternalActivity(true)
                                askBattery.launch(batteryIntent(ctx))
                            }
                        })
                    }
                }
                Text(
                    if (background)
                        "Les messages arrivent même app verrouillée. Ils restent chiffrés jusqu'à votre code ; vous voyez seulement « Nouveau résultat disponible »."
                    else
                        "Désactivée, les messages vous attendent dans le réseau (7 jours au plus) et arrivent à l'ouverture de l'app.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Faint, modifier = Modifier.padding(horizontal = 4.dp)
                )
                Text(
                    "Le code leurre, tapé sur la calculatrice puis validé par un appui long, ouvre un espace factice : quelques conversations banales, aucun réseau, aucune trace de celui-ci.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Faint, modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            Group("Confidentialité") {
                Box {
                    SettingRow(
                        "Messages éphémères par défaut",
                        EphemeralChoice.of(defaultTtl?.toLongOrNull() ?: 0).short,
                        onClick = { ttlMenu = true }
                    )
                    DropdownMenu(expanded = ttlMenu, onDismissRequest = { ttlMenu = false }, containerColor = Palette.Sheet) {
                        EphemeralChoice.entries.forEach { c ->
                            DropdownMenuItem(text = { Text(c.label) }, onClick = {
                                ttlMenu = false
                                scope.launch(Dispatchers.IO) { repo.putSetting(ChatRepository.KEY_DEFAULT_EPHEMERAL, c.seconds.toString()) }
                            })
                        }
                    }
                }
                SettingRow("Accusés de lecture", if (readReceipts) "Activés" else "Désactivés", onClick = {
                    readReceipts = !readReceipts
                    val on = readReceipts
                    scope.launch(Dispatchers.IO) { ReadReceipts.setEnabled(session.db, on) }
                })
            }
            Text(
                "Activés, vos contacts voient « lu » quand vous ouvrez leurs messages, et vous voyez le leur. Désactivés, ni l'un ni l'autre : personne ne sait quand vous lisez.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint, modifier = Modifier.padding(horizontal = 4.dp)
            )

            // Journal des incidents : jamais dans l'espace factice, qui ne reçoit rien de l'appareil.
            if (!session.decoy) {
                val incidents by session.incidents.log.collectAsStateWithLifecycle(initialValue = emptyList())
                Group("Diagnostic") {
                    SettingRow("Journal des incidents", if (incidents.isEmpty()) "Aucun" else incidents.sumOf { it.count }.toString(), onClick = onIncidents)
                }
            }

            GroupLabel("À propos")
            Text(
                "Images des contacts : dessins de game-icons.net, par Lorc, Delapouite, Caro Asercion, Skoll, DarkZaitzev et Cathelineau, sous licence Creative Commons BY 3.0. Lecture des QR codes : ZXing (Apache 2.0). Chiffrement : vodozemac (Apache 2.0) et SQLCipher (BSD).",
                style = MaterialTheme.typography.bodySmall, color = Palette.Faint, modifier = Modifier.padding(horizontal = 4.dp)
            )

            if (BuildConfig.DEBUG) {
                Group("Démonstration (build debug)") {
                    SettingRow("Créer des conversations de démo", "", onClick = { scope.launch(Dispatchers.IO) { DemoData.seed(repo) } })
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
}

@Composable
private fun Check(text: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(if (ok) LineIcons.Check else LineIcons.Info, null, tint = if (ok) Palette.Mint else Palette.Amber, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.TextSoft)
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GroupLabel(title)
        Column(Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(16.dp))) { content() }
    }
}

@Composable
private fun SettingRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Palette.Muted)
        Icon(LineIcons.ChevronRight, null, tint = Palette.Faint, modifier = Modifier.size(16.dp))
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
