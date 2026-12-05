// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import app.calc.scientific.media.Ellipse
import app.calc.scientific.media.MaskBaker
import java.nio.ByteBuffer
import java.security.SecureRandom
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/** Plan d'une image YUV (luminance ou chrominance) : tampon, pas de ligne et pas de pixel. */
class Plane(val buf: ByteBuffer, val rowStride: Int, val pixelStride: Int) {
    fun at(x: Int, y: Int): Int = buf.get(y * rowStride + x * pixelStride).toInt() and 0xff
    fun put(x: Int, y: Int, v: Byte) { buf.put(y * rowStride + x * pixelStride, v) }
}

/**
 * Grain des masques d'une vidéo : une couleur YUV aléatoire par case de [grain] px, tirée une
 * fois pour toute la vidéo (le masque ne scintille pas). Rien ne dépend des pixels d'origine.
 */
class NoiseGrid(val w: Int, val h: Int, rnd: Random = SecureRandom().asKotlinRandom(), val grain: Int = MaskBaker.GRAIN) {
    val cols = (w + grain - 1) / grain
    private val rows = (h + grain - 1) / grain
    val y = ByteArray(cols * rows) { rnd.nextInt(16, 236).toByte() }
    val u = ByteArray(cols * rows) { rnd.nextInt(16, 241).toByte() }
    val v = ByteArray(cols * rows) { rnd.nextInt(16, 241).toByte() }
    fun cell(x: Int, yy: Int) = (yy / grain) * cols + x / grain
}

/** Image de sortie en YUV 4:2:0 planaire (I420), en mémoire. */
class I420(val w: Int, val h: Int) {
    val y = ByteArray(w * h)
    val u = ByteArray((w / 2) * (h / 2))
    val v = ByteArray((w / 2) * (h / 2))

    /**
     * Remplit l'image depuis une source YUV 4:2:0 de [srcW]×[srcH] (strides quelconques), tournée de
     * [rotation] degrés dans le sens horaire puis réduite : chaque pixel est la moyenne de quatre
     * points répartis sur sa zone, ce qui évite le crénelage d'un simple échantillonnage.
     */
    fun sample(srcW: Int, srcH: Int, yP: Plane, uP: Plane, vP: Plane, rotation: Int) {
        sampleInto(srcW, srcH, w, h, rotation, yP, y)
        sampleInto(srcW / 2, srcH / 2, w / 2, h / 2, rotation, uP, u)
        sampleInto(srcW / 2, srcH / 2, w / 2, h / 2, rotation, vP, v)
    }

    /** Grave les ovales [masks] avec le grain [grid] (luminance et chrominance). */
    fun bake(masks: List<Ellipse>, grid: NoiseGrid) {
        for (m in masks) {
            val x0 = floor(m.cx - m.rx).toInt().coerceAtLeast(0); val x1 = ceil(m.cx + m.rx).toInt().coerceAtMost(w - 1)
            val y0 = floor(m.cy - m.ry).toInt().coerceAtLeast(0); val y1 = ceil(m.cy + m.ry).toInt().coerceAtMost(h - 1)
            for (yy in y0..y1) for (x in x0..x1) {
                if (m.contains(x + 0.5f, yy + 0.5f)) y[yy * w + x] = grid.y[grid.cell(x, yy)]
            }
            val cw = w / 2
            for (cy in (y0 / 2)..minOf(y1 / 2, h / 2 - 1)) for (cx in (x0 / 2)..minOf(x1 / 2, cw - 1)) {
                // Le pixel de chrominance couvre 2×2 pixels : il est grisé si son centre est sous le masque.
                if (m.contains(2 * cx + 1f, 2 * cy + 1f)) {
                    val c = grid.cell(2 * cx, 2 * cy)
                    u[cy * cw + cx] = grid.u[c]; v[cy * cw + cx] = grid.v[c]
                }
            }
        }
    }

    /** Copie vers les plans d'entrée d'un encodeur (strides quelconques). */
    fun writeTo(yP: Plane, uP: Plane, vP: Plane) {
        for (yy in 0 until h) for (x in 0 until w) yP.put(x, yy, y[yy * w + x])
        val cw = w / 2
        for (yy in 0 until h / 2) for (x in 0 until cw) { uP.put(x, yy, u[yy * cw + x]); vP.put(x, yy, v[yy * cw + x]) }
    }

    /** Pixels ARGB (BT.601), pour la détection des visages. */
    fun toArgb(): IntArray {
        val out = IntArray(w * h)
        val cw = w / 2
        for (yy in 0 until h) for (x in 0 until w) {
            val l = (y[yy * w + x].toInt() and 0xff).toFloat()
            val c = (yy / 2).coerceAtMost(h / 2 - 1) * cw + (x / 2).coerceAtMost(cw - 1)
            val cb = (u[c].toInt() and 0xff) - 128f; val cr = (v[c].toInt() and 0xff) - 128f
            val r = clamp(l + 1.402f * cr); val g = clamp(l - 0.344f * cb - 0.714f * cr); val b = clamp(l + 1.772f * cb)
            out[yy * w + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    fun wipe() { y.fill(0); u.fill(0); v.fill(0) }

    private fun clamp(f: Float) = f.toInt().coerceIn(0, 255)

    private companion object {
        /** Un plan : sortie [outW]×[outH] tirée de la source [srcW]×[srcH] tournée de [rotation]. */
        fun sampleInto(srcW: Int, srcH: Int, outW: Int, outH: Int, rotation: Int, p: Plane, out: ByteArray) {
            val turned = rotation % 180 != 0
            val dispW = if (turned) srcH else srcW
            val dispH = if (turned) srcW else srcH
            val sx = dispW.toFloat() / outW; val sy = dispH.toFloat() / outH
            val qx = sx / 4; val qy = sy / 4
            for (v in 0 until outH) {
                val dv = (v + 0.5f) * sy
                for (u in 0 until outW) {
                    val du = (u + 0.5f) * sx
                    var sum = 0
                    sum += pick(p, srcW, srcH, rotation, du - qx, dv - qy)
                    sum += pick(p, srcW, srcH, rotation, du + qx, dv - qy)
                    sum += pick(p, srcW, srcH, rotation, du - qx, dv + qy)
                    sum += pick(p, srcW, srcH, rotation, du + qx, dv + qy)
                    out[v * outW + u] = ((sum + 2) / 4).toByte()
                }
            }
        }

        /** Valeur source au point (du, dv) de l'image tournée. */
        fun pick(p: Plane, srcW: Int, srcH: Int, rotation: Int, du: Float, dv: Float): Int {
            val x: Float; val y: Float
            when (rotation) {
                90 -> { x = dv; y = srcH - du }
                180 -> { x = srcW - du; y = srcH - dv }
                270 -> { x = srcW - dv; y = du }
                else -> { x = du; y = dv }
            }
            return p.at(x.toInt().coerceIn(0, srcW - 1), y.toInt().coerceIn(0, srcH - 1))
        }
    }
}
