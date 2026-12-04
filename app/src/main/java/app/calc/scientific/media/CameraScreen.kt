// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.calc.scientific.ui.IconAction
import app.calc.scientific.ui.PrimaryButton
import app.calc.scientific.ui.SecondaryButton
import app.calc.scientific.ui.bouncyClickable
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Caméra intégrée : la photo est capturée en mémoire (aucun fichier, aucune copie dans la galerie)
 * puis passée à l'éditeur. La permission caméra n'est demandée qu'ici, au premier usage.
 * [onExternal] encadre la demande de permission pour que le verrouillage automatique l'ignore.
 */
@Composable
fun CameraScreen(
    onCaptured: (Bitmap) -> Unit,
    onUseGallery: () -> Unit,
    onClose: () -> Unit,
    onExternal: (Boolean) -> Unit
) {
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
        if (granted) Viewfinder(onCaptured)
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
            "Sans accès à la caméra, choisissez une photo dans la galerie.",
            style = MaterialTheme.typography.bodyLarge, color = Palette.TextSoft, textAlign = TextAlign.Center
        )
        PrimaryButton("Galerie", onUseGallery, Modifier.fillMaxWidth(), icon = LineIcons.Image)
        SecondaryButton("Autoriser la caméra", onRetry, Modifier.fillMaxWidth(), icon = LineIcons.Camera)
    }
}

@Composable
private fun Viewfinder(onCaptured: (Bitmap) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(LifecycleCameraController.IMAGE_CAPTURE)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        }
    }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(controller, owner) { controller.bindToLifecycle(owner) }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                PreviewView(it).apply {
                    // TextureView : compatible avec tous les appareils et avec la protection d'écran.
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    this.controller = controller
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 28.dp, start = 28.dp, end = 28.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(Modifier.size(44.dp))
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(76.dp).border(3.dp, Palette.Text, CircleShape).padding(7.dp)
                    .background(if (busy) Palette.Muted else Palette.Text, CircleShape)
                    .semantics { contentDescription = "Prendre la photo" }
                    .bouncyClickable(role = Role.Button) {
                        if (busy) return@bouncyClickable
                        busy = true
                        controller.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val rotation = image.imageInfo.rotationDegrees
                                val bytes = image.planes[0].buffer.let { b -> ByteArray(b.remaining()).also { b.get(it) } }
                                image.close()
                                scope.launch {
                                    val bmp = withContext(Dispatchers.Default) { PhotoLoader.fromJpeg(bytes, rotation) }
                                    bytes.fill(0)
                                    onCaptured(bmp)
                                }
                            }
                            override fun onError(exception: ImageCaptureException) { busy = false }
                        })
                    }
            )
            Spacer(Modifier.weight(1f))
            IconAction(LineIcons.Flip, "Changer de caméra", {
                val other = if (controller.cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) CameraSelector.DEFAULT_FRONT_CAMERA
                    else CameraSelector.DEFAULT_BACK_CAMERA
                // Un appareil à une seule caméra garde celle qu'il a.
                if (runCatching { controller.hasCamera(other) }.getOrDefault(false)) controller.cameraSelector = other
            })
        }
    }
}
