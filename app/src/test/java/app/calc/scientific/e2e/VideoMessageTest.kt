// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VideoMessageTest {

    private fun video(bucket: Int = AppMessage.Video.BUCKET_4M, length: Int = 3_600_000, ms: Int = 24_000) = AppMessage.Video(
        id = AppMessage.newId(), sentAt = 1_800_000_000_000, ttlSeconds = 3600,
        secret = Crypto.random(32), epoch = 20_456, key = Crypto.random(32),
        bucket = bucket, length = length, durationMs = ms, width = 848, height = 480
    )

    /** Position du palier, de la longueur et de la durée dans le message codé. */
    private val bucketAt = 2 + 16 + 8 + 4 + 32 + 4 + 32
    private val lengthAt = bucketAt + 1
    private val durationAt = lengthAt + 4

    private fun ByteArray.putInt(at: Int, v: Int) = also { java.nio.ByteBuffer.wrap(it).putInt(at, v) }

    @Test fun aller_retour() {
        val v = video()
        val d = AppMessage.decode(AppMessage.encode(v)) as AppMessage.Video
        assertArrayEquals(v.id, d.id)
        assertEquals(v.sentAt, d.sentAt)
        assertEquals(3600L, d.ttlSeconds)
        assertArrayEquals(v.secret, d.secret)
        assertEquals(20_456L, d.epoch)
        assertArrayEquals(v.key, d.key)
        assertEquals(AppMessage.Video.BUCKET_4M, d.bucket)
        assertEquals(3_600_000, d.length)
        assertEquals(24_000, d.durationMs)
        assertEquals(848, d.width)
        assertEquals(480, d.height)
    }

    @Test fun palier_4m_admis_pour_une_video() {
        assertEquals(2, AppMessage.Video.bucketFor(3_600_000))
        assertEquals(0, AppMessage.Video.bucketFor(200_000))
        assertNull(AppMessage.Video.bucketFor((4 shl 20) + 1))
        assertNotNull(AppMessage.decode(AppMessage.encode(video(length = 4 shl 20))))
    }

    @Test fun taille_hors_palier_refusee() {
        val ok = AppMessage.encode(video(bucket = 1, length = 1_000_000))
        assertNotNull(AppMessage.decode(ok))
        assertNull(AppMessage.decode(ok.copyOf().putInt(lengthAt, (1 shl 20) + 1)))
        assertNull(AppMessage.decode(ok.copyOf().putInt(lengthAt, 0)))
    }

    @Test fun duree_hors_bornes_refusee() {
        val ok = AppMessage.encode(video())
        assertNull(AppMessage.decode(ok.copyOf().putInt(durationAt, 0)))
        assertNull(AppMessage.decode(ok.copyOf().putInt(durationAt, 30_001)))
        assertNotNull(AppMessage.decode(ok.copyOf().putInt(durationAt, 30_000)))
    }

    @Test fun palier_inconnu_refuse() {
        assertNull(AppMessage.decode(AppMessage.encode(video()).also { it[bucketAt] = 3 }))
    }
}
