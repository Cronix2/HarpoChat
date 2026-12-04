// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Cadre d'un visage détecté, en pixels de l'image analysée. */
data class Face(val x: Float, val y: Float, val w: Float, val h: Float, val score: Float)

/**
 * Décodage des sorties de YuNet (OpenCV Zoo, 2023mar), comme le fait `FaceDetectorYN`
 * d'OpenCV : pour chaque pas (8, 16, 32), une cellule de la grille porte un score de classe,
 * un score d'objet et un cadre relatif à la cellule.
 */
object YuNetDecoder {
    val STRIDES = intArrayOf(8, 16, 32)

    fun decode(
        cls: Map<Int, FloatArray>,
        obj: Map<Int, FloatArray>,
        bbox: Map<Int, FloatArray>,
        size: Int = 640,
        threshold: Float = 0.5f
    ): List<Face> {
        val out = ArrayList<Face>()
        for (s in STRIDES) {
            val c = cls.getValue(s); val o = obj.getValue(s); val b = bbox.getValue(s)
            val cols = size / s
            for (idx in c.indices) {
                val score = sqrt(c[idx].coerceIn(0f, 1f) * o[idx].coerceIn(0f, 1f))
                if (score < threshold) continue
                val r = idx / cols; val col = idx % cols
                val cx = (col + b[4 * idx]) * s
                val cy = (r + b[4 * idx + 1]) * s
                val w = exp(b[4 * idx + 2]) * s
                val h = exp(b[4 * idx + 3]) * s
                out += Face(cx - w / 2, cy - h / 2, w, h, score)
            }
        }
        return out
    }

    /** Suppression des non-maxima : du meilleur score au moins bon, on écarte ce qui recouvre un cadre gardé. */
    fun nms(faces: List<Face>, iou: Float = 0.3f): List<Face> {
        val kept = ArrayList<Face>()
        for (f in faces.sortedByDescending { it.score }) {
            if (kept.none { iou(it, f) > iou }) kept += f
        }
        return kept
    }

    fun iou(a: Face, b: Face): Float {
        val ix = max(0f, min(a.x + a.w, b.x + b.w) - max(a.x, b.x))
        val iy = max(0f, min(a.y + a.h, b.y + b.h) - max(a.y, b.y))
        val inter = ix * iy
        val union = a.w * a.h + b.w * b.h - inter
        return if (union <= 0f) 0f else inter / union
    }
}
