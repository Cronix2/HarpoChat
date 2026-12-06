// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Vibrations nettes, par le vibreur du téléphone. Le retour tactile du système
 * (`performHapticFeedback`) est coupé sur les Samsung dont la « vibration au toucher » est
 * désactivée : l'appui long sur « = » ne se sentait alors pas du tout.
 */
object Haptics {
    private fun vibrator(ctx: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)

    private fun pulse(ctx: Context, ms: Long, amplitude: Int) {
        val v = vibrator(ctx)?.takeIf { it.hasVibrator() } ?: return
        val a = if (v.hasAmplitudeControl()) amplitude else VibrationEffect.DEFAULT_AMPLITUDE
        runCatching { v.vibrate(VibrationEffect.createOneShot(ms, a)) }
    }

    /** Appui long reconnu (quel que soit le résultat : rien ne trahit un code juste ou faux). */
    fun press(ctx: Context) = pulse(ctx, 28, 180)

    /** Ouverture de l'espace privé. */
    fun open(ctx: Context) = pulse(ctx, 45, 255)

    /** Confirmation discrète de l'effacement : deux impulsions brèves. */
    fun wiped(ctx: Context) {
        val v = vibrator(ctx)?.takeIf { it.hasVibrator() } ?: return
        runCatching { v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 40, 120, 40), -1)) }
    }
}
