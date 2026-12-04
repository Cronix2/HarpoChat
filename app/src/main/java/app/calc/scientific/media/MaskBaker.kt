// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import java.security.SecureRandom
import java.util.Random
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Gravure des masques : chaque pixel couvert est remplacé par la couleur de son grain,
 * tirée au hasard. Rien ne dépend des pixels d'origine et le bord est net : aucune
 * information du visage ne survit sous le masque.
 */
object MaskBaker {
    const val GRAIN = 6
    /** Plafond de la photo encodée : le palier de 1 Mo des pièces jointes. */
    const val MAX_BYTES = 1 shl 20

    /** Le pixel (x, y), pris en son centre, est-il sous le masque ? */
    fun covers(m: Mask, x: Int, y: Int): Boolean {
        val px = x + 0.5f; val py = y + 0.5f
        return when (m) {
            is Mask.Oval -> m.e.contains(px, py)
            is Mask.Stroke -> strokeCovers(m, px, py)
        }
    }

    fun bake(pixels: IntArray, w: Int, h: Int, masks: List<Mask>, rnd: Random = SecureRandom(), grain: Int = GRAIN) {
        val cols = (w + grain - 1) / grain
        val rows = (h + grain - 1) / grain
        val palette = IntArray(cols * rows) { noiseColor(rnd) }
        for (m in masks) {
            val (x0, y0, x1, y1) = bounds(m, w, h) ?: continue
            for (y in y0..y1) for (x in x0..x1) {
                if (covers(m, x, y)) pixels[y * w + x] = palette[(y / grain) * cols + x / grain]
            }
        }
    }

    /** Gris aléatoire légèrement teinté de menthe, opaque. */
    private fun noiseColor(rnd: Random): Int {
        val g = 40 + rnd.nextInt(161)
        val r = (g * 0.85f).toInt(); val b = (g * 0.92f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private data class Box(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

    /** Rectangle des pixels à examiner, découpé à l'image ; null s'il est vide. */
    private fun bounds(m: Mask, w: Int, h: Int): Box? {
        val (l, t, r, b) = when (m) {
            is Mask.Oval -> listOf(m.e.cx - m.e.rx, m.e.cy - m.e.ry, m.e.cx + m.e.rx, m.e.cy + m.e.ry)
            is Mask.Stroke -> if (m.points.isEmpty()) return null else listOf(
                m.points.minOf { it.first } - m.radius, m.points.minOf { it.second } - m.radius,
                m.points.maxOf { it.first } + m.radius, m.points.maxOf { it.second } + m.radius
            )
        }
        val x0 = max(0, floor(l).toInt()); val y0 = max(0, floor(t).toInt())
        val x1 = min(w - 1, ceil(r).toInt()); val y1 = min(h - 1, ceil(b).toInt())
        return if (x0 > x1 || y0 > y1) null else Box(x0, y0, x1, y1)
    }

    private fun strokeCovers(s: Mask.Stroke, px: Float, py: Float): Boolean {
        val r2 = s.radius * s.radius
        val pts = s.points
        if (pts.size == 1) return dist2(px, py, pts[0].first, pts[0].second) <= r2
        for (i in 1 until pts.size) {
            if (segDist2(px, py, pts[i - 1], pts[i]) <= r2) return true
        }
        return false
    }

    private fun dist2(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = ax - bx; val dy = ay - by
        return dx * dx + dy * dy
    }

    private fun segDist2(px: Float, py: Float, a: Pair<Float, Float>, b: Pair<Float, Float>): Float {
        val vx = b.first - a.first; val vy = b.second - a.second
        val len2 = vx * vx + vy * vy
        val t = if (len2 == 0f) 0f else (((px - a.first) * vx + (py - a.second) * vy) / len2).coerceIn(0f, 1f)
        return dist2(px, py, a.first + t * vx, a.second + t * vy)
    }
}
