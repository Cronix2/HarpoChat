// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Détection des visages sur l'appareil, avec YuNet exécuté par LiteRT : aucune connexion.
 * Une passe sur l'image entière, puis des tuiles de 640 px pour les visages lointains ;
 * les cadres sont fusionnés par suppression des non-maxima. Appel bloquant, à lancer hors
 * du fil de l'interface.
 */
class FaceDetector(context: Context) : AutoCloseable {
    private val interpreter: Interpreter
    private val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder())
    private val outputs = HashMap<Int, ByteBuffer>()
    private val names = HashMap<String, Int>()

    init {
        val model = context.assets.openFd(MODEL).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(4))
        for (i in 0 until interpreter.outputTensorCount) {
            val t = interpreter.getOutputTensor(i)
            names[t.name()] = i
            outputs[i] = ByteBuffer.allocateDirect(t.numBytes()).order(ByteOrder.nativeOrder())
        }
    }

    @Synchronized
    fun detect(bitmap: Bitmap, threshold: Float = 0.5f): List<Face> {
        val w = bitmap.width; val h = bitmap.height
        val found = ArrayList<Face>()
        // Passe entière : l'image réduite (ou agrandie) dans le carré de 640.
        found += pass(bitmap, 0, 0, w, h, SIZE.toFloat() / max(w, h), threshold)
        for (t in MaskGeometry.tiles(w, h, SIZE)) {
            found += pass(bitmap, t.x, t.y, minOf(SIZE, w - t.x), minOf(SIZE, h - t.y), 1f, threshold)
        }
        return YuNetDecoder.nms(found)
    }

    /** Analyse la région (x, y, rw, rh) mise à l'échelle [scale], et renvoie ses visages en pixels de l'image. */
    private fun pass(src: Bitmap, x: Int, y: Int, rw: Int, rh: Int, scale: Float, threshold: Float): List<Face> {
        val tw = max(1, (rw * scale).roundToInt()).coerceAtMost(SIZE)
        val th = max(1, (rh * scale).roundToInt()).coerceAtMost(SIZE)
        val region = if (x == 0 && y == 0 && rw == src.width && rh == src.height) src else Bitmap.createBitmap(src, x, y, rw, rh)
        val scaled = if (tw == rw && th == rh) region else Bitmap.createScaledBitmap(region, tw, th, true)
        val px = IntArray(tw * th)
        scaled.getPixels(px, 0, tw, 0, 0, tw, th)
        if (scaled !== src && scaled !== region) scaled.recycle()
        if (region !== src) region.recycle()

        // Entrée NHWC en BGR 0..255, image en haut à gauche, le reste en noir.
        input.clear()
        val f = input.asFloatBuffer()
        for (row in 0 until SIZE) for (col in 0 until SIZE) {
            if (row < th && col < tw) {
                val p = px[row * tw + col]
                f.put((p and 0xFF).toFloat()); f.put((p shr 8 and 0xFF).toFloat()); f.put((p shr 16 and 0xFF).toFloat())
            } else {
                f.put(0f); f.put(0f); f.put(0f)
            }
        }
        outputs.values.forEach { it.clear() }
        interpreter.runForMultipleInputsOutputs(arrayOf<Any>(input), outputs as Map<Int, Any>)

        fun read(name: String): FloatArray {
            val b = outputs.getValue(names.getValue(name)); b.rewind()
            return FloatArray(b.capacity() / 4).also { b.asFloatBuffer().get(it) }
        }
        val cls = YuNetDecoder.STRIDES.associateWith { read("cls_$it") }
        val obj = YuNetDecoder.STRIDES.associateWith { read("obj_$it") }
        val bbox = YuNetDecoder.STRIDES.associateWith { read("bbox_$it") }
        return YuNetDecoder.decode(cls, obj, bbox, SIZE, threshold).map {
            Face(x + it.x / scale, y + it.y / scale, it.w / scale, it.h / scale, it.score)
        }
    }

    @Synchronized
    override fun close() = interpreter.close()

    companion object {
        const val SIZE = 640
        const val MODEL = "yunet_2023mar_640.tflite"
    }
}
