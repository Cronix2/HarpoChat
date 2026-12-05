// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMessageTest {

    private fun voice(bucket: Int = AppMessage.Photo.BUCKET_256K, length: Int = 180_000, ms: Int = 60_000, bars: Int = 32) = AppMessage.Voice(
        id = AppMessage.newId(), sentAt = 1_800_000_000_000, ttlSeconds = 3600,
        secret = Crypto.random(32), epoch = 20_456, key = Crypto.random(32),
        bucket = bucket, length = length, durationMs = ms, waveform = ByteArray(bars) { (it * 8).toByte() }
    )

    /** Position du palier dans le message codé. */
    private val bucketAt = 2 + 16 + 8 + 4 + 32 + 4 + 32

    @Test fun `un vocal se code et se décode`() {
        val v = voice()
        val bytes = AppMessage.encode(v)
        assertEquals(139, bytes.size)
        val d = AppMessage.decode(bytes) as AppMessage.Voice
        assertArrayEquals(v.id, d.id)
        assertEquals(v.sentAt, d.sentAt)
        assertEquals(3600L, d.ttlSeconds)
        assertArrayEquals(v.secret, d.secret)
        assertEquals(20_456L, d.epoch)
        assertArrayEquals(v.key, d.key)
        assertEquals(AppMessage.Photo.BUCKET_256K, d.bucket)
        assertEquals(180_000, d.length)
        assertEquals(60_000, d.durationMs)
        assertArrayEquals(v.waveform, d.waveform)
    }

    @Test fun `palier, longueur ou durée hors bornes refusés au décodage`() {
        val ok = AppMessage.encode(voice())
        assertNull(AppMessage.decode(ok.copyOf().also { it[bucketAt] = 2 }))
        // Longueur supérieure à la capacité du palier de 256 Kio.
        assertNull(AppMessage.decode(AppMessage.encode(voice(length = 256 * 1024 + 1)).copyOf().also { it[bucketAt] = 0 }))
        assertNull(AppMessage.decode(AppMessage.encode(voice(ms = 0))))
        assertNull(AppMessage.decode(AppMessage.encode(voice(ms = AppMessage.Voice.MAX_MS + 1))))
        assertNull(AppMessage.decode(ok.copyOf(ok.size - 1)))
    }

    @Test fun `une forme d onde de mauvaise taille est refusée au codage`() {
        assertTrue(runCatching { AppMessage.encode(voice(bars = 31)) }.isFailure)
    }
}
