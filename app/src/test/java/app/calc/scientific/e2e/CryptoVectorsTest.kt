// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Vecteurs déterministes des formats de chiffrement de l'app, pour leur reprise dans le noyau Rust
 * (corekit v0.6.0, décision du porteur du projet, 2026-12-06).
 *
 * Chaque vecteur est recalculé ici à partir de la description du format (sel, info HKDF, données
 * associées, ordre des champs), avec un nonce fixé, puis le code de production doit l'ouvrir ou le
 * reproduire. Le fichier `crypto-vectors.json` est écrit dans `app/build/` et comparé au fichier de
 * référence des ressources de test : toute dérive d'un format fait échouer ce test.
 */
class CryptoVectorsTest {
    private fun seq(start: Int, n: Int = 32) = ByteArray(n) { (start + it).toByte() }
    private val nonce = seq(0xA0, 12)
    private val salt = "calc-pair-v1".toByteArray()

    /** AES-256-GCM avec un nonce donné : nonce ‖ chiffré ‖ étiquette, comme `Crypto.seal`. */
    private fun sealWith(key: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(aad)
        return nonce + c.doFinal(plain)
    }

    @Test fun vecteurs() {
        val v = JSONObject()
        fun put(k: String, b: ByteArray) { v.put(k, b.hex()) }

        // ---- Entrées fixes.
        val s = seq(0x01); val kB = seq(0x21)
        val aPriv = seq(0x41); val bPriv = seq(0x61)
        val aPub = org.bouncycastle.crypto.params.X25519PrivateKeyParameters(aPriv, 0).generatePublicKey().encoded
        val bPub = org.bouncycastle.crypto.params.X25519PrivateKeyParameters(bPriv, 0).generatePublicKey().encoded
        val idA = seq(0x81); val idB = seq(0xA1); val otkB = seq(0xC1)
        val nameA = "Héron calme"; val nameB = "Loutre agile"
        val hello = seq(0x10, 40)
        listOf("secret_s" to s, "kB" to kB, "a_ephemeral_private" to aPriv, "a_ephemeral_public" to aPub,
            "b_ephemeral_private" to bPriv, "b_ephemeral_public" to bPub, "a_identity" to idA, "b_identity" to idB,
            "b_one_time_key" to otkB, "olm_hello" to hello, "nonce" to nonce).forEach { (k, b) -> put("in_$k", b) }
        v.put("in_name_a", nameA); v.put("in_name_b", nameB)

        // ---- Bourrage : longueur (2 o, gros-boutiste) ‖ données ‖ zéros, au palier de blob suivant.
        for (n in listOf(0, 1, 226, 227, 1370)) {
            val padded = Crypto.pad(ByteArray(n) { 0x55 })
            v.put("pad_len_$n", padded.size)
            assertEquals(n, Crypto.unpad(padded)!!.size)
        }
        assertEquals(1370, Crypto.MAX_PLAIN)

        // ---- Appairage (spec §9).
        val inviteId = Crypto.hkdf(s, salt, "invite-id", 16)
        assertEquals(inviteId.hex(), Pairing.inviteId(s)); put("pair_invite_id", inviteId)
        put("pair_request_box", Crypto.hkdf(s, salt, "request-box").also { assertArrayEquals(it, Pairing.requestBox(s)) })
        put("pair_response_box", Crypto.hkdf(s + kB, salt, "response-box").also { assertArrayEquals(it, Pairing.responseBox(s, kB)) })

        val reqKey = Crypto.hkdf(s, salt, "request-key"); put("pair_request_key", reqKey)
        val nameBBytes = nameB.toByteArray(Charsets.UTF_8)
        val reqPlain = Crypto.pad(byteArrayOf(2) + bPub + kB + idB + otkB + nameBBytes)
        val reqBlob = sealWith(reqKey, reqPlain, "calc-pair-request".toByteArray()); put("pair_request_blob", reqBlob)
        val req = Pairing.openRequest(s, reqBlob)
        assertNotNull("le code de production doit ouvrir la demande", req)
        assertEquals(nameB, req!!.name); assertArrayEquals(otkB, req.oneTimeKey)
        v.put("pair_sas", Pairing.sas(s, req))
        put("pair_sas_hkdf8", Crypto.hkdf(s + bPub + kB + idB + otkB, salt, "sas-v2", 8))

        val accKey = Crypto.hkdf(s + kB, salt, "response-key"); put("pair_response_key", accKey)
        val accPlain = Crypto.pad(byteArrayOf(2) + aPub + idA + byteArrayOf(0, hello.size.toByte()) + hello + nameA.toByteArray(Charsets.UTF_8))
        val accBlob = sealWith(accKey, accPlain, "calc-pair-accept".toByteArray()); put("pair_accept_blob", accBlob)
        val acc = Pairing.openAccept(s, kB, accBlob)
        assertNotNull("le code de production doit ouvrir l'acceptation", acc)
        assertEquals(nameA, acc!!.name); assertArrayEquals(hello, acc.hello)

        // ---- Secrets permanents de la paire (A = celui qui montre l'invitation).
        val shared = Crypto.x25519(aPriv, bPub); put("pair_x25519_shared", shared)
        val root = Crypto.hkdf(shared + aPub + bPub + idA + idB, s, "root-v2"); put("pair_root", root)
        val a = Pairing.derive(s, aPriv, aPub, bPub, idA, idB, inviter = true)
        val b = Pairing.derive(s, bPriv, bPub, aPub, idB, idA, inviter = false)
        assertArrayEquals(Crypto.hkdf(root, salt, "a2b-box"), a.boxOut)
        assertArrayEquals(Crypto.hkdf(root, salt, "b2a-box"), a.boxIn)
        assertArrayEquals(Crypto.hkdf(root, salt, "a2b-key"), a.keyOut)
        assertArrayEquals(Crypto.hkdf(root, salt, "b2a-key"), a.keyIn)
        assertEquals(Crypto.hkdf(root, salt, "thread", 16).hex(), a.threadId)
        assertArrayEquals(a.keyOut, b.keyIn); assertEquals(a.threadId, b.threadId)
        put("pair_a2b_box", a.boxOut); put("pair_b2a_box", a.boxIn); put("pair_a2b_key", a.keyOut); put("pair_b2a_key", a.keyIn)
        v.put("pair_thread_id", a.threadId)

        // ---- Enveloppe d'un contact : AES-GCM(clé de sens, bourrage(type Olm ‖ corps), aad "calc-msg-v2").
        val olmBody = seq(0x30, 100)
        val envBlob = sealWith(a.keyOut, Crypto.pad(byteArrayOf(1) + olmBody), "calc-msg-v2".toByteArray())
        put("contact_olm_body", olmBody); put("contact_envelope_blob", envBlob)
        val opened = Envelope.open(b.keyIn, envBlob)!!
        assertEquals(1, opened.first); assertArrayEquals(olmBody, opened.second)

        // ---- Groupe.
        val gid = seq(0xD0, 16); val gSecret = seq(0xE0)
        val keys = GroupEnvelope.keys(gid, gSecret)
        assertArrayEquals(Crypto.hkdf(gSecret, gid, "calc-grp-box-v1"), keys.box)
        assertArrayEquals(Crypto.hkdf(gSecret, gid, "calc-grp-env-v1"), keys.envelope)
        put("group_id", gid); put("group_secret", gSecret); put("group_box", keys.box); put("group_envelope_key", keys.envelope)
        val gContent = seq(0x70, 60)
        val gBlob = sealWith(keys.envelope, Crypto.pad(byteArrayOf(GroupEnvelope.MSG.toByte()) + gContent), "calc-grp-v1".toByteArray())
        put("group_content", gContent); put("group_blob", gBlob)
        val gOpened = GroupEnvelope.open(keys.envelope, gBlob)!!
        assertEquals(GroupEnvelope.MSG, gOpened.first); assertArrayEquals(gContent, gOpened.second)

        val seed = seq(0x05)
        put("group_signing_seed", seed); put("group_signing_public", Crypto.ed25519Public(seed))
        val sessionKey = seq(0x90, 50)
        val session = GroupEnvelope.sessionContent(gid, 7, 3, sessionKey, seed)
        put("group_session_key", sessionKey); put("group_session_content_gen7_rank3", session)
        val signed = "calc-grp-sess-v1".toByteArray() + gid + ByteBuffer.allocate(4).putInt(7).array() + byteArrayOf(3) + sessionKey
        assertArrayEquals(Crypto.ed25519Sign(seed, signed), session.copyOfRange(session.size - 64, session.size))
        put("group_subscriber_token", GroupEnvelope.subscriberToken(seed, keys.box).also { assertArrayEquals(Crypto.hkdf(seed, keys.box, "calc-grp-sub-v1", 16), it) })
        put("group_recog_tag", GroupEnvelope.recogTag(a.keyOut, gid).also {
            assertArrayEquals(Crypto.hmacSha256(Crypto.hkdf(a.keyOut, ByteArray(0), "calc-recog-v1"), gid).copyOf(8), it)
        })
        put("group_leave_gen7_rank3", GroupEnvelope.leaveContent(gid, 7, 3, seed))
        put("group_transfer_gen7_0_to_3", GroupEnvelope.transferContent(gid, 7, 0, 3, seed))

        // ---- Fichier de vecteurs : écrit, puis comparé à la référence.
        val text = v.toString(2)
        File("build").mkdirs()
        File("build/crypto-vectors.json").writeText(text)
        val ref = javaClass.getResource("/crypto-vectors.json")?.readText()
        if (ref != null) {
            val r = JSONObject(ref)
            for (k in r.keys()) assertEquals("vecteur $k", r.get(k).toString(), v.get(k).toString())
        }
    }
}
