// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import kotlin.math.max
import kotlin.math.min

/** Limites des vidéos envoyées (note 2026-12-05-video-anonymisee-design.md). */
object VideoFormat {
    const val SHORT_SIDE = 480
    const val LONG_SIDE = 848
    const val MAX_US = 30_000_000L
    const val FPS_MAX = 30
    const val VIDEO_BPS = 900_000
    const val AUDIO_BPS = 24_000
    /** Palier de 4 Mio des pièces jointes. */
    const val MAX_BYTES = 4 shl 20

    /**
     * Dimensions de sortie d'une source [srcW]×[srcH] tournée de [rotation] degrés : 480 px sur le
     * petit côté, 848 au plus sur le grand, multiples de 16, jamais agrandie. Les proportions sont
     * gardées, à l'arrondi près (le 16:9 donne 848×480 au lieu de 853×480).
     */
    fun outputSize(srcW: Int, srcH: Int, rotation: Int): Pair<Int, Int> {
        val turned = rotation % 180 != 0
        val w = if (turned) srcH else srcW
        val h = if (turned) srcW else srcH
        val short = min(w, h).toFloat(); val long = max(w, h).toFloat()
        val byShort = SHORT_SIDE / short
        // Tolérance de 1 % : un 16:9 garde son petit côté de 480 et perd 5 px sur le grand.
        val s = min(1f, if (long * byShort <= LONG_SIDE * 1.01f) byShort else LONG_SIDE / long)
        val ow = min(floor16(w * s), if (w >= h) LONG_SIDE else SHORT_SIDE)
        val oh = min(floor16(h * s), if (w >= h) SHORT_SIDE else LONG_SIDE)
        return max(16, ow) to max(16, oh)
    }

    private fun floor16(v: Float): Int = (v.toInt() / 16) * 16
}
