// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Détection réelle (LiteRT) sur des photos de la NASA, comparée au modèle ONNX d'origine. */
@RunWith(AndroidJUnit4::class)
class FaceDetectorTest {
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val detector = FaceDetector(instr.targetContext)

    @After fun close() = detector.close()

    private fun image(name: String): Bitmap =
        instr.context.assets.open("faces/$name").use { BitmapFactory.decodeStream(it) }

    private fun expected(): Map<String, List<Face>> {
        val json = JSONObject(instr.context.assets.open("faces/expected.json").bufferedReader().readText())
        return json.keys().asSequence().associateWith { k ->
            val arr = json.getJSONArray(k)
            (0 until arr.length()).map { i ->
                val f = arr.getJSONArray(i)
                Face(f.getDouble(0).toFloat(), f.getDouble(1).toFloat(), f.getDouble(2).toFloat(), f.getDouble(3).toFloat(), f.getDouble(4).toFloat())
            }
        }
    }

    @Test fun les_cadres_egalent_la_reference_onnx() {
        for ((name, ref) in expected()) {
            val got = detector.detect(image(name))
            // Les mises à l'échelle d'Android et de PIL diffèrent un peu : un visage franc
            // (score >= 0,6) doit être retrouvé, et le nombre total ne s'écarter que d'un.
            for (r in ref.filter { it.score >= 0.6f }) {
                val best = got.maxOfOrNull { YuNetDecoder.iou(it, r) } ?: 0f
                assertTrue("$name : visage $r non retrouvé (meilleur IoU $best) parmi $got", best >= 0.85f)
            }
            assertTrue("$name : ${got.size} visages contre ${ref.size}", abs(got.size - ref.size) <= 1)
        }
    }

    @Test fun une_photo_de_groupe_donne_au_moins_cinq_visages() {
        assertTrue(detector.detect(image("iss020e008898.jpg")).size >= 5)
    }

    @Test fun une_image_unie_ne_donne_aucun_visage() {
        val plain = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(120, 130, 140)) }
        assertTrue(detector.detect(plain).isEmpty())
    }

    @Test fun une_petite_image_ne_plante_pas() {
        val tiny = Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        detector.detect(tiny)
        val tall = Bitmap.createBitmap(100, 3000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        detector.detect(tall)
    }
}
