// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupCryptoTest {

    @Test fun signature_verifiee_et_falsification_refusee() {
        val seed = Crypto.random(32)
        val pub = Crypto.ed25519Public(seed)
        val msg = "liste des membres".toByteArray()
        val sig = Crypto.ed25519Sign(seed, msg)
        assertEquals(64, sig.size)
        assertTrue(Crypto.ed25519Verify(pub, msg, sig))
        val altered = msg.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(Crypto.ed25519Verify(pub, altered, sig))
        assertFalse(Crypto.ed25519Verify(Crypto.ed25519Public(Crypto.random(32)), msg, sig))
        assertFalse(Crypto.ed25519Verify(pub, msg, sig.copyOf(63)))
        assertFalse(Crypto.ed25519Verify(ByteArray(5), msg, sig))
    }

    @Test fun hmac_vecteur_rfc4231() {
        val mac = Crypto.hmacSha256("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray())
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", mac.hex())
    }
}
