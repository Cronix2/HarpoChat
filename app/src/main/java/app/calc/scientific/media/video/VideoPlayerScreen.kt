// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.calc.scientific.data.AttachmentStore
import app.calc.scientific.security.Session
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.theme.LineIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lecture en plein écran d'une vidéo de la conversation, depuis la mémoire : rien n'est écrit ni
 * exportable. Quitter l'écran (ou le verrouillage, qui le détruit) arrête la lecture et efface les octets.
 */
@Composable
fun VideoPlayerScreen(session: Session, messageId: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var mp4 by remember { mutableStateOf<ByteArray?>(null) }
    var size by remember { mutableStateOf(16 to 9) }
    LaunchedEffect(messageId) {
        val a = withContext(Dispatchers.IO) { session.db.attachmentDao().get(messageId) }
        if (a != null) size = a.width.coerceAtLeast(1) to a.height.coerceAtLeast(1)
        mp4 = withContext(Dispatchers.IO) { AttachmentStore.get(session.db, messageId) }
        if (mp4 == null) onClose()
    }
    DisposableEffect(Unit) { onDispose { mp4?.fill(0) } }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        mp4?.let { MemoryPlayer(it, size.first, size.second, Modifier.padding(8.dp), autoPlay = true) }
        IconAction(LineIcons.Close, "Fermer", onClose, Modifier.statusBarsPadding().padding(8.dp).align(Alignment.TopStart))
    }
}
