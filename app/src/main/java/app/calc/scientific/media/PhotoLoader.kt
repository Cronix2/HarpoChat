// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/**
 * Lecture d'une photo en mémoire seulement : jamais de copie sur le disque.
 * La sortie est redressée, réduite à [maxSide] px sur le grand côté et opaque.
 */
object PhotoLoader {
    const val MAX_SIDE = 1600

    fun load(resolver: ContentResolver, uri: Uri, maxSide: Int = MAX_SIDE): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(resolver, uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("image illisible")
        val rotation = runCatching { open(resolver, uri).use { ExifInterface(it).rotationDegrees } }.getOrDefault(0)
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) }
        val raw = open(resolver, uri).use { BitmapFactory.decodeStream(it, null, opts) } ?: throw IOException("image illisible")
        return finish(raw, rotation, maxSide)
    }

    /** Photo de la caméra intégrée : JPEG en mémoire et rotation donnée par CameraX. */
    fun fromJpeg(bytes: ByteArray, rotation: Int, maxSide: Int = MAX_SIDE): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: throw IOException("image illisible")
        return finish(raw, rotation, maxSide)
    }

    private fun open(resolver: ContentResolver, uri: Uri) =
        resolver.openInputStream(uri) ?: throw IOException("image introuvable")

    /** Plus grande puissance de 2 qui garde le grand côté au-dessus de [maxSide]. */
    private fun sampleSize(w: Int, h: Int, maxSide: Int): Int {
        var s = 1
        while (max(w, h) / (s * 2) >= maxSide) s *= 2
        return s
    }

    /** Rotation, mise à l'échelle exacte et fond noir sous la transparence, en une seule copie. */
    private fun finish(raw: Bitmap, rotation: Int, maxSide: Int): Bitmap {
        val scale = min(1f, maxSide.toFloat() / max(raw.width, raw.height))
        val swap = rotation % 180 != 0
        val outW = Math.round((if (swap) raw.height else raw.width) * scale)
        val outH = Math.round((if (swap) raw.width else raw.height) * scale)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val m = Matrix().apply {
            postTranslate(-raw.width / 2f, -raw.height / 2f)
            postRotate(rotation.toFloat())
            postScale(scale, scale)
            postTranslate(outW / 2f, outH / 2f)
        }
        Canvas(out).apply {
            drawColor(Color.BLACK)
            drawBitmap(raw, m, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        out.setHasAlpha(false)
        raw.recycle()
        return out
    }
}

/**
 * Grave les masques sur une copie de la photo, puis l'encode en JPEG sans aucune métadonnée
 * (`Bitmap.compress` n'en écrit pas). Qualité 80, 70 puis 60 ; si cela ne suffit pas pour
 * tenir sous [MaskBaker.MAX_BYTES], l'image est réduite et l'on recommence.
 */
fun MaskBaker.render(bitmap: Bitmap, masks: List<Mask>): ByteArray {
    val w = bitmap.width; val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    bake(pixels, w, h, masks)
    var img = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    while (true) {
        for (q in intArrayOf(80, 70, 60)) {
            val bytes = ByteArrayOutputStream().also { img.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
            if (bytes.size < MaskBaker.MAX_BYTES) { img.recycle(); return bytes }
        }
        val smaller = Bitmap.createScaledBitmap(img, max(1, img.width * 3 / 4), max(1, img.height * 3 / 4), true)
        img.recycle()
        img = smaller
    }
}
