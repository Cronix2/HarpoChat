// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.random.Random

class WatchCodecTest {

    private fun box() = Random.nextBytes(32)

    @Test fun aller_retour_v2() {
        val token = Random.nextBytes(16)
        val list = listOf(Watch(box(), 42L), Watch(box(), 7L, shared = true, token = token))
        val back = WatchCodec.decode(WatchCodec.encode(list))
        assertEquals(2, back.size)
        assertArrayEquals(list[0].box, back[0].box)
        assertEquals(42L, back[0].sinceMs)
        assertFalse(back[0].shared)
        assertNull(back[0].token)
        assertTrue(back[1].shared)
        assertArrayEquals(token, back[1].token)
        assertEquals(7L, back[1].sinceMs)
    }

    @Test fun ancien_format_relu() {
        val b1 = box()
        val b2 = box()
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(2)
            d.write(b1); d.writeLong(1L)
            d.write(b2); d.writeLong(2L)
        }
        val back = WatchCodec.decode(out.toByteArray())
        assertEquals(2, back.size)
        assertArrayEquals(b2, back[1].box)
        assertEquals(2L, back[1].sinceMs)
        assertFalse(back[1].shared)
    }

    @Test fun octets_invalides_liste_vide() {
        assertTrue(WatchCodec.decode(byteArrayOf(1, 2, 3)).isEmpty())
        assertTrue(WatchCodec.decode(ByteArray(0)).isEmpty())
    }
}
