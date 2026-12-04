// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import kotlin.math.max

/** Zone carrée de l'image analysée séparément, pour voir les visages lointains. */
data class Tile(val x: Int, val y: Int, val size: Int)

/** Ellipse en coordonnées de l'image. */
data class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float) {
    fun contains(x: Float, y: Float): Boolean {
        if (rx <= 0f || ry <= 0f) return false
        val dx = (x - cx) / rx; val dy = (y - cy) / ry
        return dx * dx + dy * dy <= 1f
    }
}

/** Ce qui est gravé sur la photo : l'ellipse d'un visage, ou un trait de pinceau. */
sealed interface Mask {
    data class Oval(val e: Ellipse) : Mask
    data class Stroke(val points: List<Pair<Float, Float>>, val radius: Float) : Mask
}

object MaskGeometry {
    const val WIDEN = 1.3f
    const val HEIGHTEN = 1.4f
    /** Décalage vers le haut, en fraction de la hauteur du visage : front et cheveux. */
    const val RAISE = 0.1f

    /**
     * Tuiles carrées de [tile] px qui couvrent toute l'image avec un chevauchement de [overlap],
     * seulement si son grand côté atteint [minSide]. Une tuile ne sort jamais de l'image,
     * sauf sur un côté plus court que la tuile, où elle commence à 0.
     */
    fun tiles(w: Int, h: Int, tile: Int = 640, overlap: Float = 0.2f, minSide: Int = 1000): List<Tile> {
        if (max(w, h) < minSide) return emptyList()
        val step = (tile * (1f - overlap)).toInt()
        val xs = starts(w, tile, step); val ys = starts(h, tile, step)
        return ys.flatMap { y -> xs.map { x -> Tile(x, y, tile) } }
    }

    private fun starts(len: Int, tile: Int, step: Int): List<Int> {
        if (len <= tile) return listOf(0)
        val out = ArrayList<Int>()
        var p = 0
        while (p + tile < len) { out += p; p += step }
        out += len - tile
        return out.distinct()
    }

    /** Ellipse qui couvre le visage, élargie et remontée pour prendre le front et les cheveux. */
    fun faceEllipse(f: Face): Ellipse =
        Ellipse(f.x + f.w / 2, f.y + f.h / 2 - RAISE * f.h, f.w * WIDEN / 2, f.h * HEIGHTEN / 2)
}
