// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.security.Incidents
import android.util.Log
import androidx.room.withTransaction
import app.calc.scientific.data.ATT_DOWNLOADING
import app.calc.scientific.data.ATT_DOWNLOAD_FAILED
import app.calc.scientific.data.ATT_READY
import app.calc.scientific.data.ATT_REMOTE
import app.calc.scientific.data.ATT_SENT
import app.calc.scientific.data.ATT_UPLOADING
import app.calc.scientific.data.ATT_UPLOAD_FAILED
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.AttachmentEntity
import app.calc.scientific.data.KIND_VOICE
import app.calc.scientific.data.KIND_VIDEO
import app.calc.scientific.data.AttachmentPartEntity
import app.calc.scientific.data.AttachmentStore
import app.calc.scientific.data.PART_SEALED
import app.calc.scientific.data.MessageEntity
import app.calc.scientific.data.SENDER_ME
import app.calc.scientific.e2e.AppMessage
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.hex
import app.calc.scientific.e2e.unhex
import app.calc.scientific.net.LargeTransport
import app.calc.scientific.ui.MessageStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.corekit.AttachmentBucket
import org.corekit.attachmentChunkCount
import org.corekit.attachmentChunkIndex
import org.corekit.attachmentOpen
import org.corekit.attachmentSeal
import org.corekit.epochOf

/**
 * Pièces jointes : photos (note 2026-12-04-envoi-photos-design.md) et messages vocaux
 * (note 2026-12-05-voix-transformee-design.md), par le même transport.
 *
 * - **Envoi** : scelle les octets en morceaux (clé et boîte éphémère neuves), les dépose, vérifie par
 *   une relève qu'ils sont tous là (redépose ceux qui manquent, deux fois au plus), puis seulement
 *   envoie le message qui porte la clé ([sendMessage]).
 * - **Réception** : le message crée une pièce jointe « à télécharger » ; [download] la relève, l'ouvre
 *   (tout morceau modifié la fait refuser) et la range dans la base chiffrée.
 */
class AttachmentPost(
    private val db: AppDatabase,
    private val scope: CoroutineScope,
    private val transport: LargeTransport,
    private val sendMessage: suspend (threadId: String, messageId: String, m: AppMessage) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis
) {
    data class Progress(val done: Int, val total: Int)

    /** Ce que décrit la pièce jointe, en plus de ses octets. */
    sealed class Media {
        class Photo(val width: Int, val height: Int) : Media()
        class Voice(val durationMs: Int, val waveform: ByteArray) : Media()
        class Video(val durationMs: Int, val width: Int, val height: Int) : Media()
    }

    private val attachments = db.attachmentDao()
    private val messages = db.messageDao()
    private val threads = db.threadDao()
    private val active = HashSet<String>()

    private val _progress = MutableStateFlow<Map<String, Progress>>(emptyMap())
    /** Morceaux réunis par pièce jointe en cours d'envoi ou de téléchargement. */
    val progress: StateFlow<Map<String, Progress>> = _progress

    /** Range la pièce jointe à envoyer avec son message, puis lance le dépôt. Rend l'id du message et le travail. */
    suspend fun send(threadId: String, data: ByteArray, media: Media, spoiler: Boolean = false): Pair<String, Job> {
        val bucket = (if (media is Media.Video) AppMessage.Video.bucketFor(data.size) else AppMessage.Photo.bucketFor(data.size))
            ?: throw IllegalArgumentException("pièce jointe trop lourde")
        val id = AppMessage.newId().hex()
        val now = clock()
        val ttl = threads.ephemeralSeconds(threadId) ?: 0L
        // Boîte et clé définitives tirées au dépôt (chaque essai a les siennes).
        val row = when (media) {
            is Media.Photo -> AttachmentEntity(id, threadId, ByteArray(32), 0, ByteArray(32), bucket, data.size, media.width, media.height, ATT_UPLOADING, data, now)
            is Media.Voice -> {
                require(media.waveform.size == AppMessage.Voice.BARS && media.durationMs in 1..AppMessage.Voice.MAX_MS)
                AttachmentEntity(id, threadId, ByteArray(32), 0, ByteArray(32), bucket, data.size, 0, 0, ATT_UPLOADING, data, now, KIND_VOICE, media.durationMs, media.waveform)
            }
            is Media.Video -> {
                require(media.durationMs in 1..AppMessage.Video.MAX_MS)
                // Les octets passent par [AttachmentStore] : en parts de 1 Mio au-delà.
                AttachmentEntity(id, threadId, ByteArray(32), 0, ByteArray(32), bucket, data.size, media.width, media.height, ATT_UPLOADING, null, now, KIND_VIDEO, media.durationMs)
            }
        }
        val body = when (media) { is Media.Voice -> BODY_VOICE; is Media.Video -> BODY_VIDEO; is Media.Photo -> BODY_PHOTO }
        db.withTransaction {
            messages.insert(MessageEntity(id, threadId, SENDER_ME, body, now, MessageStatus.SENDING.code, if (ttl > 0) now + ttl * 1000 else null, spoiler = spoiler))
            attachments.insert(row)
            if (media is Media.Video) AttachmentStore.put(db, id, data)
        }
        return id to scope.launch { upload(id) }
    }

    /** Nouvel essai d'une pièce jointe dont l'envoi a échoué. */
    fun retry(messageId: String): Job = scope.launch {
        val a = attachments.get(messageId) ?: return@launch
        if (a.state == ATT_UPLOAD_FAILED) upload(messageId)
    }

    /**
     * Photo ou vocal annoncé par un contact ou un membre : à appeler dans la transaction du
     * message reçu. False si déjà reçu, supprimé, ou si ce n'est pas une pièce jointe.
     */
    suspend fun receive(threadId: String, sender: String, m: AppMessage): Boolean = when (m) {
        is AppMessage.Photo -> store(db, threadId, sender, m, clock())
        is AppMessage.Voice -> store(db, threadId, sender, m, clock())
        is AppMessage.Video -> store(db, threadId, sender, m, clock())
        else -> false
    }

    /** Télécharge une pièce jointe reçue (à la demande). */
    fun download(messageId: String): Job = scope.launch {
        val a = attachments.get(messageId) ?: return@launch
        if (a.state != ATT_REMOTE && a.state != ATT_DOWNLOAD_FAILED) return@launch
        if (!claim(messageId)) return@launch
        try {
            attachments.setState(messageId, ATT_DOWNLOADING, clock())
            val total = attachmentChunkCount(a.length.toULong(), core(a.bucket)).toInt()
            val c = ChunkCollector(total, ::indexOf)
            progress(messageId, 0, total)
            val data = if (transport.fetchLarge(a.secret, a.epoch, c) { progress(messageId, it, total) }) {
                runCatching { attachmentOpen(a.key, c.chunks()) }.onFailure { Log.d(TAG, "pièce jointe refusée : ${it.message}") }.getOrNull()
            } else null
            if (data != null && data.size == a.length) {
                db.withTransaction { AttachmentStore.put(db, messageId, data); attachments.setState(messageId, ATT_READY, clock()) }
            } else attachments.setState(messageId, ATT_DOWNLOAD_FAILED, clock())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.d(TAG, "téléchargement : ${t.message}")
            Incidents.record("média reçu", t)
            attachments.setState(messageId, ATT_DOWNLOAD_FAILED, clock())
        } finally {
            release(messageId)
        }
    }

    /** Session précédente coupée en plein transfert : ces pièces jointes passent en échec, à relancer d'un appui. */
    suspend fun recover() {
        attachments.inState(ATT_UPLOADING).forEach { attachments.setState(it.messageId, ATT_UPLOAD_FAILED, clock()) }
        attachments.inState(ATT_DOWNLOADING).forEach { attachments.setState(it.messageId, ATT_DOWNLOAD_FAILED, clock()) }
    }

    private suspend fun upload(id: String) {
        if (!claim(id)) return
        try {
            val a0 = attachments.get(id) ?: return
            val data = AttachmentStore.get(db, id) ?: return attachments.setState(id, ATT_UPLOAD_FAILED, clock())
            val bucket = (if (a0.kind == KIND_VIDEO) AppMessage.Video.bucketFor(data.size) else AppMessage.Photo.bucketFor(data.size))
                ?: return attachments.setState(id, ATT_UPLOAD_FAILED, clock())
            // Reprise : les morceaux scellés d'un essai interrompu sont réutilisés avec la même clé et
            // la même boîte. Sinon, nouvelle fermeture, gardée jusqu'à la fin de la vérification.
            val kept = attachments.parts(id, PART_SEALED)
            val resumed = kept.isNotEmpty()
            val chunks: List<ByteArray> = if (resumed) kept.map { it.data } else {
                val sealed = attachmentSeal(data, core(bucket))
                val secret = Crypto.random(32)
                val epoch = epochOf((clock() / 1000).toULong()).toLong()
                db.withTransaction {
                    attachments.reseal(id, secret, epoch, sealed.key, bucket, ATT_UPLOADING, clock())
                    sealed.chunks.forEachIndexed { i, ch -> attachments.insertPart(AttachmentPartEntity(id, PART_SEALED, i, ch)) }
                }
                sealed.chunks
            }
            if (resumed) attachments.setState(id, ATT_UPLOADING, clock())
            val a = attachments.get(id) ?: return
            val secret = a.secret; val epoch = a.epoch; val key = a.key
            // Un média de 4 Mio part à 5 morceaux par seconde au plus, pour ne pas saturer les liens entre nœuds.
            val slow = bucket == AppMessage.Video.BUCKET_4M
            val c = ChunkCollector(chunks.size, ::indexOf)
            progress(id, 0, chunks.size)
            if (!resumed) transport.putLarge(secret, epoch, chunks, slow)
            var complete = false
            for (attempt in 0..MAX_REPUTS) {
                // Nœuds v0.5.0 : on ne relit que les en-têtes. Sinon, relève complète des morceaux.
                val present = transport.presentChunks(secret, epoch)
                val missing = if (present != null) {
                    chunks.indices.filter { it !in present }.also { progress(id, chunks.size - it.size, chunks.size) }
                } else {
                    if (transport.fetchLarge(secret, epoch, c) { progress(id, it, chunks.size) }) emptyList() else c.missing()
                }
                complete = missing.isEmpty()
                if (complete || attempt == MAX_REPUTS) break
                Log.d(TAG, "morceaux manquants : $missing")
                transport.putLarge(secret, epoch, missing.map { chunks[it] }, slow)
            }
            // Le message qui porte la clé ne part que si tous les morceaux sont sur le mesh.
            if (!complete) {
                // Une reprise qui échoue à son tour repartira d'une fermeture neuve (boîte peut-être expirée).
                if (resumed) attachments.deleteParts(id, PART_SEALED)
                return attachments.setState(id, ATT_UPLOAD_FAILED, clock())
            }
            attachments.deleteParts(id, PART_SEALED)
            val msg = messages.get(id) ?: return
            val ttl = msg.expiresAt?.let { (it - msg.time) / 1000 } ?: 0L
            attachments.setState(id, ATT_SENT, clock())
            val m = when (a.kind) {
                KIND_VOICE -> AppMessage.Voice(id.unhex(), msg.time, ttl, secret, epoch, key, bucket, data.size, a.durationMs, a.waveform ?: ByteArray(AppMessage.Voice.BARS), msg.spoiler)
                KIND_VIDEO -> AppMessage.Video(id.unhex(), msg.time, ttl, secret, epoch, key, bucket, data.size, a.durationMs, a.width, a.height, msg.spoiler)
                else -> AppMessage.Photo(id.unhex(), msg.time, ttl, secret, epoch, key, bucket, data.size, a.width, a.height, msg.spoiler)
            }
            sendMessage(a.threadId, id, m)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.d(TAG, "envoi : ${t.message}")
            Incidents.record("média envoyé", t)
            attachments.setState(id, ATT_UPLOAD_FAILED, clock())
        } finally {
            release(id)
        }
    }

    private fun indexOf(chunk: ByteArray): Int = attachmentChunkIndex(chunk).toInt()

    private fun progress(id: String, done: Int, total: Int) = _progress.update { it + (id to Progress(done, total)) }

    private fun claim(id: String): Boolean = synchronized(active) { active.add(id) }

    private fun release(id: String) {
        synchronized(active) { active.remove(id) }
        _progress.update { it - id }
    }

    companion object {
        private const val TAG = "calc.attach"
        /** Texte du message : aperçu dans la liste des conversations. */
        const val BODY_PHOTO = "Photo"
        const val BODY_VOICE = "Message vocal"
        const val BODY_VIDEO = "Vidéo"
        /** Redépôts des morceaux manquants avant d'abandonner. */
        const val MAX_REPUTS = 2

        /** Range une photo annoncée (message et ligne « à télécharger ») ; false si déjà reçue ou supprimée. */
        suspend fun store(db: AppDatabase, threadId: String, sender: String, m: AppMessage.Photo, now: Long): Boolean =
            store(db, threadId, sender, m.id, m.sentAt, m.ttlSeconds, BODY_PHOTO, now, m.spoiler) { id ->
                AttachmentEntity(id, threadId, m.secret, m.epoch, m.key, m.bucket, m.length, m.width, m.height, ATT_REMOTE, null, now)
            }

        /** Range une vidéo annoncée ; false si déjà reçue ou supprimée. */
        suspend fun store(db: AppDatabase, threadId: String, sender: String, m: AppMessage.Video, now: Long): Boolean =
            store(db, threadId, sender, m.id, m.sentAt, m.ttlSeconds, BODY_VIDEO, now, m.spoiler) { id ->
                AttachmentEntity(id, threadId, m.secret, m.epoch, m.key, m.bucket, m.length, m.width, m.height, ATT_REMOTE, null, now, KIND_VIDEO, m.durationMs)
            }

        /** Range un vocal annoncé ; false si déjà reçu ou supprimé. */
        suspend fun store(db: AppDatabase, threadId: String, sender: String, m: AppMessage.Voice, now: Long): Boolean =
            store(db, threadId, sender, m.id, m.sentAt, m.ttlSeconds, BODY_VOICE, now, m.spoiler) { id ->
                AttachmentEntity(id, threadId, m.secret, m.epoch, m.key, m.bucket, m.length, 0, 0, ATT_REMOTE, null, now, KIND_VOICE, m.durationMs, m.waveform)
            }

        private suspend fun store(
            db: AppDatabase, threadId: String, sender: String, rawId: ByteArray, sentAt: Long, ttlSeconds: Long, body: String, now: Long,
            spoiler: Boolean, attachment: (String) -> AttachmentEntity
        ): Boolean {
            if (Deletions.tombstoned(db, threadId, sender, rawId.hex())) return false
            val row = MessageEntity(
                rawId.hex(), threadId, sender, body, minOf(sentAt, now), MessageStatus.DELIVERED.code,
                if (ttlSeconds > 0) now + ttlSeconds * 1000 else null, spoiler = spoiler
            )
            if (db.messageDao().insertIfAbsent(row) == -1L) return false
            db.attachmentDao().insert(attachment(row.id))
            return true
        }

        fun core(bucket: Int): AttachmentBucket = when (bucket) {
            AppMessage.Photo.BUCKET_256K -> AttachmentBucket.K256
            AppMessage.Photo.BUCKET_1M -> AttachmentBucket.M1
            AppMessage.Video.BUCKET_4M -> AttachmentBucket.M4
            else -> throw IllegalArgumentException("palier inconnu")
        }
    }
}
