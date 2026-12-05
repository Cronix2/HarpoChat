// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import app.calc.scientific.media.Ellipse
import app.calc.scientific.media.Face
import app.calc.scientific.media.MaskGeometry

/**
 * Masques d'une vidéo dans le temps (note 2026-12-05-video-anonymisee-design.md).
 *
 * Les visages sont détectés sur une image sur trois environ. Pour une image donnée, on masque
 * l'union des visages détectés dans une fenêtre de plus ou moins [windowUs] : un visage reste
 * caché avant sa première détection et après sa dernière, un trou de détection plus court que
 * deux fenêtres est comblé, et un visage qui bouge laisse un masque étiré plutôt qu'à découvert.
 * Chaque ovale est celui des photos ([MaskGeometry.faceEllipse]) : élargi, allongé, remonté.
 */
class MaskTimeline(private val windowUs: Long = 400_000) {
    private val times = ArrayList<Long>()
    private val faces = ArrayList<List<Face>>()

    /** Visages détectés à [timeUs] (en pixels de la sortie). Les temps arrivent dans l'ordre. */
    fun add(timeUs: Long, found: List<Face>) {
        require(times.isEmpty() || timeUs >= times.last()) { "temps dans le désordre" }
        times += timeUs
        faces += found
    }

    /** Ovales à graver sur l'image de temps [timeUs], sans ceux qui tombent entièrement hors de l'image. */
    fun at(timeUs: Long, width: Int, height: Int): List<Ellipse> {
        val out = ArrayList<Ellipse>()
        var i = firstAtOrAfter(timeUs - windowUs)
        while (i < times.size && times[i] <= timeUs + windowUs) {
            for (f in faces[i]) {
                val e = MaskGeometry.faceEllipse(f)
                if (e.cx + e.rx > 0f && e.cy + e.ry > 0f && e.cx - e.rx < width && e.cy - e.ry < height) out += e
            }
            i++
        }
        return out
    }

    private fun firstAtOrAfter(t: Long): Int {
        var lo = 0; var hi = times.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (times[mid] < t) lo = mid + 1 else hi = mid }
        return lo
    }
}
