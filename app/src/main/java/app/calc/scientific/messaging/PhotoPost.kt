// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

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
 * Photos (note 2026-12-04-envoi-photos-design.md).
 *
 * - **Envoi** : scelle le JPEG en morceaux (clé et boîte éphémère neuves), les dépose, vérifie par
 *   une relève qu'ils sont tous là (redépose ceux qui manquent, deux fois au plus), puis seulement
 *   envoie le message qui porte la clé ([sendMessage]).
 * - **Réception** : le message crée une photo « à télécharger » ; [download] la relève, l'ouvre
 *   (tout morceau modifié la fait refuser) et la range dans la base chiffrée.
 */
class PhotoPost(
    private val db: AppDatabase,
    private val scope: CoroutineScope,
    private val transport: LargeTransport,
    private val sendMessage: suspend (threadId: String, messageId: String, m: AppMessage.Photo) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis
) {
    data class Progress(val done: Int, val total: Int)

    private val attachments = db.attachmentDao()
    private val messages = db.messageDao()
    private val threads = db.threadDao()
    private val active = HashSet<String>()

    private val _progress = MutableStateFlow<Map<String, Progress>>(emptyMap())
    /** Morceaux réunis par photo en cours d'envoi ou de téléchargement. */
    val progress: StateFlow<Map<String, Progress>> = _progress

    /** Range la photo à envoyer avec son message, puis lance le dépôt. Rend l'id du message et le travail. */
    suspend fun send(threadId: String, jpeg: ByteArray, width: Int, height: Int): Pair<String, Job> {
        val bucket = AppMessage.Photo.bucketFor(jpeg.size) ?: throw IllegalArgumentException("photo trop lourde")
        val id = AppMessage.newId().hex()
        val now = clock()
        val ttl = threads.ephemeralSeconds(threadId) ?: 0L
        db.withTransaction {
            messages.insert(MessageEntity(id, threadId, SENDER_ME, BODY, now, MessageStatus.SENDING.code, if (ttl > 0) now + ttl * 1000 else null))
            // Boîte et clé définitives tirées au dépôt (chaque essai a les siennes).
            attachments.insert(AttachmentEntity(id, threadId, ByteArray(32), 0, ByteArray(32), bucket, jpeg.size, width, height, ATT_UPLOADING, jpeg, now))
        }
        return id to scope.launch { upload(id) }
    }

    /** Nouvel essai d'une photo dont l'envoi a échoué. */
    fun retry(messageId: String): Job = scope.launch {
        val a = attachments.get(messageId) ?: return@launch
        if (a.state == ATT_UPLOAD_FAILED) upload(messageId)
    }

    /** Photo annoncée par un contact ou un membre : à appeler dans la transaction du message reçu. */
    suspend fun receive(threadId: String, sender: String, m: AppMessage.Photo): Boolean = store(db, threadId, sender, m, clock())

    /** Télécharge une photo reçue (à la demande). */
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
                runCatching { attachmentOpen(a.key, c.chunks()) }.onFailure { Log.d(TAG, "photo refusée : ${it.message}") }.getOrNull()
            } else null
            if (data != null && data.size == a.length) attachments.setData(messageId, data, ATT_READY, clock())
            else attachments.setState(messageId, ATT_DOWNLOAD_FAILED, clock())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.d(TAG, "téléchargement : ${t.message}")
            attachments.setState(messageId, ATT_DOWNLOAD_FAILED, clock())
        } finally {
            release(messageId)
        }
    }

    /** Session précédente coupée en plein transfert : ces photos passent en échec, à relancer d'un appui. */
    suspend fun recover() {
        attachments.inState(ATT_UPLOADING).forEach { attachments.setState(it.messageId, ATT_UPLOAD_FAILED, clock()) }
        attachments.inState(ATT_DOWNLOADING).forEach { attachments.setState(it.messageId, ATT_DOWNLOAD_FAILED, clock()) }
    }

    private suspend fun upload(id: String) {
        if (!claim(id)) return
        try {
            val a = attachments.get(id) ?: return
            val data = a.data ?: return attachments.setState(id, ATT_UPLOAD_FAILED, clock())
            val bucket = AppMessage.Photo.bucketFor(data.size) ?: return attachments.setState(id, ATT_UPLOAD_FAILED, clock())
            val sealed = attachmentSeal(data, core(bucket))
            val secret = Crypto.random(32)
            val epoch = epochOf((clock() / 1000).toULong()).toLong()
            attachments.reseal(id, secret, epoch, sealed.key, bucket, ATT_UPLOADING, clock())
            val chunks = sealed.chunks
            val c = ChunkCollector(chunks.size, ::indexOf)
            progress(id, 0, chunks.size)
            transport.putLarge(secret, epoch, chunks)
            var complete = false
            for (attempt in 0..MAX_REPUTS) {
                complete = transport.fetchLarge(secret, epoch, c) { progress(id, it, chunks.size) }
                if (complete || attempt == MAX_REPUTS) break
                Log.d(TAG, "morceaux manquants : ${c.missing()}")
                transport.putLarge(secret, epoch, c.missing().map { chunks[it] })
            }
            // Le message qui porte la clé ne part que si tous les morceaux sont sur le mesh.
            if (!complete) return attachments.setState(id, ATT_UPLOAD_FAILED, clock())
            val msg = messages.get(id) ?: return
            val ttl = msg.expiresAt?.let { (it - msg.time) / 1000 } ?: 0L
            attachments.setState(id, ATT_SENT, clock())
            sendMessage(a.threadId, id, AppMessage.Photo(id.unhex(), msg.time, ttl, secret, epoch, sealed.key, bucket, data.size, a.width, a.height))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.d(TAG, "envoi : ${t.message}")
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
        private const val TAG = "calc.photo"
        /** Texte du message : aperçu dans la liste des conversations. */
        const val BODY = "Photo"
        /** Redépôts des morceaux manquants avant d'abandonner. */
        const val MAX_REPUTS = 2

        /** Range une photo annoncée (message et ligne « à télécharger ») ; false si déjà reçue. */
        suspend fun store(db: AppDatabase, threadId: String, sender: String, m: AppMessage.Photo, now: Long): Boolean {
            if (Deletions.tombstoned(db, threadId, sender, m.id.hex())) return false
            val row = MessageEntity(
                m.id.hex(), threadId, sender, BODY, minOf(m.sentAt, now), MessageStatus.DELIVERED.code,
                if (m.ttlSeconds > 0) now + m.ttlSeconds * 1000 else null
            )
            if (db.messageDao().insertIfAbsent(row) == -1L) return false
            db.attachmentDao().insert(AttachmentEntity(row.id, threadId, m.secret, m.epoch, m.key, m.bucket, m.length, m.width, m.height, ATT_REMOTE, null, now))
            return true
        }

        fun core(bucket: Int): AttachmentBucket = when (bucket) {
            AppMessage.Photo.BUCKET_256K -> AttachmentBucket.K256
            AppMessage.Photo.BUCKET_1M -> AttachmentBucket.M1
            else -> throw IllegalArgumentException("palier inconnu")
        }
    }
}
