// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import java.nio.ByteBuffer

/**
 * Blobs de la boîte partagée d'un groupe (note 2026-11-29-groups-design.md).
 *
 * ```text
 * blob    = AES-256-GCM(clé d'enveloppe de G, bourrage(sorte (1 o) ‖ contenu), aad "calc-grp-v1")
 * SESSION = rang (1) ‖ longueur (2) ‖ clé de session Megolm ‖ signature Ed25519 (64)
 * MSG     = rang (1) ‖ message Megolm
 * ```
 *
 * L'enveloppe cache le contenu et la taille aux nœuds ; elle ne prouve que l'appartenance au
 * groupe. L'auteur est prouvé par la signature de sa clé de session (rang inscrit dans la liste
 * reçue de l'administrateur), puis par la signature Megolm de chaque message.
 */
object GroupEnvelope {
    const val SESSION = 1
    const val MSG = 2

    private val AAD = "calc-grp-v1".toByteArray()
    private val SESSION_LABEL = "calc-grp-sess-v1".toByteArray()
    private const val SIG = 64

    /** Surcoût de Megolm pour [n] octets de clair (mesure du noyau : 82 + bourrage AES-CBC d'au moins 1 o). */
    fun megolmLen(n: Int): Int = 82 + 16 * ((n + 1 + 15) / 16)

    /**
     * Plus long texte (octets UTF-8) qu'un message de groupe porte : ce qui tient dans un blob de
     * 1 400 o une fois chiffré par Megolm, sans dépasser la limite d'un [AppMessage.Text] (même
     * format de texte que pour un contact).
     */
    val MAX_TEXT_BYTES: Int = run {
        val header = AppMessage.encode(AppMessage.Text(ByteArray(AppMessage.ID_BYTES), 0, 0, "")).size
        var n = 0
        while (2 + megolmLen(header + n + 1) <= Crypto.MAX_PLAIN) n++
        minOf(n, AppMessage.MAX_TEXT_BYTES)
    }

    class Keys(val box: ByteArray, val envelope: ByteArray)

    /** Boîte partagée et clé d'enveloppe de la génération de secret [secret]. */
    fun keys(groupId: ByteArray, secret: ByteArray): Keys =
        Keys(Crypto.hkdf(secret, groupId, "calc-grp-box-v1"), Crypto.hkdf(secret, groupId, "calc-grp-env-v1"))

    /** Jeton d'abonné (E25) : stable pour un membre et une boîte, sans lien d'une boîte à l'autre. */
    fun subscriberToken(signingSeed: ByteArray, box: ByteArray): ByteArray =
        Crypto.hkdf(signingSeed, box, "calc-grp-sub-v1", 16)

    fun seal(envKey: ByteArray, kind: Int, content: ByteArray): ByteArray {
        require(kind in 1..255)
        return Crypto.seal(envKey, Crypto.pad(byteArrayOf(kind.toByte()) + content), AAD)
    }

    fun open(envKey: ByteArray, blob: ByteArray): Pair<Int, ByteArray>? {
        val p = Crypto.open(envKey, blob, AAD)?.let(Crypto::unpad) ?: return null
        if (p.isEmpty()) return null
        return (p[0].toInt() and 0xff) to p.copyOfRange(1, p.size)
    }

    // ---------------------------------------------------------------- SESSION

    class SessionRecord(val rank: Int, val sessionKey: ByteArray)

    private fun signed(groupId: ByteArray, generation: Int, rank: Int, sessionKey: ByteArray): ByteArray =
        ByteBuffer.allocate(SESSION_LABEL.size + groupId.size + 4 + 1 + sessionKey.size)
            .put(SESSION_LABEL).put(groupId).putInt(generation).put(rank.toByte()).put(sessionKey).array()

    fun sessionContent(groupId: ByteArray, generation: Int, rank: Int, sessionKey: ByteArray, signingSeed: ByteArray): ByteArray {
        require(rank in 0..255 && sessionKey.size <= 0xffff)
        val sig = Crypto.ed25519Sign(signingSeed, signed(groupId, generation, rank, sessionKey))
        return ByteBuffer.allocate(1 + 2 + sessionKey.size + SIG)
            .put(rank.toByte()).putShort(sessionKey.size.toShort()).put(sessionKey).put(sig).array()
    }

    /** Clé de session vérifiée, ou null : format faux, rang inconnu ([keyOf] rend null) ou signature fausse. */
    fun openSession(groupId: ByteArray, generation: Int, content: ByteArray, keyOf: (Int) -> ByteArray?): SessionRecord? = runCatching {
        val buf = ByteBuffer.wrap(content)
        val rank = buf.get().toInt() and 0xff
        val len = buf.short.toInt() and 0xffff
        if (buf.remaining() != len + SIG) return null
        val key = ByteArray(len).also { buf.get(it) }
        val sig = ByteArray(SIG).also { buf.get(it) }
        val pub = keyOf(rank) ?: return null
        if (!Crypto.ed25519Verify(pub, signed(groupId, generation, rank, key), sig)) return null
        SessionRecord(rank, key)
    }.getOrNull()

    // ---------------------------------------------------------------- MSG

    fun msgContent(rank: Int, megolm: ByteArray): ByteArray {
        require(rank in 0..255)
        return byteArrayOf(rank.toByte()) + megolm
    }

    fun openMsg(content: ByteArray): Pair<Int, ByteArray>? =
        if (content.size < 2) null else (content[0].toInt() and 0xff) to content.copyOfRange(1, content.size)
}
