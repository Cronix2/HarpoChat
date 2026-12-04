// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random

/** Chargement et encodage : seuls ces tests écrivent des images, dans le cache, et les effacent. */
@RunWith(AndroidJUnit4::class)
class PhotoPipelineTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = ArrayList<File>()

    @After fun cleanup() { files.forEach { it.delete() } }

    private fun write(bitmap: Bitmap, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG, exif: (ExifInterface) -> Unit = {}): Uri {
        val f = File.createTempFile("test", if (format == Bitmap.CompressFormat.PNG) ".png" else ".jpg", ctx.cacheDir)
        files += f
        f.outputStream().use { bitmap.compress(format, 95, it) }
        if (format == Bitmap.CompressFormat.JPEG) {
            val e = ExifInterface(f.absolutePath)
            exif(e)
            e.saveAttributes()
        }
        return Uri.fromFile(f)
    }

    private fun solid(w: Int, h: Int, color: Int = Color.GRAY) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    /** Marqueurs des segments d'en-tête d'un JPEG, jusqu'au début de l'image (SOS). */
    private fun markers(jpeg: ByteArray): List<Int> {
        assertEquals(0xFF, jpeg[0].toInt() and 0xFF); assertEquals(0xD8, jpeg[1].toInt() and 0xFF)
        val out = ArrayList<Int>()
        var i = 2
        while (i + 4 <= jpeg.size) {
            assertEquals(0xFF, jpeg[i].toInt() and 0xFF)
            val m = jpeg[i + 1].toInt() and 0xFF
            out += m
            if (m == 0xDA) break
            i += 2 + (((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF))
        }
        return out
    }

    @Test fun orientation_6_est_redressee() {
        val uri = write(solid(40, 20)) { it.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString()) }
        val b = PhotoLoader.load(ctx.contentResolver, uri)
        assertEquals(20, b.width)
        assertEquals(40, b.height)
    }

    @Test fun la_sortie_n_a_aucun_segment_app1_ni_app13() {
        val uri = write(solid(300, 200)) {
            it.setLatLong(48.8584, 2.2945)
            it.setAttribute(ExifInterface.TAG_MAKE, "Fabricant")
        }
        // L'entrée porte bien un EXIF.
        assertTrue(markers(File(uri.path!!).readBytes()).contains(0xE1))
        val out = MaskBaker.render(PhotoLoader.load(ctx.contentResolver, uri), emptyList())
        val m = markers(out)
        assertFalse("EXIF ou XMP présent : $m", m.contains(0xE1))
        assertFalse("IPTC présent : $m", m.contains(0xED))
    }

    @Test fun grand_cote_au_plus_1600() {
        val b = PhotoLoader.load(ctx.contentResolver, write(solid(3200, 1000)))
        assertEquals(1600, b.width)
        assertEquals(500, b.height)
    }

    @Test fun png_transparent_devient_opaque() {
        val b = PhotoLoader.load(ctx.contentResolver, write(solid(50, 50, Color.TRANSPARENT), Bitmap.CompressFormat.PNG))
        assertEquals(0xFF, Color.alpha(b.getPixel(10, 10)))
        assertFalse(b.hasAlpha())
    }

    @Test fun sortie_sous_1_mo_meme_pour_du_bruit() {
        val r = Random(1)
        val noise = Bitmap.createBitmap(IntArray(1600 * 1200) { 0xFF000000.toInt() or r.nextInt(0x1000000) }, 1600, 1200, Bitmap.Config.ARGB_8888)
        val out = MaskBaker.render(noise, emptyList())
        assertTrue("sortie de ${out.size} o", out.size < MaskBaker.MAX_BYTES)
    }

    @Test fun photo_de_la_camera_redressee_selon_sa_rotation() {
        val bytes = ByteArrayOutputStream().also { solid(40, 20).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        val b = PhotoLoader.fromJpeg(bytes, rotation = 270)
        assertEquals(20, b.width)
        assertEquals(40, b.height)
    }
}
