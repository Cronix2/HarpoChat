// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.calc.scientific.e2e.AppMessage
import java.util.function.Consumer

/**
 * Détecte les tentatives de capture (Android 14 et plus) et d'enregistrement de l'écran
 * (Android 15 et plus) tant que l'écran qui l'appelle est affiché. Les captures restent bloquées
 * (FLAG_SECURE) : c'est la tentative qui est signalée. Avant Android 14, rien n'est détecté.
 */
@Composable
fun CaptureWatcher(onCapture: (kind: Int) -> Unit) {
    val activity = LocalActivity.current ?: return
    val report by rememberUpdatedState(onCapture)
    DisposableEffect(activity) {
        var lastShot = 0L
        val shot = if (Build.VERSION.SDK_INT >= 34) Activity.ScreenCaptureCallback {
            // Une rafale de captures ne fait qu'un signalement toutes les 10 s.
            val now = System.currentTimeMillis()
            if (now - lastShot > 10_000) { lastShot = now; report(AppMessage.Capture.SCREENSHOT) }
        } else null
        if (shot != null && Build.VERSION.SDK_INT >= 34) activity.registerScreenCaptureCallback(activity.mainExecutor, shot)

        var recording = false
        val rec = if (Build.VERSION.SDK_INT >= 35) Consumer<Int> { state ->
            val visible = state == WindowManager.SCREEN_RECORDING_STATE_VISIBLE
            // Un enregistrement en cours n'est signalé qu'une fois.
            if (visible && !recording) report(AppMessage.Capture.RECORDING)
            recording = visible
        } else null
        if (rec != null && Build.VERSION.SDK_INT >= 35) {
            val initial = activity.windowManager.addScreenRecordingCallback(activity.mainExecutor, rec)
            rec.accept(initial)
        }
        onDispose {
            if (shot != null && Build.VERSION.SDK_INT >= 34) activity.unregisterScreenCaptureCallback(shot)
            if (rec != null && Build.VERSION.SDK_INT >= 35) activity.windowManager.removeScreenRecordingCallback(rec)
        }
    }
}
