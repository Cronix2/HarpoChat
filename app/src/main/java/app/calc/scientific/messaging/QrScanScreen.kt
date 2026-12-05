// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Scan d'un QR avec la caméra de l'app, décodé sur le téléphone par [QrDecoder] : aucun service
 * Google, aucune image gardée. La permission caméra n'est demandée qu'ici, au premier usage
 * ([onExternal] encadre la demande pour que le verrouillage automatique l'ignore).
 * [onCode] reçoit le texte du premier QR lu ; l'écran se referme alors.
 */
@Composable
fun QrScanScreen(hint: String, onCode: (String) -> Unit, onClose: () -> Unit, onExternal: (Boolean) -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        onExternal(false)
        granted = ok
        asked = true
    }
    fun ask() { onExternal(true); request.launch(Manifest.permission.CAMERA) }
    LaunchedEffect(Unit) { if (!granted) ask() }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        if (granted) Viewfinder(hint, onCode)
        else if (asked) {
            Column(
                Modifier.fillMaxSize().padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Sans accès à la caméra, impossible de lire un QR code.", style = MaterialTheme.typography.bodyLarge, color = Palette.TextSoft, textAlign = TextAlign.Center)
                SecondaryButton("Autoriser la caméra", ::ask, Modifier.fillMaxWidth(), icon = LineIcons.Camera)
            }
        }
        IconAction(LineIcons.Close, "Fermer", onClose, Modifier.statusBarsPadding().padding(8.dp).align(Alignment.TopStart))
    }
}

@Composable
private fun Viewfinder(hint: String, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val deliver by rememberUpdatedState(onCode)
    val executor = remember { Executors.newSingleThreadExecutor() }
    val done = remember { AtomicBoolean(false) }
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(LifecycleCameraController.IMAGE_ANALYSIS)
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            imageAnalysisResolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
        }
    }
    LaunchedEffect(controller, owner) {
        controller.bindToLifecycle(owner)
        controller.setImageAnalysisAnalyzer(executor) { proxy ->
            try {
                if (done.get()) return@setImageAnalysisAnalyzer
                val plane = proxy.planes[0]
                val buf = plane.buffer
                // Luminance seule, copiée puis effacée : aucune image n'est gardée.
                val y = ByteArray(plane.rowStride * proxy.height)
                buf.get(y, 0, minOf(buf.remaining(), y.size))
                val text = QrDecoder.decode(y, proxy.width, proxy.height, plane.rowStride)
                y.fill(0)
                if (text != null && done.compareAndSet(false, true)) {
                    ContextCompat.getMainExecutor(context).execute { deliver(text) }
                }
            } finally {
                proxy.close()
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            executor.shutdown()
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                PreviewView(it).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    this.controller = controller
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        Box(Modifier.size(260.dp).align(Alignment.Center).border(3.dp, Palette.Mint, RoundedCornerShape(24.dp)))
        Text(
            hint, style = MaterialTheme.typography.bodyMedium, color = Palette.Text, textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(28.dp)
                .background(Palette.Scrim, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}
