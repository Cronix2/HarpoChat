// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "threads")
data class ThreadEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    /** Code de contrôle comparé en personne lors de l'ajout. */
    val verified: Boolean = false,
    /** Durée de vie des messages en secondes (0 = messages conservés). */
    val ephemeralSeconds: Long = 0,
    /** [THREAD_CONTACT] ou [THREAD_GROUP]. */
    @ColumnInfo(defaultValue = "0") val kind: Int = THREAD_CONTACT
)

const val THREAD_CONTACT = 0
const val THREAD_GROUP = 1
/** Liste de diffusion : un message part séparément à chaque destinataire, qui ne voit pas les autres. */
const val THREAD_BROADCAST = 2

/** Destinataire [threadId] (fil d'un contact) de la liste de diffusion [listId]. */
@Entity(tableName = "broadcast_members", primaryKeys = ["listId", "threadId"])
data class BroadcastMemberEntity(val listId: String, val threadId: String)

@Entity(
    tableName = "messages",
    indices = [Index(value = ["threadId", "time"])]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val threadId: String,
    val sender: String,   // "me" ou identifiant du contact
    val body: String,     // en clair DANS la base, elle-même chiffrée (SQLCipher)
    val time: Long,
    val status: Int,      // 0=SENDING, 1=SENT, 2=DELIVERED, 3=READ
    /** Date de destruction (epoch ms), null si le fil n'est pas éphémère. */
    val expiresAt: Long? = null,
    /** Message cité par cette réponse (identifiant local), ou null. */
    val replyTo: String? = null,
    /** Média masqué tant qu'on ne le touche pas (spoiler). */
    @ColumnInfo(defaultValue = "0") val spoiler: Boolean = false
)

/** Réglages privés (nom affiché, graine d'identité…) : stockés DANS la base chiffrée. */
@Entity(tableName = "kv")
data class KvEntity(
    @PrimaryKey val key: String,
    val value: String
)

/** Ligne de la liste des conversations. */
data class ThreadSummary(
    val id: String,
    val title: String,
    val createdAt: Long,
    val verified: Boolean,
    val ephemeralSeconds: Long,
    val lastBody: String?,
    val lastTime: Long?,
    val lastSender: String?,
    val unread: Int,
    val kind: Int,
    /** Membres actifs, pour un groupe. */
    val memberCount: Int,
    /** Contact appairé avant Olm : conversation archivée. */
    val legacy: Boolean = false,
    /** Clé d'identité du contact : son image en découle. Nulle pour un groupe ou un ancien contact. */
    val peerIdentity: ByteArray? = null
)

const val SENDER_ME = "me"

// ---------------------------------------------------------------------------
// Ajout de contacts et acheminement (étape N2). Les secrets restent dans la base chiffrée.
// ---------------------------------------------------------------------------

/** Invitation que j'ai montrée ou envoyée (côté A), en attente de demandes. */
@Entity(tableName = "invites")
class InviteEntity(
    @PrimaryKey val id: String,
    val secret: ByteArray,
    val expiresAt: Long,
    /** Montrée en personne (QR) : le contact sera marqué vérifié après comparaison du code. */
    val inPerson: Boolean,
    val createdAt: Long
)

/** Demande que j'ai envoyée en important une invitation (côté B), en attente d'acceptation. */
@Entity(tableName = "requests_out")
class OutRequestEntity(
    @PrimaryKey val id: String,
    val secret: ByteArray,
    val ePrivate: ByteArray,
    val ePublic: ByteArray,
    val kB: ByteArray,
    val sas: String,
    val inPerson: Boolean,
    val createdAt: Long,
    val expiresAt: Long
)

/** Demande reçue pour l'une de mes invitations (côté A), en attente de ma décision. */
@Entity(tableName = "requests_in")
class InRequestEntity(
    @PrimaryKey val id: String,
    val inviteId: String,
    val ePublic: ByteArray,
    val kB: ByteArray,
    /** Clés Olm de B (identité et usage unique), pour ouvrir la session si j'accepte. */
    val identityKey: ByteArray,
    val oneTimeKey: ByteArray,
    val name: String,
    val sas: String,
    val receivedAt: Long
)

/**
 * Contact accepté : une boîte et une clé d'enveloppe par sens, et la session Olm.
 * [peerIdentity] et [olmSession] sont nuls pour un contact appairé avant Olm (ancien chiffrement).
 */
@Entity(tableName = "peers")
class PeerEntity(
    @PrimaryKey val threadId: String,
    val boxOut: ByteArray,
    val boxIn: ByteArray,
    val keyOut: ByteArray,
    val keyIn: ByteArray,
    val createdAt: Long,
    /** Clé d'identité Olm du contact (Curve25519). */
    val peerIdentity: ByteArray? = null,
    /** État de la session Olm, sérialisé et chiffré par le noyau (clé dérivée de celle de la base). */
    val olmSession: ByteArray? = null
)

/** Compte Olm de l'appareil (une seule ligne), sérialisé et chiffré par le noyau. */
@Entity(tableName = "olm_account")
class OlmAccountEntity(
    @PrimaryKey val id: Int = 0,
    val pickle: ByteArray
)

/**
 * Empreinte (SHA-256) d'un blob déjà traité. Olm refuse un message rejoué : sans ce registre, un
 * blob traité mais dont l'acquittement s'est perdu reviendrait sans fin. Purgé après 8 jours.
 */
@Entity(tableName = "seen_blobs")
class SeenBlobEntity(
    @PrimaryKey val hash: String,
    val at: Long
)

/** Blob chiffré à déposer dans une boîte. Conservé jusqu'à son départ, même après un verrouillage. */
@Entity(tableName = "outbox")
class OutboxEntity(
    @PrimaryKey val id: String,
    val box: ByteArray,
    val blob: ByteArray,
    /** Message dont c'est l'envoi (passe à « envoyé » au départ), ou null. */
    val messageId: String?,
    val createdAt: Long
)

// ---------------------------------------------------------------------------
// Groupes (note 2026-11-29-groups-design.md). L'identifiant du groupe sert aussi d'identifiant de fil.
// ---------------------------------------------------------------------------

const val GROUP_ACTIVE = 0
/** Invitation acceptée, en attente de la première génération envoyée par l'administrateur. */
const val GROUP_PENDING = 1
const val GROUP_REMOVED = 2
const val GROUP_DISSOLVED = 3
/** J'ai quitté le groupe de moi-même. */
const val GROUP_LEFT = 4
/** Mon acceptation est arrivée quand le groupe était plein : je peux être réinvité. */
const val GROUP_FULL = 5

/** Un groupe dont je suis membre ou administrateur, et sa génération courante. */
@Entity(tableName = "groups")
class GroupEntity(
    @PrimaryKey val id: String,
    val isAdmin: Boolean,
    /** Fil de contact de l'administrateur (null si c'est moi). */
    val adminThreadId: String?,
    /** Mon rang (-1 tant que je n'ai pas reçu de génération). */
    val myRank: Int,
    /** Graine de ma clé de signature Ed25519 propre à ce groupe. */
    val signingSeed: ByteArray,
    val generation: Int,
    val secret: ByteArray,
    /** Génération précédente, encore surveillée jusqu'à [prevUntil]. */
    val prevSecret: ByteArray?,
    val prevUntil: Long?,
    /** Prochain rang à attribuer (administrateur seulement). */
    val nextRank: Int,
    /** [GROUP_ACTIVE], [GROUP_PENDING], [GROUP_REMOVED] ou [GROUP_DISSOLVED]. */
    val state: Int,
    val createdAt: Long,
    /** Ma session Megolm sortante pour la génération courante, sérialisée et chiffrée (null : à créer). */
    val outboundSession: ByteArray? = null,
    /** Messages envoyés avec cette session (rotation à 100). */
    @ColumnInfo(defaultValue = "0") val outboundCount: Int = 0,
    /** Création de cette session (rotation après 7 jours). */
    val outboundAt: Long? = null,
    /** Rang de l'administrateur : 0, sauf après un transfert du rôle. */
    @ColumnInfo(defaultValue = "0") val adminRank: Int = 0,
    /**
     * Transfert du rôle en cours (-1 : aucun). Administrateur : rang du membre à qui je l'ai proposé ;
     * membre : rang de l'administrateur qui me l'a proposé.
     */
    @ColumnInfo(defaultValue = "-1") val transferOffer: Int = -1
)

/** Session Megolm entrante d'un membre, sérialisée et chiffrée par le noyau. */
@Entity(tableName = "group_sessions", primaryKeys = ["groupId", "sessionId"])
class GroupSessionEntity(
    val groupId: String,
    val sessionId: String,
    val rank: Int,
    val pickle: ByteArray,
    val at: Long
)

/** Membre d'un groupe, présent ou parti. Le rang n'est jamais réattribué. */
@Entity(tableName = "group_members", primaryKeys = ["groupId", "rank"])
class GroupMemberEntity(
    val groupId: String,
    val rank: Int,
    val signingKey: ByteArray,
    /** Fil de contact de ce membre, si je le connais. */
    val contactThreadId: String?,
    /** Surnom que je lui donne, visible sur mon téléphone seulement. */
    val localName: String?,
    val left: Boolean
)

/** Invitation reçue (dans le fil du contact administrateur) ou envoyée (à un contact). */
@Entity(tableName = "group_invites", primaryKeys = ["groupId", "threadId"])
class GroupInviteEntity(
    val groupId: String,
    val threadId: String,
    val outgoing: Boolean,
    val name: String,
    val memberCount: Int,
    val at: Long
)

// États d'une photo (note 2026-12-04-envoi-photos-design.md).
/** Expéditeur : morceaux en cours de dépôt et de vérification. */
const val ATT_UPLOADING = 0
/** Expéditeur : morceaux vérifiés, message parti dans la file. */
const val ATT_SENT = 1
/** Expéditeur : dépôt ou vérification ratés ; un appui relance avec une boîte neuve. */
const val ATT_UPLOAD_FAILED = 2
/** Destinataire : annoncée, pas encore téléchargée. */
const val ATT_REMOTE = 3
const val ATT_DOWNLOADING = 4
/** Photo disponible (reçue, ou envoyée). */
const val ATT_READY = 5
const val ATT_DOWNLOAD_FAILED = 6

/**
 * Photo d'un message : sa boîte éphémère, sa clé, et le JPEG une fois disponible. Le JPEG ne vit
 * que dans cette table (base chiffrée) et disparaît avec son message.
 */
@Entity(tableName = "attachments")
class AttachmentEntity(
    @PrimaryKey val messageId: String,
    val threadId: String,
    val secret: ByteArray,
    val epoch: Long,
    val key: ByteArray,
    val bucket: Int,
    val length: Int,
    val width: Int,
    val height: Int,
    val state: Int,
    val data: ByteArray?,
    val updatedAt: Long,
    /** [KIND_PHOTO] ou [KIND_VOICE]. */
    @ColumnInfo(defaultValue = "0") val kind: Int = KIND_PHOTO,
    /** Durée d'un vocal ; 0 pour une photo. */
    @ColumnInfo(defaultValue = "0") val durationMs: Int = 0,
    /** Niveaux de la forme d'onde d'un vocal ; null pour une photo. */
    val waveform: ByteArray? = null
)

const val KIND_PHOTO = 0
const val KIND_VOICE = 1
const val KIND_VIDEO = 2

/**
 * Part d'une pièce jointe de plus de 1 Mio (une ligne Android ne doit pas dépasser 2 Mo) :
 * [PART_PLAIN] = octets de la vidéo en parts de 1 Mio ; [PART_SEALED] = morceaux scellés gardés
 * pendant l'envoi, pour reprendre sans resceller (une nouvelle clé rendrait inutiles ceux déjà déposés).
 */
@Entity(tableName = "attachment_parts", primaryKeys = ["messageId", "kind", "idx"])
class AttachmentPartEntity(
    val messageId: String,
    val kind: Int,
    val idx: Int,
    val data: ByteArray
)

const val PART_PLAIN = 0
const val PART_SEALED = 1

/** Ce qu'il faut pour dessiner une bulle, sans charger le JPEG. */
data class AttachmentMeta(
    val messageId: String,
    val state: Int,
    val bucket: Int,
    val length: Int,
    val width: Int,
    val height: Int,
    val kind: Int = KIND_PHOTO,
    val durationMs: Int = 0,
    val waveform: ByteArray? = null
)

/** Média d'une conversation pour la galerie : métadonnées seulement, jamais les octets. */
data class MediaItem(
    val messageId: String,
    val threadId: String,
    val kind: Int,
    val state: Int,
    val width: Int,
    val height: Int,
    val length: Int,
    val durationMs: Int,
    val time: Long,
    val mine: Boolean
)
