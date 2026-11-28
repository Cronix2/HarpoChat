// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64

/**
 * Ajout d'un contact, avec consentement explicite (spec §9).
 *
 * 1. **A montre une invitation** (QR en personne, ou texte envoyé par une autre messagerie) :
 *    un secret S de 32 octets et une date d'expiration. Rien d'autre : ni nom, ni adresse.
 * 2. **B l'importe et envoie une demande** dans la boîte « demande », dérivée de S :
 *    sa clé X25519 éphémère, un aléa kB, sa clé d'identité Olm, une clé Olm à usage unique et son
 *    nom, chiffrés avec une clé dérivée de S.
 * 3. **A voit la demande et le code de contrôle**, le compare avec celui de B, puis accepte
 *    (ou ignore). Sans acceptation, B ne reçoit rien : ni clé, ni boîte permanente.
 * 4. **A répond** dans la boîte « réponse », dérivée de S et de kB : sa clé X25519 éphémère,
 *    sa clé d'identité Olm, le premier message Olm (pré-clé) de la session qu'il vient d'ouvrir
 *    vers B, et son nom. Chacun calcule alors le même secret X25519, d'où découlent les deux boîtes
 *    permanentes (une par sens), les deux clés d'enveloppe et l'identifiant du fil.
 *
 * Les clés Olm sont liées à l'échange : celles de B entrent dans le code de contrôle, et les deux
 * clés d'identité entrent dans la racine. Une clé substituée en chemin donne d'autres boîtes :
 * l'appairage échoue au lieu de laisser passer un intermédiaire.
 *
 * Une personne qui aurait photographié le QR peut lire la demande, mais pas calculer le secret
 * X25519. Si elle envoie sa propre demande, son code de contrôle diffère de celui de B :
 * la comparaison à voix haute la démasque.
 */
object Pairing {
    private val SALT = "calc-pair-v1".toByteArray()
    /** Version de l'invitation (le texte partagé). */
    private const val VERSION: Byte = 1
    /** Version de la demande et de l'acceptation : 2 depuis l'arrivée d'Olm. */
    private const val MSG_VERSION: Byte = 2
    const val KEY_BYTES = 32

    /** Invitation montrée en personne (QR) : courte, pour qu'une photo du QR ne serve pas plus tard. */
    const val QR_TTL_MS = 15 * 60 * 1000L
    /** Invitation envoyée par une autre messagerie : le temps que le contact l'ouvre. */
    const val REMOTE_TTL_MS = 48 * 60 * 60 * 1000L
    const val MAX_NAME_BYTES = 64

    class Invite(val secret: ByteArray, val expiresAt: Long) {
        val id: String get() = inviteId(secret)
        fun isExpired(now: Long = System.currentTimeMillis()) = now >= expiresAt
    }

    fun newInvite(ttlMs: Long, now: Long = System.currentTimeMillis()) =
        Invite(Crypto.random(32), (now + ttlMs) / 1000 * 1000)

    /** Texte de l'invitation : 51 caractères base64url, sans rien qui désigne l'application. */
    fun encode(inv: Invite): String {
        val b = ByteBuffer.allocate(1 + 32 + 4)
        b.put(VERSION).put(inv.secret).putInt((inv.expiresAt / 1000).toInt())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b.array())
    }

    fun decode(text: String): Invite? {
        val raw = runCatching { Base64.getUrlDecoder().decode(text.trim()) }.getOrNull() ?: return null
        if (raw.size != 37 || raw[0] != VERSION) return null
        val b = ByteBuffer.wrap(raw, 1, 36)
        val secret = ByteArray(32).also { b.get(it) }
        val exp = (b.int.toLong() and 0xffffffffL) * 1000
        return Invite(secret, exp)
    }

    fun inviteId(s: ByteArray) = Crypto.hkdf(s, SALT, "invite-id", 16).hex()
    fun requestBox(s: ByteArray) = Crypto.hkdf(s, SALT, "request-box")
    private fun requestKey(s: ByteArray) = Crypto.hkdf(s, SALT, "request-key")
    fun responseBox(s: ByteArray, kB: ByteArray) = Crypto.hkdf(s + kB, SALT, "response-box")
    private fun responseKey(s: ByteArray, kB: ByteArray) = Crypto.hkdf(s + kB, SALT, "response-key")

    // ------------------------------------------------------------ messages

    /**
     * Demande de B. [identityKey] et [oneTimeKey] : clés Curve25519 de son compte Olm, avec
     * lesquelles A ouvrira la session.
     */
    class Request(val ePub: ByteArray, val kB: ByteArray, val identityKey: ByteArray, val oneTimeKey: ByteArray, val name: String)

    /**
     * Acceptation de A. [identityKey] : sa clé d'identité Olm. [hello] : corps du premier message
     * Olm (pré-clé) de la session ouverte par A, à partir duquel B crée la sienne.
     */
    class Accept(val ePub: ByteArray, val identityKey: ByteArray, val hello: ByteArray, val name: String)

    fun sealRequest(s: ByteArray, r: Request): ByteArray =
        Crypto.seal(
            requestKey(s),
            Crypto.pad(MSG_VERSION + r.ePub + r.kB + r.identityKey + r.oneTimeKey + nameBytes(r.name)),
            AAD_REQ
        )

    fun openRequest(s: ByteArray, blob: ByteArray): Request? {
        val p = Crypto.open(requestKey(s), blob, AAD_REQ)?.let(Crypto::unpad) ?: return null
        if (p.size < 1 + 4 * KEY_BYTES || p[0] != MSG_VERSION) return null
        val k = { i: Int -> p.copyOfRange(1 + i * KEY_BYTES, 1 + (i + 1) * KEY_BYTES) }
        val nameAt = 1 + 4 * KEY_BYTES
        return Request(k(0), k(1), k(2), k(3), String(p, nameAt, p.size - nameAt, Charsets.UTF_8))
    }

    fun sealAccept(s: ByteArray, kB: ByteArray, a: Accept): ByteArray {
        require(a.hello.size in 1..0xffff)
        val len = byteArrayOf((a.hello.size shr 8).toByte(), a.hello.size.toByte())
        return Crypto.seal(
            responseKey(s, kB),
            Crypto.pad(MSG_VERSION + a.ePub + a.identityKey + len + a.hello + nameBytes(a.name)),
            AAD_ACC
        )
    }

    fun openAccept(s: ByteArray, kB: ByteArray, blob: ByteArray): Accept? {
        val p = Crypto.open(responseKey(s, kB), blob, AAD_ACC)?.let(Crypto::unpad) ?: return null
        val head = 1 + 2 * KEY_BYTES + 2
        if (p.size < head || p[0] != MSG_VERSION) return null
        val len = ((p[head - 2].toInt() and 0xff) shl 8) or (p[head - 1].toInt() and 0xff)
        if (len == 0 || p.size < head + len) return null
        return Accept(
            p.copyOfRange(1, 1 + KEY_BYTES),
            p.copyOfRange(1 + KEY_BYTES, 1 + 2 * KEY_BYTES),
            p.copyOfRange(head, head + len),
            String(p, head + len, p.size - head - len, Charsets.UTF_8)
        )
    }

    /** Identifiant local d'une demande reçue (déduplication). */
    fun requestId(s: ByteArray, r: Request) = Crypto.sha256(s, r.ePub, r.kB).copyOfRange(0, 16).hex()

    /**
     * Code de contrôle à comparer à voix haute : 6 chiffres, liés à S et à toute la demande de B
     * (clé éphémère, aléa et clés Olm). Une demande modifiée en chemin donne un autre code.
     */
    fun sas(s: ByteArray, r: Request): String {
        val h = Crypto.hkdf(s + r.ePub + r.kB + r.identityKey + r.oneTimeKey, SALT, "sas-v2", 8)
        val n = ByteBuffer.wrap(h).long.let { if (it < 0) -it else it } % 1_000_000
        return "%06d".format(n).let { it.substring(0, 3) + " " + it.substring(3) }
    }

    // ------------------------------------------------------------ résultat

    /** Ce que chaque côté garde pour la conversation : boîtes et clés, une par sens. */
    class PairKeys(
        val threadId: String,
        val boxOut: ByteArray,
        val boxIn: ByteArray,
        val keyOut: ByteArray,
        val keyIn: ByteArray
    )

    /**
     * Secrets permanents de la paire. [inviter] : vrai pour A, qui a montré l'invitation.
     * Les deux côtés obtiennent les mêmes valeurs, croisées (la sortie de A est l'entrée de B).
     * [myIdentity] et [peerIdentity] : clés d'identité Olm, liées à la racine.
     */
    fun derive(
        s: ByteArray,
        myPrivate: ByteArray,
        myPublic: ByteArray,
        peerPublic: ByteArray,
        myIdentity: ByteArray,
        peerIdentity: ByteArray,
        inviter: Boolean
    ): PairKeys {
        val shared = Crypto.x25519(myPrivate, peerPublic)
        val (pubA, pubB) = if (inviter) myPublic to peerPublic else peerPublic to myPublic
        val (idA, idB) = if (inviter) myIdentity to peerIdentity else peerIdentity to myIdentity
        val root = Crypto.hkdf(shared + pubA + pubB + idA + idB, s, "root-v2")
        val a2bBox = Crypto.hkdf(root, SALT, "a2b-box")
        val b2aBox = Crypto.hkdf(root, SALT, "b2a-box")
        val a2bKey = Crypto.hkdf(root, SALT, "a2b-key")
        val b2aKey = Crypto.hkdf(root, SALT, "b2a-key")
        val thread = Crypto.hkdf(root, SALT, "thread", 16).hex()
        shared.fill(0); root.fill(0)
        return if (inviter) PairKeys(thread, a2bBox, b2aBox, a2bKey, b2aKey)
        else PairKeys(thread, b2aBox, a2bBox, b2aKey, a2bKey)
    }

    private val AAD_REQ = "calc-pair-request".toByteArray()
    private val AAD_ACC = "calc-pair-accept".toByteArray()

    private fun nameBytes(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        for (ch in name.trim()) {
            val b = ch.toString().toByteArray(Charsets.UTF_8)
            if (out.size() + b.size > MAX_NAME_BYTES) break
            out.write(b)
        }
        return out.toByteArray()
    }
}

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
fun String.unhex(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private operator fun Byte.plus(other: ByteArray): ByteArray = byteArrayOf(this) + other
