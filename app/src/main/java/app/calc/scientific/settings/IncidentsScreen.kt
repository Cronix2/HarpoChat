// SPDX-License-Identifier: MIT
package app.calc.scientific.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calc.scientific.BuildConfig
import app.calc.scientific.security.Incident
import app.calc.scientific.security.IncidentLog
import app.calc.scientific.security.Session
import app.calc.scientific.ui.ScreenHeader
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Journal des incidents (Réglages) : les erreurs rattrapées, du plus récent au plus ancien.
 * « Copier » met le journal dans le presse-papiers, marqué sensible ; rien ne part sur le réseau.
 */
@Composable
fun IncidentsScreen(session: Session, onBack: () -> Unit) {
    val log by session.incidents.log.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        ScreenHeader("Journal des incidents", onBack)
        val entries = log ?: return@Column
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(
                    "Erreurs survenues en arrière-plan, gardées sur ce téléphone seulement. Aucun contenu de message n'y figure.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Faint, modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            if (entries.isEmpty()) {
                item { Text("Aucun incident.", style = MaterialTheme.typography.bodyMedium, color = Palette.Muted, modifier = Modifier.padding(vertical = 24.dp)) }
            }
            itemsIndexed(entries.asReversed(), key = { i, e -> "$i-${e.time}" }) { _, e -> IncidentRow(e) }
        }
        if (entries.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SecondaryButton(if (copied) "Copié" else "Copier", {
                    copySensitive(ctx, IncidentLog.report(entries, BuildConfig.VERSION_NAME, BuildConfig.CORE_VERSION))
                    copied = true
                }, Modifier.weight(1f))
                SecondaryButton("Vider", { scope.launch { session.incidents.clear() } }, Modifier.weight(1f), danger = true, icon = LineIcons.Trash)
            }
        }
    }
}

@Composable
private fun IncidentRow(e: Incident) {
    val time = remember(e.time) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(e.time)) }
    Column(
        Modifier.fillMaxWidth().background(Palette.Surface, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(e.where, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (e.count > 1) Text("×${e.count}", style = MaterialTheme.typography.labelSmall, color = Palette.Amber)
        }
        Text("$time · ${e.kind}", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
        if (e.detail.isNotEmpty()) Text(e.detail, style = MaterialTheme.typography.bodySmall, color = Palette.TextSoft)
    }
}

/** Copie marquée sensible : Android 13+ n'en affiche pas l'aperçu. */
private fun copySensitive(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("", text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    cm.setPrimaryClip(clip)
}
