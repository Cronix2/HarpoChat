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

    // ---------------------------------------------------------------- RECOG

    const val RECOG = 3
    const val LEAVE = 4
    /** Transfert du rôle d'administrateur, signé par l'administrateur sortant. */
    const val TRANSFER = 5
    const val RECOG_SLOTS = 64
    const val TAG_BYTES = 8
    private val RECOG_LABEL = "calc-grp-recog-v1".toByteArray()
    private val LEAVE_LABEL = "calc-grp-leave-v1".toByteArray()
    private val TRANSFER_LABEL = "calc-grp-transfer-v1".toByteArray()

    /**
     * Code de reconnaissance d'un contact dans le groupe [groupId]. Je publie celui de ma clé
     * d'envoi vers ce contact ; il le retrouve avec sa clé de réception (la même). Les deux sens
     * donnent des codes différents : un tiers ne peut pas rapprocher deux membres qui se connaissent.
     */
    fun recogTag(directionKey: ByteArray, groupId: ByteArray): ByteArray =
        Crypto.hmacSha256(Crypto.hkdf(directionKey, ByteArray(0), "calc-recog-v1"), groupId).copyOf(TAG_BYTES)

    /**
     * `rang ‖ 64 codes ‖ signature` : mes codes (les [RECOG_SLOTS] premiers), complétés par de
     * l'aléa et mélangés, pour que ni leur nombre ni leur ordre ne se voient.
     */
    fun recogContent(groupId: ByteArray, generation: Int, rank: Int, tags: List<ByteArray>, signingSeed: ByteArray): ByteArray {
        require(rank in 0..255 && tags.all { it.size == TAG_BYTES })
        val slots = (tags.take(RECOG_SLOTS) + List(maxOf(0, RECOG_SLOTS - tags.size)) { Crypto.random(TAG_BYTES) })
            .shuffled(Crypto.rng)
        val body = slots.fold(ByteArray(0)) { acc, t -> acc + t }
        val sig = Crypto.ed25519Sign(signingSeed, RECOG_LABEL + groupId + int(generation) + byteArrayOf(rank.toByte()) + body)
        return byteArrayOf(rank.toByte()) + body + sig
    }

    /** Rang et codes vérifiés, ou null : format faux, rang inconnu ou signature fausse. */
    fun openRecog(groupId: ByteArray, generation: Int, content: ByteArray, keyOf: (Int) -> ByteArray?): Pair<Int, List<ByteArray>>? {
        if (content.size != 1 + RECOG_SLOTS * TAG_BYTES + SIG) return null
        val rank = content[0].toInt() and 0xff
        val body = content.copyOfRange(1, 1 + RECOG_SLOTS * TAG_BYTES)
        val sig = content.copyOfRange(content.size - SIG, content.size)
        val pub = keyOf(rank) ?: return null
        if (!Crypto.ed25519Verify(pub, RECOG_LABEL + groupId + int(generation) + byteArrayOf(rank.toByte()) + body, sig)) return null
        return rank to List(RECOG_SLOTS) { body.copyOfRange(it * TAG_BYTES, (it + 1) * TAG_BYTES) }
    }

    // ---------------------------------------------------------------- LEAVE

    /** Départ volontaire : `rang ‖ signature`. */
    fun leaveContent(groupId: ByteArray, generation: Int, rank: Int, signingSeed: ByteArray): ByteArray {
        require(rank in 0..255)
        val r = byteArrayOf(rank.toByte())
        return r + Crypto.ed25519Sign(signingSeed, LEAVE_LABEL + groupId + int(generation) + r)
    }

    /** Rang du membre qui part, ou null si la signature n'est pas la sienne. */
    fun openLeave(groupId: ByteArray, generation: Int, content: ByteArray, keyOf: (Int) -> ByteArray?): Int? {
        if (content.size != 1 + SIG) return null
        val r = content.copyOfRange(0, 1)
        val rank = r[0].toInt() and 0xff
        val pub = keyOf(rank) ?: return null
        return if (Crypto.ed25519Verify(pub, LEAVE_LABEL + groupId + int(generation) + r, content.copyOfRange(1, content.size))) rank else null
    }

    // ---------------------------------------------------------------- TRANSFER

    /** Transfert : `rang sortant ‖ nouveau rang ‖ signature` de l'administrateur sortant, liée à la génération. */
    fun transferContent(groupId: ByteArray, generation: Int, signerRank: Int, newRank: Int, signingSeed: ByteArray): ByteArray {
        require(signerRank in 0..255 && newRank in 0..255 && signerRank != newRank)
        val head = byteArrayOf(signerRank.toByte(), newRank.toByte())
        return head + Crypto.ed25519Sign(signingSeed, TRANSFER_LABEL + groupId + int(generation) + head)
    }

    /** (rang sortant, nouveau rang), ou null si la signature n'est pas celle du rang sortant. */
    fun openTransfer(groupId: ByteArray, generation: Int, content: ByteArray, keyOf: (Int) -> ByteArray?): Pair<Int, Int>? {
        if (content.size != 2 + SIG) return null
        val head = content.copyOfRange(0, 2)
        val signer = head[0].toInt() and 0xff
        val newRank = head[1].toInt() and 0xff
        if (signer == newRank) return null
        val pub = keyOf(signer) ?: return null
        return if (Crypto.ed25519Verify(pub, TRANSFER_LABEL + groupId + int(generation) + head, content.copyOfRange(2, content.size))) signer to newRank else null
    }

    private fun int(v: Int): ByteArray = ByteBuffer.allocate(4).putInt(v).array()

    // ---------------------------------------------------------------- MSG

    fun msgContent(rank: Int, megolm: ByteArray): ByteArray {
        require(rank in 0..255)
        return byteArrayOf(rank.toByte()) + megolm
    }

    fun openMsg(content: ByteArray): Pair<Int, ByteArray>? =
        if (content.size < 2) null else (content[0].toInt() and 0xff) to content.copyOfRange(1, content.size)
}
