// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.calc.scientific.media.video.MemorySource
import app.calc.scientific.media.video.Plane
import app.calc.scientific.media.video.VideoRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class VideoRecorderTest {
    /** Image de caméra synthétique 1280×720, chroma entrelacé comme sur beaucoup de téléphones. */
    private class CamFrame(val w: Int = 1280, val h: Int = 720, luma: Int) {
        val y = ByteBuffer.allocateDirect(w * h).also { b -> for (i in 0 until w * h) b.put(i, luma.toByte()) }
        val uv = ByteBuffer.allocateDirect(w * h / 2).also { b -> for (i in 0 until w * h / 2) b.put(i, 128.toByte()) }
        val u = Plane(uv, w, 2)
        val v = Plane(uv.duplicate().also { it.position(1) }.slice(), w, 2)
        val yp = Plane(y, w, 1)
    }

    private fun formats(mp4: ByteArray): List<MediaFormat> {
        val ex = MediaExtractor().apply { setDataSource(MemorySource(mp4)) }
        return (0 until ex.trackCount).map { ex.getTrackFormat(it) }.also { ex.release() }
    }

    private fun pcm(seconds: Double) = ShortArray((16_000 * seconds).toInt()) { (4000 * sin(2 * PI * 200 * it / 16_000)).toInt().toShort() }

    @Test fun enregistrement_court_relu() {
        val rec = VideoRecorder()
        for (i in 0 until 45) {
            val f = CamFrame(luma = 60 + i)
            assertTrue(rec.onFrame(f.w, f.h, f.yp, f.u, f.v, 90, 5_000_000_000L + i * 33_333_333L))
        }
        val mp4 = rec.stop(pcm(1.5))!!
        val tracks = formats(mp4)
        assertEquals(2, tracks.size)
        val video = tracks.first { it.getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        // Enregistrée au format de sortie, l'orientation notée dans le fichier.
        assertEquals(848, video.getInteger(MediaFormat.KEY_WIDTH))
        assertEquals(480, video.getInteger(MediaFormat.KEY_HEIGHT))
        assertEquals(90, video.getInteger(MediaFormat.KEY_ROTATION))
        assertEquals(1_500_000.0, video.getLong(MediaFormat.KEY_DURATION).toDouble(), 100_000.0)
        assertTrue(tracks.any { it.getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") })
    }

    @Test fun limite_de_30_secondes() {
        var limited = false
        val rec = VideoRecorder(maxUs = 1_000_000, onLimit = { limited = true })
        val f = CamFrame(640, 480, 90)
        var accepted = 0
        for (i in 0 until 60) if (rec.onFrame(f.w, f.h, f.yp, f.u, f.v, 0, i * 33_333_333L)) accepted++
        assertTrue(limited)
        assertEquals(30.0, accepted.toDouble(), 1.0)
        assertTrue(rec.stop(null)!!.isNotEmpty())
    }

    @Test fun sans_son() {
        val rec = VideoRecorder()
        val f = CamFrame(640, 480, 100)
        for (i in 0 until 10) rec.onFrame(f.w, f.h, f.yp, f.u, f.v, 0, i * 33_333_333L)
        assertEquals(1, formats(rec.stop(null)!!).size)
    }

    @Test fun aucune_image_rien_a_rendre() {
        assertNull(VideoRecorder().stop(pcm(1.0)))
    }

    @Test fun apres_l_arret_les_images_sont_refusees() {
        val rec = VideoRecorder()
        val f = CamFrame(640, 480, 100)
        rec.onFrame(f.w, f.h, f.yp, f.u, f.v, 0, 0)
        rec.wipe()
        assertFalse(rec.onFrame(f.w, f.h, f.yp, f.u, f.v, 0, 33_333_333L))
        assertNull(rec.stop(null))
    }
}
