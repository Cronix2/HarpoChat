// SPDX-License-Identifier: MIT
package app.calc.scientific.e2e

import java.nio.ByteBuffer

/**
 * Messages échangés entre deux contacts, avant chiffrement de bout en bout.
 * Format binaire compact : version ‖ type ‖ champs. Tout tient dans un blob de 1 400 o.
 */
sealed class AppMessage {
    /**
     * Texte. [ttlSeconds] : durée de vie demandée par l'expéditeur (0 = conservé). [replyTo] :
     * identifiant du message cité par une réponse, ou null. Le corps peut porter une mise en forme
     * (balises, voir `TextFormat`), lue comme du texte par les versions antérieures.
     */
    class Text(val id: ByteArray, val sentAt: Long, val ttlSeconds: Long, val body: String, val replyTo: ByteArray? = null) : AppMessage()

    /** Accusé de réception des messages [ids] : l'expéditeur les marque « remis ». */
    class Receipt(val ids: List<ByteArray>) : AppMessage()

    /**
     * Accusé de lecture, optionnel et réciproque : envoyé seulement si l'utilisateur l'a activé, et
     * appliqué seulement s'il envoie lui-même les siens (note 2026-12-06-finitions-design.md).
     */
    class Read(val ids: List<ByteArray>) : AppMessage() {
        companion object { const val MAX_IDS = 50 }
    }

    // Contrôle des groupes (note 2026-11-29-groups-design.md), sur la session de contact avec l'administrateur.

    /** Invitation de l'administrateur à rejoindre le groupe [groupId]. */
    class GroupInvite(val groupId: ByteArray, val name: String, val memberCount: Int) : AppMessage()

    /** Réponse de l'invité qui accepte : sa clé de signature propre à ce groupe. */
    class GroupJoin(val groupId: ByteArray, val signingKey: ByteArray) : AppMessage()

    /** Réponse de l'invité qui refuse. */
    class GroupDecline(val groupId: ByteArray) : AppMessage()

    /** Réponse de l'administrateur à une acceptation arrivée quand le groupe était déjà plein. */
    class GroupFull(val groupId: ByteArray) : AppMessage()

    /** L'administrateur propose à ce membre de devenir administrateur (note 2026-12-06-transfert-admin-design.md). */
    class GroupTransferOffer(val groupId: ByteArray) : AppMessage()

    /** Réponse du membre à une offre de transfert : [accepted], sinon [reason]. */
    class GroupTransferAnswer(val groupId: ByteArray, val accepted: Boolean, val reason: Int) : AppMessage() {
        companion object {
            const val DECLINED = 0
            /** Le membre ne connaît pas tous les autres : il ne pourrait pas leur envoyer les générations. */
            const val NOT_CONTACT_OF_ALL = 1
        }
    }

    /** Nouvelle génération : secret [secret], liste complète des membres, nom et durée de vie. */
    class GroupGen(
        val groupId: ByteArray,
        val generation: Int,
        val secret: ByteArray,
        val ttlSeconds: Long,
        val name: String,
        val members: List<GroupMemberKey>,
        /** Rang de l'administrateur (0 sauf après un transfert du rôle). */
        val adminRank: Int = 0
    ) : AppMessage()

    /** L'administrateur m'a retiré du groupe. */
    class GroupRemoved(val groupId: ByteArray) : AppMessage()

    /** L'administrateur a dissous le groupe. */
    class GroupDissolved(val groupId: ByteArray) : AppMessage()

    /** L'auteur supprime chez tous ses messages [ids] (note 2026-12-04-suppression-captures-design.md). */
    class Delete(val ids: List<ByteArray>) : AppMessage() {
        companion object { const val MAX_IDS = 50 }
    }

    /** Tentative de capture ([SCREENSHOT]) ou d'enregistrement ([RECORDING]) de l'écran, signalée. */
    class Capture(val id: ByteArray, val sentAt: Long, val kind: Int) : AppMessage() {
        companion object {
            const val SCREENSHOT = 0
            const val RECORDING = 1
        }
    }

    /**
     * Photo (note 2026-12-04-envoi-photos-design.md) : ses morceaux attendent dans la boîte
     * éphémère dérivée de [secret] et [epoch], chiffrés avec [key]. [length] et les dimensions
     * servent à l'affichage avant téléchargement.
     */
    class Photo(
        val id: ByteArray,
        val sentAt: Long,
        val ttlSeconds: Long,
        val secret: ByteArray,
        val epoch: Long,
        val key: ByteArray,
        val bucket: Int,
        val length: Int,
        val width: Int,
        val height: Int,
        /** Masqué tant que le destinataire ne le touche pas (spoiler). */
        val spoiler: Boolean = false
    ) : AppMessage() {
        companion object {
            const val BUCKET_256K = 0
            const val BUCKET_1M = 1
            /** Capacité de chaque palier admis pour une photo (le palier de 4 Mio ne l'est pas). */
            val CAPACITY = intArrayOf(256 * 1024, 1024 * 1024)

            /** Plus petit palier qui contient [length] octets, ou null au-delà de 1 Mio. */
            fun bucketFor(length: Int): Int? = CAPACITY.indexOfFirst { length <= it }.takeIf { it >= 0 }
        }
    }

    /**
     * Message vocal à voix transformée (note 2026-12-05-voix-transformee-design.md) : mêmes
     * champs de transport qu'une photo (paliers de [Photo.CAPACITY]), plus sa durée et
     * [Voice.BARS] niveaux pour dessiner la forme d'onde avant téléchargement.
     */
    class Voice(
        val id: ByteArray,
        val sentAt: Long,
        val ttlSeconds: Long,
        val secret: ByteArray,
        val epoch: Long,
        val key: ByteArray,
        val bucket: Int,
        val length: Int,
        val durationMs: Int,
        val waveform: ByteArray,
        val spoiler: Boolean = false
    ) : AppMessage() {
        companion object {
            const val MAX_MS = 120_000
            /** En dessous, l'écran d'enregistrement ne propose pas l'envoi. */
            const val MIN_MS = 500
            const val BARS = 32
        }
    }

    /**
     * Vidéo anonymisée (note 2026-12-05-video-anonymisee-design.md) : mêmes champs de transport
     * qu'une photo, avec en plus le palier de 4 Mio, sa durée et ses dimensions.
     */
    class Video(
        val id: ByteArray,
        val sentAt: Long,
        val ttlSeconds: Long,
        val secret: ByteArray,
        val epoch: Long,
        val key: ByteArray,
        val bucket: Int,
        val length: Int,
        val durationMs: Int,
        val width: Int,
        val height: Int,
        val spoiler: Boolean = false
    ) : AppMessage() {
        companion object {
            const val MAX_MS = 30_000
            const val BUCKET_4M = 2
            /** Capacité de chaque palier admis pour une vidéo : 256 Kio, 1 Mio, 4 Mio. */
            val CAPACITY = intArrayOf(256 * 1024, 1024 * 1024, 4 * 1024 * 1024)

            /** Plus petit palier qui contient [length] octets, ou null au-delà de 4 Mio. */
            fun bucketFor(length: Int): Int? = CAPACITY.indexOfFirst { length <= it }.takeIf { it >= 0 }
        }
    }

    companion object {
        private const val VERSION: Byte = 1
        private const val TEXT: Byte = 1
        private const val RECEIPT: Byte = 2
        private const val GROUP_INVITE: Byte = 3
        private const val GROUP_JOIN: Byte = 4
        private const val GROUP_DECLINE: Byte = 5
        private const val GROUP_GEN: Byte = 6
        private const val GROUP_REMOVED: Byte = 7
        private const val GROUP_DISSOLVED: Byte = 8
        private const val PHOTO: Byte = 9
        private const val DELETE: Byte = 10
        private const val CAPTURE: Byte = 11
        private const val VOICE: Byte = 12
        private const val VIDEO: Byte = 13
        private const val GROUP_FULL_MSG: Byte = 14
        private const val GROUP_TRANSFER_OFFER: Byte = 15
        private const val GROUP_TRANSFER_ANSWER: Byte = 16
        private const val READ: Byte = 17
        /** Texte qui répond à un message : comme [TEXT], avec l'identifiant cité avant le corps. */
        private const val TEXT_REPLY: Byte = 18
        /** Octet final facultatif d'un média : bit 0 = spoiler. Les versions antérieures l'ignorent. */
        private const val FLAG_SPOILER = 1
        private const val PHOTO_SIZE = 2 + 16 + 8 + 4 + 32 + 4 + 32 + 1 + 4 + 2 + 2
        private const val VOICE_SIZE = 2 + 16 + 8 + 4 + 32 + 4 + 32 + 1 + 4 + 4 + Voice.BARS
        private const val VIDEO_SIZE = 2 + 16 + 8 + 4 + 32 + 4 + 32 + 1 + 4 + 4 + 2 + 2
        const val GROUP_ID_BYTES = 16
        const val GROUP_NAME_MAX_BYTES = 48
        const val GROUP_MAX_MEMBERS = 30
        private const val KEY_BYTES = 32
        const val ID_BYTES = 16
        private const val TEXT_HEADER = 2 + ID_BYTES + 8 + 4

        /**
         * Plus long texte (en octets UTF-8) qu'un message peut porter, une fois chiffré par Olm
         * puis mis sous enveloppe ([Envelope.MAX_OLM_PLAIN]).
         */
        val MAX_TEXT_BYTES = Envelope.MAX_OLM_PLAIN - TEXT_HEADER

        /** Texte maximal d'une réponse : l'identifiant cité prend 16 octets. */
        val MAX_REPLY_TEXT_BYTES = MAX_TEXT_BYTES - ID_BYTES

        fun newId(): ByteArray = Crypto.random(ID_BYTES)

        fun encode(m: AppMessage): ByteArray = when (m) {
            is Text -> {
                val body = m.body.toByteArray(Charsets.UTF_8)
                val reply = m.replyTo
                if (reply == null) {
                    require(body.size <= MAX_TEXT_BYTES) { "message trop long" }
                    ByteBuffer.allocate(TEXT_HEADER + body.size)
                        .put(VERSION).put(TEXT).put(m.id).putLong(m.sentAt).putInt(m.ttlSeconds.toInt()).put(body).array()
                } else {
                    require(reply.size == ID_BYTES && body.size <= MAX_REPLY_TEXT_BYTES) { "réponse trop longue" }
                    ByteBuffer.allocate(TEXT_HEADER + ID_BYTES + body.size)
                        .put(VERSION).put(TEXT_REPLY).put(m.id).putLong(m.sentAt).putInt(m.ttlSeconds.toInt()).put(reply).put(body).array()
                }
            }
            is Read -> {
                require(m.ids.size in 1..Read.MAX_IDS && m.ids.all { it.size == ID_BYTES })
                ByteBuffer.allocate(3 + m.ids.size * ID_BYTES).put(VERSION).put(READ).put(m.ids.size.toByte())
                    .apply { m.ids.forEach { put(it) } }.array()
            }
            is Receipt -> {
                val ids = m.ids.take(50)
                ByteBuffer.allocate(3 + ids.size * ID_BYTES).put(VERSION).put(RECEIPT).put(ids.size.toByte())
                    .apply { ids.forEach { put(it) } }.array()
            }
            is GroupInvite -> {
                require(m.memberCount in 0..255)
                val name = groupName(m.name)
                head(GROUP_INVITE, m.groupId, 2 + name.size).put(m.memberCount.toByte()).put(name.size.toByte()).put(name).array()
            }
            is GroupJoin -> {
                require(m.signingKey.size == KEY_BYTES)
                head(GROUP_JOIN, m.groupId, KEY_BYTES).put(m.signingKey).array()
            }
            is GroupDecline -> head(GROUP_DECLINE, m.groupId, 0).array()
            is GroupFull -> head(GROUP_FULL_MSG, m.groupId, 0).array()
            is GroupTransferOffer -> head(GROUP_TRANSFER_OFFER, m.groupId, 0).array()
            is GroupTransferAnswer -> {
                require(m.reason in 0..255)
                head(GROUP_TRANSFER_ANSWER, m.groupId, 2).put(if (m.accepted) 1 else 0).put(m.reason.toByte()).array()
            }
            is GroupGen -> {
                require(m.secret.size == KEY_BYTES)
                require(m.members.size <= GROUP_MAX_MEMBERS) { "trop de membres" }
                require(m.members.all { it.rank in 0..255 && it.key.size == KEY_BYTES })
                val name = groupName(m.name)
                require(m.adminRank in 0..255)
                head(GROUP_GEN, m.groupId, 4 + KEY_BYTES + 4 + 1 + m.members.size * (1 + KEY_BYTES) + 1 + name.size + 1)
                    .putInt(m.generation).put(m.secret).putInt(m.ttlSeconds.toInt()).put(m.members.size.toByte())
                    .apply { m.members.forEach { put(it.rank.toByte()).put(it.key) } }
                    .put(name.size.toByte()).put(name).put(m.adminRank.toByte()).array()
            }
            is GroupRemoved -> head(GROUP_REMOVED, m.groupId, 0).array()
            is GroupDissolved -> head(GROUP_DISSOLVED, m.groupId, 0).array()
            is Delete -> {
                require(m.ids.size in 1..Delete.MAX_IDS && m.ids.all { it.size == ID_BYTES })
                ByteBuffer.allocate(3 + m.ids.size * ID_BYTES).put(VERSION).put(DELETE).put(m.ids.size.toByte())
                    .apply { m.ids.forEach { put(it) } }.array()
            }
            is Capture -> {
                require(m.id.size == ID_BYTES && m.kind in 0..255)
                ByteBuffer.allocate(2 + ID_BYTES + 8 + 1).put(VERSION).put(CAPTURE).put(m.id).putLong(m.sentAt).put(m.kind.toByte()).array()
            }
            is Photo -> {
                require(m.id.size == ID_BYTES && m.secret.size == KEY_BYTES && m.key.size == KEY_BYTES)
                require(m.bucket in 0..255 && m.length >= 0)
                require(m.width in 0..0xffff && m.height in 0..0xffff)
                ByteBuffer.allocate(PHOTO_SIZE + flagSize(m.spoiler)).put(VERSION).put(PHOTO).put(m.id).putLong(m.sentAt).putInt(m.ttlSeconds.toInt())
                    .put(m.secret).putInt(m.epoch.toInt()).put(m.key).put(m.bucket.toByte()).putInt(m.length)
                    .putShort(m.width.toShort()).putShort(m.height.toShort()).flags(m.spoiler).array()
            }
            is Voice -> {
                require(m.id.size == ID_BYTES && m.secret.size == KEY_BYTES && m.key.size == KEY_BYTES)
                require(m.bucket in 0..255 && m.length >= 0 && m.durationMs >= 0)
                require(m.waveform.size == Voice.BARS) { "forme d'onde de ${Voice.BARS} niveaux attendue" }
                ByteBuffer.allocate(VOICE_SIZE + flagSize(m.spoiler)).put(VERSION).put(VOICE).put(m.id).putLong(m.sentAt).putInt(m.ttlSeconds.toInt())
                    .put(m.secret).putInt(m.epoch.toInt()).put(m.key).put(m.bucket.toByte()).putInt(m.length)
                    .putInt(m.durationMs).put(m.waveform).flags(m.spoiler).array()
            }
            is Video -> {
                require(m.id.size == ID_BYTES && m.secret.size == KEY_BYTES && m.key.size == KEY_BYTES)
                require(m.bucket in 0..255 && m.length >= 0 && m.durationMs >= 0)
                require(m.width in 0..0xffff && m.height in 0..0xffff)
                ByteBuffer.allocate(VIDEO_SIZE + flagSize(m.spoiler)).put(VERSION).put(VIDEO).put(m.id).putLong(m.sentAt).putInt(m.ttlSeconds.toInt())
                    .put(m.secret).putInt(m.epoch.toInt()).put(m.key).put(m.bucket.toByte()).putInt(m.length)
                    .putInt(m.durationMs).putShort(m.width.toShort()).putShort(m.height.toShort()).flags(m.spoiler).array()
            }
        }

        private fun flagSize(spoiler: Boolean) = if (spoiler) 1 else 0
        private fun ByteBuffer.flags(spoiler: Boolean): ByteBuffer = if (spoiler) put(FLAG_SPOILER.toByte()) else this
        private fun spoilerFlag(buf: ByteBuffer): Boolean = buf.hasRemaining() && (buf.get().toInt() and FLAG_SPOILER) != 0

        private fun head(type: Byte, groupId: ByteArray, rest: Int): ByteBuffer {
            require(groupId.size == GROUP_ID_BYTES)
            return ByteBuffer.allocate(2 + GROUP_ID_BYTES + rest).put(VERSION).put(type).put(groupId)
        }

        private fun groupName(name: String): ByteArray =
            name.toByteArray(Charsets.UTF_8).also { require(it.size <= GROUP_NAME_MAX_BYTES) { "nom de groupe trop long" } }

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
                TEXT_REPLY -> {
                    val id = bytes(buf, ID_BYTES)
                    val sentAt = buf.long
                    val ttl = buf.int.toLong() and 0xffffffffL
                    val reply = bytes(buf, ID_BYTES)
                    val body = ByteArray(buf.remaining()).also { buf.get(it) }
                    Text(id, sentAt, ttl, String(body, Charsets.UTF_8), reply)
                }
                RECEIPT -> {
                    val n = buf.get().toInt() and 0xff
                    Receipt(List(n) { ByteArray(ID_BYTES).also { buf.get(it) } })
                }
                READ -> {
                    val n = buf.get().toInt() and 0xff
                    if (n !in 1..Read.MAX_IDS) return null
                    Read(List(n) { ByteArray(ID_BYTES).also { buf.get(it) } })
                }
                GROUP_INVITE -> {
                    val gid = bytes(buf, GROUP_ID_BYTES)
                    val count = buf.get().toInt() and 0xff
                    GroupInvite(gid, name(buf) ?: return null, count)
                }
                GROUP_JOIN -> GroupJoin(bytes(buf, GROUP_ID_BYTES), bytes(buf, KEY_BYTES))
                GROUP_DECLINE -> GroupDecline(bytes(buf, GROUP_ID_BYTES))
                GROUP_FULL_MSG -> GroupFull(bytes(buf, GROUP_ID_BYTES))
                GROUP_TRANSFER_OFFER -> GroupTransferOffer(bytes(buf, GROUP_ID_BYTES))
                GROUP_TRANSFER_ANSWER -> {
                    val gid = bytes(buf, GROUP_ID_BYTES)
                    val accepted = buf.get().toInt() == 1
                    GroupTransferAnswer(gid, accepted, buf.get().toInt() and 0xff)
                }
                GROUP_GEN -> {
                    val gid = bytes(buf, GROUP_ID_BYTES)
                    val gen = buf.int
                    val secret = bytes(buf, KEY_BYTES)
                    val ttl = buf.int.toLong() and 0xffffffffL
                    val n = buf.get().toInt() and 0xff
                    if (n > GROUP_MAX_MEMBERS) return null
                    val members = List(n) { GroupMemberKey(buf.get().toInt() and 0xff, bytes(buf, KEY_BYTES)) }
                    if (members.map { it.rank }.toSet().size != n) return null
                    val name = name(buf) ?: return null
                    // Dernier octet : rang de l'administrateur (un message tronqué est refusé).
                    val adminRank = buf.get().toInt() and 0xff
                    GroupGen(gid, gen, secret, ttl, name, members, adminRank)
                }
                GROUP_REMOVED -> GroupRemoved(bytes(buf, GROUP_ID_BYTES))
                GROUP_DISSOLVED -> GroupDissolved(bytes(buf, GROUP_ID_BYTES))
                DELETE -> {
                    val n = buf.get().toInt() and 0xff
                    if (n !in 1..Delete.MAX_IDS) return null
                    Delete(List(n) { bytes(buf, ID_BYTES) })
                }
                CAPTURE -> {
                    val id = bytes(buf, ID_BYTES)
                    val sentAt = buf.long
                    val kind = buf.get().toInt() and 0xff
                    if (kind != Capture.SCREENSHOT && kind != Capture.RECORDING) return null
                    Capture(id, sentAt, kind)
                }
                PHOTO -> {
                    val id = bytes(buf, ID_BYTES)
                    val sentAt = buf.long
                    val ttl = buf.int.toLong() and 0xffffffffL
                    val secret = bytes(buf, KEY_BYTES)
                    val epoch = buf.int.toLong() and 0xffffffffL
                    val key = bytes(buf, KEY_BYTES)
                    val bucket = buf.get().toInt() and 0xff
                    val length = buf.int
                    val w = buf.short.toInt() and 0xffff
                    val h = buf.short.toInt() and 0xffff
                    // Seuls les paliers d'une photo, et une taille qui tient dans le sien.
                    if (bucket !in Photo.CAPACITY.indices || length !in 1..Photo.CAPACITY[bucket]) return null
                    Photo(id, sentAt, ttl, secret, epoch, key, bucket, length, w, h, spoilerFlag(buf))
                }
                VOICE -> {
                    val id = bytes(buf, ID_BYTES)
                    val sentAt = buf.long
                    val ttl = buf.int.toLong() and 0xffffffffL
                    val secret = bytes(buf, KEY_BYTES)
                    val epoch = buf.int.toLong() and 0xffffffffL
                    val key = bytes(buf, KEY_BYTES)
                    val bucket = buf.get().toInt() and 0xff
                    val length = buf.int
                    val ms = buf.int
                    val waveform = bytes(buf, Voice.BARS)
                    if (bucket !in Photo.CAPACITY.indices || length !in 1..Photo.CAPACITY[bucket]) return null
                    if (ms !in 1..Voice.MAX_MS) return null
                    Voice(id, sentAt, ttl, secret, epoch, key, bucket, length, ms, waveform, spoilerFlag(buf))
                }
                VIDEO -> {
                    val id = bytes(buf, ID_BYTES)
                    val sentAt = buf.long
                    val ttl = buf.int.toLong() and 0xffffffffL
                    val secret = bytes(buf, KEY_BYTES)
                    val epoch = buf.int.toLong() and 0xffffffffL
                    val key = bytes(buf, KEY_BYTES)
                    val bucket = buf.get().toInt() and 0xff
                    val length = buf.int
                    val ms = buf.int
                    val w = buf.short.toInt() and 0xffff
                    val h = buf.short.toInt() and 0xffff
                    if (bucket !in Video.CAPACITY.indices || length !in 1..Video.CAPACITY[bucket]) return null
                    if (ms !in 1..Video.MAX_MS) return null
                    Video(id, sentAt, ttl, secret, epoch, key, bucket, length, ms, w, h, spoilerFlag(buf))
                }
                else -> null
            }
        }.getOrNull()

        private fun bytes(buf: ByteBuffer, n: Int): ByteArray = ByteArray(n).also { buf.get(it) }

        private fun name(buf: ByteBuffer): String? {
            val len = buf.get().toInt() and 0xff
            if (len > GROUP_NAME_MAX_BYTES) return null
            return String(bytes(buf, len), Charsets.UTF_8)
        }
    }
}

/** Membre d'un groupe dans une génération : rang (ordre d'entrée, 0 = administrateur) et clé de signature. */
class GroupMemberKey(val rank: Int, val key: ByteArray)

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
