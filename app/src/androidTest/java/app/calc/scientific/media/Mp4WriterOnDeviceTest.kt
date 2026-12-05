// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.calc.scientific.media.video.AudioPrep
import app.calc.scientific.media.video.H264Encoder
import app.calc.scientific.media.video.I420
import app.calc.scientific.media.video.MemorySource
import app.calc.scientific.media.video.Mp4Writer
import app.calc.scientific.media.voice.AacCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class Mp4WriterOnDeviceTest {

    private fun build(withAudio: Boolean): ByteArray {
        val w = Mp4Writer(320, 240)
        H264Encoder(320, 240, 500_000, w).use { enc ->
            val f = I420(320, 240)
            for (i in 0 until 30) {
                f.y.fill((40 + i * 5).toByte()); f.u.fill(100); f.v.fill(150.toByte())
                enc.encode(f, i * 33_333L)
            }
            enc.finish()
        }
        if (withAudio) {
            val pcm = ShortArray(16_000) { (6000 * sin(2 * PI * 300 * it / 16_000)).toInt().toShort() }
            AudioPrep.writeAac(w, AacCodec.encode(pcm))
        }
        return w.finish()
    }

    private fun tracks(mp4: ByteArray): MediaExtractor = MediaExtractor().apply { setDataSource(MemorySource(mp4)) }

    private fun mime(ex: MediaExtractor, i: Int) = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)!!

    @Test fun mediaextractor_relit_le_mp4() {
        val mp4 = build(withAudio = true)
        val ex = tracks(mp4)
        try {
            assertEquals(2, ex.trackCount)
            val v = (0 until ex.trackCount).first { mime(ex, it).startsWith("video/") }
            val a = (0 until ex.trackCount).first { mime(ex, it).startsWith("audio/") }
            val vf = ex.getTrackFormat(v)
            assertEquals(320, vf.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals(240, vf.getInteger(MediaFormat.KEY_HEIGHT))
            assertEquals(1_000_000.0, vf.getLong(MediaFormat.KEY_DURATION).toDouble(), 50_000.0)
            assertEquals(16_000, ex.getTrackFormat(a).getInteger(MediaFormat.KEY_SAMPLE_RATE))

            // 30 échantillons vidéo, dans l'ordre, et la première image se décode.
            ex.selectTrack(v)
            var count = 0
            var last = -1L
            val buf = java.nio.ByteBuffer.allocate(1 shl 20)
            while (ex.readSampleData(buf, 0) >= 0) {
                assertTrue(ex.sampleTime > last)
                last = ex.sampleTime
                count++
                ex.advance()
            }
            assertEquals(30, count)
            assertTrue(decodesFirstFrame(mp4, v))
        } finally {
            ex.release()
        }
    }

    @Test fun sans_son_une_seule_piste() {
        val ex = tracks(build(withAudio = false))
        try {
            assertEquals(1, ex.trackCount)
        } finally {
            ex.release()
        }
    }

    private fun decodesFirstFrame(mp4: ByteArray, track: Int): Boolean {
        val ex = tracks(mp4)
        val format = ex.getTrackFormat(track)
        ex.selectTrack(track)
        val dec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            dec.configure(format, null, null, 0)
            dec.start()
            val info = MediaCodec.BufferInfo()
            repeat(200) {
                val i = dec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                    if (n < 0) dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    else { dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) { dec.releaseOutputBuffer(o, false); if (info.size > 0) return true }
            }
            return false
        } finally {
            dec.stop(); dec.release(); ex.release()
        }
    }
}
