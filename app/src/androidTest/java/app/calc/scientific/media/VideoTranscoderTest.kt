// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import app.calc.scientific.media.video.GpuVideoTranscoder
import app.calc.scientific.media.video.Transcoder
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.media.video.AudioPrep
import app.calc.scientific.media.video.H264Encoder
import app.calc.scientific.media.video.I420
import app.calc.scientific.media.video.MemorySource
import app.calc.scientific.media.video.Mp4Writer
import app.calc.scientific.media.video.Plane
import app.calc.scientific.media.video.TooLargeException
import app.calc.scientific.media.video.VideoDecoder
import app.calc.scientific.media.video.VideoInput
import app.calc.scientific.media.video.VideoResult
import app.calc.scientific.media.video.VideoTranscoder
import app.calc.scientific.media.voice.AacCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Traitement processeur ; [GpuVideoTranscoderTest] rejoue les mêmes vérifications sur la carte graphique. */
@RunWith(AndroidJUnit4::class)
open class VideoTranscoderTest {
    private val ctx = InstrumentationRegistry.getInstrumentation()
    private val detector = FaceDetector(ctx.targetContext)
    @After fun close() = detector.close()

    private val faces: Bitmap by lazy {
        val src = ctx.context.assets.open("faces/iss012-s-002.jpg").use { BitmapFactory.decodeStream(it) }
        Bitmap.createScaledBitmap(src, 800, 800 * src.height / src.width, true)
    }

    private val widened = HashMap<Int, Bitmap>()
    /** La photo de groupe, assez large pour une image de [w] px qui défile de 160 px. */
    private fun wide(w: Int): Bitmap = widened.getOrPut(w) {
        Bitmap.createScaledBitmap(faces, w + 160, (w + 160) * faces.height / faces.width, true)
    }

    private fun argbToI420(px: IntArray, w: Int, h: Int): I420 {
        val f = I420(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px[y * w + x]
            val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
            f.y[y * w + x] = (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255).toByte()
            if (x % 2 == 0 && y % 2 == 0) {
                val i = (y / 2) * (w / 2) + x / 2
                f.u[i] = (128 - 0.169 * r - 0.331 * g + 0.5 * b).toInt().coerceIn(0, 255).toByte()
                f.v[i] = (128 + 0.5 * r - 0.419 * g - 0.081 * b).toInt().coerceIn(0, 255).toByte()
            }
        }
        return f
    }

    /**
     * Vidéo synthétique en mémoire : [seconds] s à [fps] img/s de [w]×[h]. [content] dessine chaque
     * image (par défaut : la photo de groupe, qui défile lentement). Son sinusoïdal si [audio].
     */
    private fun synth(
        seconds: Double, w: Int = 640, h: Int = 360, fps: Int = 30, rotation: Int = 0, audio: Boolean = true, bps: Int = 2_000_000,
        content: ((Int) -> I420)? = null
    ): ByteArray {
        val out = Mp4Writer(w, h, rotation)
        val n = (seconds * fps).toInt()
        H264Encoder(w, h, bps, out, fps).use { enc ->
            for (i in 0 until n) {
                val frame = content?.invoke(i) ?: run {
                    val crop = Bitmap.createBitmap(wide(w), (i * 2) % 160, 0, w, minOf(h, wide(w).height))
                    val px = IntArray(w * h)
                    crop.getPixels(px, 0, w, 0, 0, w, crop.height)
                    argbToI420(px, w, h)
                }
                enc.encode(frame, i * 1_000_000L / fps)
            }
            enc.finish()
        }
        if (audio) {
            val pcm = ShortArray((seconds * 16_000).toInt()) { (5000 * sin(2 * PI * 220 * it / 16_000)).toInt().toShort() }
            AudioPrep.writeAac(out, AacCodec.encode(pcm))
        }
        return out.finish()
    }

    protected open fun make(detect: (Bitmap) -> List<Face>, onAttempt: (Int) -> Unit = {}): Transcoder = VideoTranscoder(detect, onAttempt)

    private fun transcoder(detect: ((Bitmap) -> List<Face>)? = null) =
        make(detect ?: { b -> detector.detect(b, 0.4f) })

    private fun facesIn(mp4: ByteArray, everyUs: Long = 300_000): List<Int> {
        val counts = ArrayList<Int>()
        var next = 0L
        VideoDecoder.frames(VideoInput.Memory(mp4), Long.MAX_VALUE) { image, pts, srcW, srcH ->
            if (pts >= next) {
                next = pts + everyUs
                val p = image.planes
                val f = I420(srcW, srcH).apply {
                    sample(srcW, srcH, Plane(p[0].buffer, p[0].rowStride, p[0].pixelStride), Plane(p[1].buffer, p[1].rowStride, p[1].pixelStride), Plane(p[2].buffer, p[2].rowStride, p[2].pixelStride), 0)
                }
                val bmp = Bitmap.createBitmap(f.toArgb(), srcW, srcH, Bitmap.Config.ARGB_8888)
                counts += detector.detect(bmp, 0.5f).size
            }
        }
        return counts
    }

    private fun tracks(mp4: ByteArray): List<MediaFormat> {
        val ex = MediaExtractor().apply { setDataSource(MemorySource(mp4)) }
        return (0 until ex.trackCount).map { ex.getTrackFormat(it) }.also { ex.release() }
    }

    private fun run(input: ByteArray, t: Transcoder = transcoder(), bps: Int? = null): VideoResult = runBlocking(Dispatchers.Default) {
        t.run(VideoInput.Memory(input), {}, bps)
    }

    @Test fun visage_masque_dans_la_sortie() {
        val src = synth(3.0)
        assertTrue("la source doit montrer des visages", facesIn(src).all { it >= 1 })
        val out = run(src)
        val found = facesIn(out.mp4)
        assertTrue("visages encore visibles : $found", found.all { it == 0 })
    }

    @Test fun dimensions_duree_et_taille() {
        val out = run(synth(3.0, 1280, 720))
        assertEquals(848, out.width)
        assertEquals(480, out.height)
        assertEquals(3000.0, out.durationMs.toDouble(), 150.0)
        assertTrue(out.mp4.size < 4 shl 20)
        assertFalse(out.trimmed)
        val video = tracks(out.mp4).first { it.getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        assertEquals(848, video.getInteger(MediaFormat.KEY_WIDTH))
        val audio = tracks(out.mp4).first { it.getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        assertEquals(16_000, audio.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        assertEquals(1, audio.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
    }

    @Test fun rotation_90_donne_une_sortie_portrait() {
        val out = run(synth(1.0, 640, 360, rotation = 90), transcoder { emptyList() })
        assertEquals(352, out.width) // 360 → arrondi à 16
        assertEquals(640, out.height)
        val video = tracks(out.mp4).first { it.getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
        assertFalse(video.containsKey(MediaFormat.KEY_ROTATION) && video.getInteger(MediaFormat.KEY_ROTATION) != 0)
    }

    @Test fun video_sans_son() {
        val out = run(synth(1.0, audio = false), transcoder { emptyList() })
        assertEquals(1, tracks(out.mp4).size)
    }

    @Test fun coupe_a_30_secondes() {
        val plain = I420(160, 96).apply { y.fill(90); u.fill(120); v.fill(130.toByte()) }
        val out = run(synth(32.0, 160, 96, fps = 10, audio = false, bps = 100_000) { plain }, transcoder { emptyList() })
        assertTrue(out.trimmed)
        assertTrue("durée ${out.durationMs}", out.durationMs in 29_000..30_000)
    }

    @Test fun annulation_efface_les_tampons() = runBlocking {
        val src = synth(3.0)
        var progressed = false
        val job = async(Dispatchers.Default) { transcoder().run(VideoInput.Memory(src), { if (it > 0.1f) progressed = true }) }
        withTimeout(60_000) { while (!progressed) kotlinx.coroutines.delay(20) }
        job.cancel()
        try {
            withTimeout(5_000) { job.await() }
            fail("le traitement aurait dû être annulé")
        } catch (e: CancellationException) {
            // attendu : arrêt rapide, codecs libérés dans le finally
        }
    }

    @Test fun trop_lourd_reessaie_puis_refuse() {
        val rnd = Random(9)
        val noise = I420(848, 480)
        val src = synth(4.0, 848, 480, audio = false, bps = 20_000_000) { rnd.nextBytes(noise.y); rnd.nextBytes(noise.u); rnd.nextBytes(noise.v); noise }
        val calls = ArrayList<Int>()
        val t = make({ emptyList() }, onAttempt = { calls += it })
        try {
            run(src, t, bps = 40_000_000)
            fail("une sortie de plus de 4 Mio aurait dû être refusée")
        } catch (e: TooLargeException) {
            assertEquals(listOf(40_000_000, 28_000_000), calls)
        }
    }

    @Suppress("unused")
    private fun ByteBuffer.copy(): ByteArray = ByteArray(remaining()).also { duplicate().get(it) }

    @Test fun duree_du_traitement() {
        val src = synth(5.0, 1280, 720)
        val t0 = System.nanoTime()
        run(src)
        val ms = (System.nanoTime() - t0) / 1_000_000
        android.util.Log.i("calc.video", "${javaClass.simpleName} : 5 s de 1280x720 traitées en $ms ms")
    }
}

/** Mêmes vérifications, traitement sur la carte graphique en un seul décodage. */
@RunWith(AndroidJUnit4::class)
class GpuVideoTranscoderTest : VideoTranscoderTest() {
    override fun make(detect: (Bitmap) -> List<Face>, onAttempt: (Int) -> Unit): Transcoder = GpuVideoTranscoder(detect, onAttempt)
}
