// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import java.nio.ByteBuffer

/**
 * Messages échangés entre deux contacts, avant chiffrement de bout en bout.
 * Format binaire compact : version ‖ type ‖ champs. Tout tient dans un blob de 1 400 o.
 */
sealed class AppMessage {
    /** Texte. [ttlSeconds] : durée de vie demandée par l'expéditeur (0 = conservé). */
    class Text(val id: ByteArray, val sentAt: Long, val ttlSeconds: Long, val body: String) : AppMessage()

    /** Accusé de réception des messages [ids] : l'expéditeur les marque « remis ». */
    class Receipt(val ids: List<ByteArray>) : AppMessage()

    companion object {
        private const val VERSION: Byte = 1
        private const val TEXT: Byte = 1
        private const val RECEIPT: Byte = 2
        const val ID_BYTES = 16
        private const val TEXT_HEADER = 2 + ID_BYTES + 8 + 4

        /**
         * Plus long texte (en octets UTF-8) qu'un message peut porter, une fois chiffré par Olm
         * puis mis sous enveloppe ([Envelope.MAX_OLM_PLAIN]).
         */
        val MAX_TEXT_BYTES = Envelope.MAX_OLM_PLAIN - TEXT_HEADER

        fun newId(): ByteArray = Crypto.random(ID_BYTES)

        fun encode(m: AppMessage): ByteArray = when (m) {
            is Text -> {
                val body = m.body.toByteArray(Charsets.UTF_8)
                require(body.size <= MAX_TEXT_BYTES) { "message trop long" }
                ByteBuffer.allocate(TEXT_HEADER + body.size)
                    .put(VERSION).put(TEXT).put(m.id).putLong(m.sentAt).putInt(m.ttlSeconds.toInt()).put(body).array()
            }
            is Receipt -> {
                val ids = m.ids.take(50)
                ByteBuffer.allocate(3 + ids.size * ID_BYTES).put(VERSION).put(RECEIPT).put(ids.size.toByte())
                    .apply { ids.forEach { put(it) } }.array()
            }
        }

        fun decode(b: ByteArray): AppMessage? = runCatching {
            val buf = ByteBuffer.wrap(b)
            if (buf.get() != VERSION) return null
            when (buf.get()) {
                TEXT -> {
                    val id = ByteArray(ID_BYTES).also { buf.get(it) }
                    val sentAt = buf.long
                    val ttl = buf.int.toLong() and 0xffffffffL
                    val body = ByteArray(buf.remaining()).also { buf.get(it) }
                    Text(id, sentAt, ttl, String(body, Charsets.UTF_8))
                }
                RECEIPT -> {
                    val n = buf.get().toInt() and 0xff
                    Receipt(List(n) { ByteArray(ID_BYTES).also { buf.get(it) } })
                }
                else -> null
            }
        }.getOrNull()
    }
}

/**
 * Enveloppe d'un message Olm entre deux contacts : type Olm (1 o) ‖ corps, bourré à une taille
 * fixe puis scellé (AES-256-GCM) avec la clé du sens d'envoi, issue de l'appairage.
 *
 * Olm assure le secret de bout en bout et la confidentialité persistante. L'enveloppe ajoute deux
 * choses : le nœud qui stocke le blob ne voit qu'une taille fixe, et il ne voit pas la clé
 * d'identité qu'un message Olm pré-clé porte en clair (elle permettrait de relier entre elles les
 * conversations d'un même appareil).
 */
object Envelope {
    private val AAD = "calc-msg-v2".toByteArray()

    /**
     * Surcoût d'Olm au pire : 154 o pour un message pré-clé (mesure du noyau), 16 o de bourrage
     * AES-CBC, et une marge pour la croissance des compteurs (entiers à longueur variable).
     */
    const val OLM_OVERHEAD = 180

    /** Plus grand texte clair qu'Olm peut chiffrer pour que le blob tienne en 1 400 o. */
    val MAX_OLM_PLAIN = Crypto.MAX_PLAIN - 1 - OLM_OVERHEAD

    fun seal(keyOut: ByteArray, msgType: Int, body: ByteArray): ByteArray {
        require(msgType in 0..255)
        return Crypto.seal(keyOut, Crypto.pad(byteArrayOf(msgType.toByte()) + body), AAD)
    }

    /** Type Olm et corps, ou null si le blob n'est pas une enveloppe valide pour cette clé. */
    fun open(keyIn: ByteArray, blob: ByteArray): Pair<Int, ByteArray>? {
        val p = Crypto.open(keyIn, blob, AAD)?.let(Crypto::unpad) ?: return null
        if (p.size < 2) return null
        return (p[0].toInt() and 0xff) to p.copyOfRange(1, p.size)
    }
}

/**
 * Ancien chiffrement des contacts appairés avant l'arrivée d'Olm : AES-256-GCM avec une clé par
 * sens, sans confidentialité persistante. Gardé seulement pour ces contacts-là ; un nouvel
 * appairage utilise toujours Olm.
 */
class PairCipher(private val keyOut: ByteArray, private val keyIn: ByteArray) {
    fun seal(m: AppMessage): ByteArray = Crypto.seal(keyOut, Crypto.pad(AppMessage.encode(m)), AAD)
    fun open(blob: ByteArray): AppMessage? =
        Crypto.open(keyIn, blob, AAD)?.let(Crypto::unpad)?.let(AppMessage::decode)

    private companion object {
        val AAD = "calc-msg-v1".toByteArray()
    }
}
