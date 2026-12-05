// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.calc.scientific.media.voice.VoiceRecorder
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.bouncyClickable
import app.calc.scientific.ui.duration
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Caméra vidéo de l'app : l'image est codée en mémoire par [VideoRecorder] et le son enregistré par
 * [VoiceRecorder], rien n'est écrit. À l'arrêt, [onRecorded] reçoit le MP4 brut (l'appelant le
 * traite puis l'efface). Caméra et micro sont demandés ici, au premier usage ; sans micro, la vidéo
 * part sans son. Quitter l'écran, ou le verrouillage qui le détruit, efface tout.
 */
@Composable
fun VideoCameraScreen(
    onRecorded: (ByteArray) -> Unit,
    onUseGallery: () -> Unit,
    onClose: () -> Unit,
    onExternal: (Boolean) -> Unit
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    var camera by remember { mutableStateOf(has(Manifest.permission.CAMERA)) }
    var asked by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        onExternal(false)
        camera = result[Manifest.permission.CAMERA] == true || has(Manifest.permission.CAMERA)
        asked = true
    }
    fun ask() {
        onExternal(true)
        request.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }
    LaunchedEffect(Unit) { if (!camera || !has(Manifest.permission.RECORD_AUDIO)) ask() }

    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        if (camera) Recorder(onRecorded)
        else if (asked) Denied(onUseGallery, onRetry = ::ask)
        IconAction(LineIcons.Close, "Fermer la caméra", onClose, Modifier.statusBarsPadding().padding(8.dp).align(Alignment.TopStart))
    }
}

@Composable
private fun Denied(onUseGallery: () -> Unit, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            "Sans accès à la caméra, choisissez une vidéo dans la galerie.",
            style = MaterialTheme.typography.bodyLarge, color = Palette.TextSoft, textAlign = TextAlign.Center
        )
        PrimaryButton("Galerie", onUseGallery, Modifier.fillMaxWidth(), icon = LineIcons.Image)
        SecondaryButton("Autoriser la caméra", onRetry, Modifier.fillMaxWidth(), icon = LineIcons.Camera)
    }
}

@Composable
private fun Recorder(onRecorded: (ByteArray) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    // Les images de la caméra sont codées sur un fil à part ; l'arrêt passe par le même fil.
    val executor = remember { Executors.newSingleThreadExecutor() }
    val dispatcher = remember(executor) { executor.asCoroutineDispatcher() }
    var recording by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<VideoRecorder?>(null) }
    val voice = remember { VoiceRecorder() }
    lateinit var finish: () -> Unit
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(LifecycleCameraController.IMAGE_ANALYSIS)
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            imageAnalysisResolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
        }
    }
    LaunchedEffect(controller, owner) {
        controller.bindToLifecycle(owner)
        controller.setImageAnalysisAnalyzer(executor) { proxy ->
            try {
                val r = recorder
                if (r != null) {
                    val p = proxy.planes
                    r.onFrame(
                        proxy.width, proxy.height,
                        Plane(p[0].buffer, p[0].rowStride, p[0].pixelStride), Plane(p[1].buffer, p[1].rowStride, p[1].pixelStride), Plane(p[2].buffer, p[2].rowStride, p[2].pixelStride),
                        proxy.imageInfo.rotationDegrees, proxy.imageInfo.timestamp
                    )
                }
            } finally {
                proxy.close()
            }
        }
    }

    finish = finish@{
        val r = recorder ?: return@finish
        if (finishing) return@finish
        finishing = true
        scope.launch {
            val pcm = voice.stop()
            val mp4 = withContext(dispatcher) { r.stop(pcm.takeIf { it.isNotEmpty() }) }
            pcm.fill(0)
            recorder = null
            recording = false
            finishing = false
            if (mp4 != null) onRecorded(mp4)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            recorder?.wipe()
            voice.wipe()
            executor.shutdown()
        }
    }

    val elapsed by (recorder?.elapsedMs ?: remember { kotlinx.coroutines.flow.MutableStateFlow(0L) }).collectAsState()

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                PreviewView(it).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    this.controller = controller
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        if (recording) {
            Text(
                "${duration(elapsed.toInt())} / ${duration((VideoFormat.MAX_US / 1000).toInt())}",
                style = MaterialTheme.typography.titleMedium, color = Palette.Text,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 16.dp)
                    .background(Palette.Scrim, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 28.dp, start = 28.dp, end = 28.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(Modifier.size(44.dp))
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(76.dp).border(3.dp, Palette.Text, CircleShape).padding(if (recording) 20.dp else 7.dp)
                    .background(Palette.Danger, if (recording) RoundedCornerShape(6.dp) else CircleShape)
                    .semantics { contentDescription = if (recording) "Arrêter l'enregistrement" else "Enregistrer une vidéo" }
                    .bouncyClickable(role = Role.Button) {
                        if (recording) finish()
                        else if (!finishing) {
                            recorder = VideoRecorder(onLimit = { scope.launch { finish() } })
                            voice.start() // sans micro, la vidéo partira sans son
                            recording = true
                        }
                    }
            )
            Spacer(Modifier.weight(1f))
            if (!recording) {
                IconAction(LineIcons.Flip, "Changer de caméra", {
                    val other = if (controller.cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) CameraSelector.DEFAULT_FRONT_CAMERA
                        else CameraSelector.DEFAULT_BACK_CAMERA
                    if (runCatching { controller.hasCamera(other) }.getOrDefault(false)) controller.cameraSelector = other
                })
            } else Spacer(Modifier.size(44.dp))
        }
    }
}
