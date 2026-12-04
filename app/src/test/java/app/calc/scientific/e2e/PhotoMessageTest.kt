// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoMessageTest {

    private fun photo(bucket: Int = AppMessage.Photo.BUCKET_1M, length: Int = 340_000) = AppMessage.Photo(
        id = AppMessage.newId(), sentAt = 1_800_000_000_000, ttlSeconds = 3600,
        secret = Crypto.random(32), epoch = 20_456, key = Crypto.random(32),
        bucket = bucket, length = length, width = 1600, height = 1200
    )

    @Test fun `une photo se code et se décode`() {
        val p = photo()
        val bytes = AppMessage.encode(p)
        assertEquals(107, bytes.size)
        val d = AppMessage.decode(bytes) as AppMessage.Photo
        assertArrayEquals(p.id, d.id)
        assertEquals(p.sentAt, d.sentAt)
        assertEquals(3600L, d.ttlSeconds)
        assertArrayEquals(p.secret, d.secret)
        assertEquals(20_456L, d.epoch)
        assertArrayEquals(p.key, d.key)
        assertEquals(AppMessage.Photo.BUCKET_1M, d.bucket)
        assertEquals(340_000, d.length)
        assertEquals(1600, d.width)
        assertEquals(1200, d.height)
    }

    @Test fun `le palier de 4 Mio est refusé`() {
        val bytes = AppMessage.encode(photo())
        bytes[2 + 16 + 8 + 4 + 32 + 4 + 32] = 2
        assertNull(AppMessage.decode(bytes))
    }

    @Test fun `une taille hors de son palier est refusée`() {
        assertNull(AppMessage.decode(AppMessage.encode(photo(AppMessage.Photo.BUCKET_256K, 300_000))))
        assertNull(AppMessage.decode(AppMessage.encode(photo(length = 0))))
        assertTrue(AppMessage.decode(AppMessage.encode(photo(AppMessage.Photo.BUCKET_256K, 262_144))) is AppMessage.Photo)
    }

    @Test fun `le palier se choisit selon la taille`() {
        assertEquals(AppMessage.Photo.BUCKET_256K, AppMessage.Photo.bucketFor(262_144))
        assertEquals(AppMessage.Photo.BUCKET_1M, AppMessage.Photo.bucketFor(262_145))
        assertEquals(AppMessage.Photo.BUCKET_1M, AppMessage.Photo.bucketFor(1 shl 20))
        assertNull(AppMessage.Photo.bucketFor((1 shl 20) + 1))
    }

    @Test fun `une photo tient dans un message de groupe et de contact`() {
        assertTrue(AppMessage.encode(photo()).size <= Envelope.MAX_OLM_PLAIN)
    }
}
