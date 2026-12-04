// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {

    /** Clés Olm factices (32 o) : le compte Olm lui-même est testé sur appareil (OlmOnDeviceTest). */
    private val idA = Crypto.random(32)
    private val idB = Crypto.random(32)
    private val otkB = Crypto.random(32)
    private val hello = Crypto.random(170)

    /**
     * Déroule l'appairage complet, comme le feraient A et B. [tamper] modifie l'acceptation en
     * chemin, comme le ferait un intermédiaire qui connaît S (QR photographié) et a lu kB.
     */
    private fun pair(tamper: (Pairing.Accept) -> Pairing.Accept = { it }): Triple<Pairing.PairKeys, Pairing.PairKeys, String> {
        // A crée et montre l'invitation.
        val invA = Pairing.newInvite(Pairing.QR_TTL_MS)
        // B l'importe et envoie sa demande.
        val invB = Pairing.decode(Pairing.encode(invA))!!
        val eB = Crypto.x25519KeyPair()
        val kB = Crypto.random(32)
        val mine = Pairing.Request(eB.public, kB, idB, otkB, "Bob")
        val reqBlob = Pairing.sealRequest(invB.secret, mine)
        val sasB = Pairing.sas(invB.secret, mine)
        // A ouvre la demande et voit le même code de contrôle.
        val req = Pairing.openRequest(invA.secret, reqBlob)!!
        assertEquals("Bob", req.name)
        assertArrayEquals(idB, req.identityKey)
        assertArrayEquals(otkB, req.oneTimeKey)
        assertEquals(sasB, Pairing.sas(invA.secret, req))
        // A accepte et répond.
        val eA = Crypto.x25519KeyPair()
        val keysA = Pairing.derive(invA.secret, eA.private, eA.public, req.ePub, idA, req.identityKey, inviter = true)
        val sent = tamper(Pairing.Accept(eA.public, idA, hello, "Alice"))
        val accBlob = Pairing.sealAccept(invA.secret, req.kB, sent)
        // B ouvre la réponse.
        val acc = Pairing.openAccept(invB.secret, kB, accBlob)!!
        assertEquals(sent.name, acc.name)
        assertArrayEquals(sent.hello, acc.hello)
        val keysB = Pairing.derive(invB.secret, eB.private, eB.public, acc.ePub, idB, acc.identityKey, inviter = false)
        return Triple(keysA, keysB, sasB)
    }

    @Test fun `les deux côtés obtiennent les mêmes secrets, croisés`() {
        val (a, b, _) = pair()
        assertEquals(a.threadId, b.threadId)
        assertArrayEquals(a.boxOut, b.boxIn)
        assertArrayEquals(a.boxIn, b.boxOut)
        assertArrayEquals(a.keyOut, b.keyIn)
        assertArrayEquals(a.keyIn, b.keyOut)
        assertFalse(a.boxOut.contentEquals(a.boxIn))
        assertFalse(a.keyOut.contentEquals(a.keyIn))
    }

    @Test fun `une clé d'identité substituée dans l'acceptation donne d'autres boîtes`() {
        val (a, b, _) = pair { Pairing.Accept(it.ePub, Crypto.random(32), Crypto.random(170), it.name) }
        assertFalse(a.boxOut.contentEquals(b.boxIn))
        assertFalse(a.keyOut.contentEquals(b.keyIn))
        assertNotEquals(a.threadId, b.threadId)
    }

    @Test fun `une enveloppe scellée par A s'ouvre chez B, pas avec la clé de l'autre sens`() {
        val (a, b, _) = pair()
        val body = Crypto.random(300)
        val blob = Envelope.seal(a.keyOut, 1, body)
        val (type, got) = Envelope.open(b.keyIn, blob)!!
        assertEquals(1, type)
        assertArrayEquals(body, got)
        assertNull(Envelope.open(a.keyIn, blob))
        // Une enveloppe n'est pas un message de l'ancien chiffrement, et inversement.
        assertNull(PairCipher(b.keyOut, b.keyIn).open(blob))
        val legacy = PairCipher(a.keyOut, a.keyIn).seal(AppMessage.Text(AppMessage.newId(), 0, 0, "x"))
        assertNull(Envelope.open(b.keyIn, legacy))
        assertEquals("x", (PairCipher(b.keyOut, b.keyIn).open(legacy) as AppMessage.Text).body)
    }

    @Test fun `une enveloppe modifiée est rejetée`() {
        val (a, b, _) = pair()
        val blob = Envelope.seal(a.keyOut, 0, Crypto.random(200))
        blob[blob.size / 2] = (blob[blob.size / 2].toInt() xor 1).toByte()
        assertNull(Envelope.open(b.keyIn, blob))
    }

    @Test fun `le plus long texte tient dans un blob une fois chiffré par Olm`() {
        val text = AppMessage.encode(AppMessage.Text(AppMessage.newId(), 1, 0, "a".repeat(AppMessage.MAX_TEXT_BYTES)))
        assertEquals(Envelope.MAX_OLM_PLAIN, text.size)
        // Pire cas d'Olm : texte + surcoût maximal.
        val blob = Envelope.seal(Crypto.random(32), 0, ByteArray(text.size + Envelope.OLM_OVERHEAD))
        assertEquals(1400, blob.size)
        assertTrue(AppMessage.MAX_TEXT_BYTES >= 1100)
    }

    @Test fun `un usurpateur qui a photographié le QR n'obtient pas le même code de contrôle`() {
        val inv = Pairing.newInvite(Pairing.QR_TTL_MS)
        val bob = Pairing.Request(Crypto.x25519KeyPair().public, Crypto.random(32), idB, otkB, "Bob")
        val eve = Pairing.Request(Crypto.x25519KeyPair().public, Crypto.random(32), Crypto.random(32), Crypto.random(32), "Bob")
        assertNotEquals(Pairing.sas(inv.secret, bob), Pairing.sas(inv.secret, eve))
        assertTrue(Regex("""\d{3} \d{3}""").matches(Pairing.sas(inv.secret, bob)))
        // Même en gardant la clé éphémère et l'aléa de B, changer ses clés Olm change le code.
        val swapped = Pairing.Request(bob.ePub, bob.kB, Crypto.random(32), bob.oneTimeKey, "Bob")
        assertNotEquals(Pairing.sas(inv.secret, bob), Pairing.sas(inv.secret, swapped))
    }

    @Test fun `demande et acceptation sans nom`() {
        val inv = Pairing.newInvite(Pairing.QR_TTL_MS)
        val kB = Crypto.random(32)
        val r = Pairing.openRequest(inv.secret, Pairing.sealRequest(inv.secret, Pairing.Request(Crypto.x25519KeyPair().public, kB, idB, otkB, "")))!!
        assertEquals("", r.name)
        val a = Pairing.openAccept(inv.secret, kB, Pairing.sealAccept(inv.secret, kB, Pairing.Accept(Crypto.x25519KeyPair().public, idA, hello, "")))!!
        assertEquals("", a.name)
    }

    @Test fun `une demande ne s'ouvre pas avec une autre invitation`() {
        val inv = Pairing.newInvite(Pairing.QR_TTL_MS)
        val other = Pairing.newInvite(Pairing.QR_TTL_MS)
        val blob = Pairing.sealRequest(inv.secret, Pairing.Request(Crypto.x25519KeyPair().public, Crypto.random(32), idB, otkB, "Bob"))
        assertNull(Pairing.openRequest(other.secret, blob))
        assertNotNull(Pairing.openRequest(inv.secret, blob))
    }

    @Test fun `l'invitation est courte, neutre et garde son expiration`() {
        val inv = Pairing.newInvite(Pairing.REMOTE_TTL_MS, now = 1_800_000_000_000)
        val text = Pairing.encode(inv)
        assertEquals(50, text.length)
        assertTrue(text.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        val back = Pairing.decode("  $text\n")!!
        assertArrayEquals(inv.secret, back.secret)
        assertEquals(inv.expiresAt, back.expiresAt)
        assertNull(Pairing.decode("bonjour"))
        assertNull(Pairing.decode(text.dropLast(2)))
    }

    @Test fun `un nom trop long est tronqué sans couper un caractère`() {
        val inv = Pairing.newInvite(Pairing.QR_TTL_MS)
        val long = "é".repeat(100)
        val r = Pairing.openRequest(inv.secret, Pairing.sealRequest(inv.secret, Pairing.Request(ByteArray(32) { 9 }, ByteArray(32), idB, otkB, long)))!!
        assertEquals("é".repeat(Pairing.MAX_NAME_BYTES / 2), r.name)
    }

    @Test fun `les blobs n'ont que quatre tailles possibles`() {
        val key = Crypto.random(32)
        val sizes = listOf(0, 1, 100, 226, 227, 500, 1000, Crypto.MAX_PLAIN).map { n ->
            Crypto.seal(key, Crypto.pad(ByteArray(n))).size
        }.toSet()
        assertTrue(Crypto.BLOB_SIZES.toSet().containsAll(sizes))
        assertEquals(1400, Crypto.seal(key, Crypto.pad(ByteArray(Crypto.MAX_PLAIN))).size)
        assertArrayEquals(ByteArray(300) { 7 }, Crypto.unpad(Crypto.pad(ByteArray(300) { 7 })))
    }

    @Test fun `accusé de réception et texte maximal se codent et se décodent`() {
        val ids = List(3) { AppMessage.newId() }
        val r = AppMessage.decode(AppMessage.encode(AppMessage.Receipt(ids))) as AppMessage.Receipt
        assertEquals(3, r.ids.size)
        assertArrayEquals(ids[2], r.ids[2])
        val body = "a".repeat(AppMessage.MAX_TEXT_BYTES)
        val t = AppMessage.decode(AppMessage.encode(AppMessage.Text(AppMessage.newId(), 1, 0, body))) as AppMessage.Text
        assertEquals(body, t.body)
        assertNull(AppMessage.decode(byteArrayOf(9, 9, 9)))
    }

    @Test fun `X25519 refuse une clé publique nulle`() {
        val e = Crypto.x25519KeyPair()
        assertTrue(runCatching { Crypto.x25519(e.private, ByteArray(32)) }.isFailure)
    }
}
