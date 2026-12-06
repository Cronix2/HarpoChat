// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BroadcastDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(rows: List<BroadcastMemberEntity>)

    @Query("SELECT threadId FROM broadcast_members WHERE listId = :listId")
    suspend fun members(listId: String): List<String>

    @Query("SELECT threadId FROM broadcast_members WHERE listId = :listId")
    fun membersFlow(listId: String): Flow<List<String>>

    @Query("DELETE FROM broadcast_members WHERE listId = :listId AND threadId = :threadId")
    suspend fun remove(listId: String, threadId: String)

    @Query("DELETE FROM broadcast_members WHERE listId = :listId")
    suspend fun deleteList(listId: String)

    /** Un contact supprimé quitte toutes les listes. */
    @Query("DELETE FROM broadcast_members WHERE threadId = :threadId")
    suspend fun forgetContact(threadId: String)
}

@Dao
interface ThreadDao {
    /** Fils des contacts actuels (espace factice). */
    @Query("SELECT threadId FROM peers WHERE peerIdentity IS NOT NULL")
    suspend fun contactThreadIds(): List<String>

    /** Conversations triées par dernière activité, avec aperçu et non-lus. */
    @Query(
        """
        SELECT t.id, t.title, t.createdAt, t.verified, t.ephemeralSeconds, t.kind,
            (SELECT COUNT(*) FROM group_members g WHERE g.groupId = t.id AND g.`left` = 0)
                + (SELECT COUNT(*) FROM broadcast_members b WHERE b.listId = t.id) AS memberCount,
            EXISTS(SELECT 1 FROM peers p WHERE p.threadId = t.id AND p.peerIdentity IS NULL) AS legacy,
            (SELECT p.peerIdentity FROM peers p WHERE p.threadId = t.id) AS peerIdentity,
            (SELECT m.body   FROM messages m WHERE m.threadId = t.id ORDER BY m.time DESC LIMIT 1) AS lastBody,
            (SELECT m.time   FROM messages m WHERE m.threadId = t.id ORDER BY m.time DESC LIMIT 1) AS lastTime,
            (SELECT m.sender FROM messages m WHERE m.threadId = t.id ORDER BY m.time DESC LIMIT 1) AS lastSender,
            (SELECT COUNT(*) FROM messages m
                WHERE m.threadId = t.id AND m.sender != 'me' AND m.status < 3) AS unread
        FROM threads t
        ORDER BY COALESCE(lastTime, t.createdAt) DESC
        """
    )
    fun summariesFlow(): Flow<List<ThreadSummary>>

    @Query("SELECT * FROM threads WHERE id = :id")
    fun threadFlow(id: String): Flow<ThreadEntity?>

    /** N'écrase JAMAIS un fil existant (corrige le renommage en « Alice »). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(thread: ThreadEntity)

    @Query("UPDATE threads SET title = :title WHERE id = :id")
    suspend fun rename(id: String, title: String)

    @Query("UPDATE threads SET ephemeralSeconds = :seconds WHERE id = :id")
    suspend fun setEphemeral(id: String, seconds: Long)

    /** Contact vérifié en personne (ou vérification retirée). */
    @Query("UPDATE threads SET verified = :verified WHERE id = :id")
    suspend fun setVerified(id: String, verified: Boolean)

    @Query("SELECT ephemeralSeconds FROM threads WHERE id = :id")
    suspend fun ephemeralSeconds(id: String): Long?

    /** Contact appairé avant Olm (ancien chiffrement) : conversation archivée. */
    @Query("SELECT EXISTS(SELECT 1 FROM peers WHERE threadId = :id AND peerIdentity IS NULL)")
    fun legacyFlow(id: String): Flow<Boolean>

    @Query("DELETE FROM threads WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM threads WHERE id = :id")
    suspend fun thread(id: String): ThreadEntity?

    @Query("UPDATE threads SET kind = :kind WHERE id = :id")
    suspend fun setKind(id: String, kind: Int)

    /** Fils de contact chiffrés par Olm : les seuls qu'on peut inviter dans un groupe. */
    @Query("SELECT t.* FROM threads t JOIN peers p ON p.threadId = t.id WHERE p.peerIdentity IS NOT NULL AND t.kind = 0 ORDER BY t.title COLLATE NOCASE")
    fun olmContactsFlow(): Flow<List<ThreadEntity>>
}

@Dao
interface MessageDao {
    /** Date du message le plus récent, tous fils confondus (espace factice). */
    @Query("SELECT MAX(time) FROM messages")
    suspend fun newestTime(): Long?

    /** Date du dernier message de [sender] dans le fil (lignes système de rejet). */
    @Query("SELECT MAX(time) FROM messages WHERE threadId = :threadId AND sender = :sender")
    suspend fun lastTimeFrom(threadId: String, sender: String): Long?

    @Query("SELECT * FROM messages WHERE threadId = :threadId ORDER BY time ASC")
    fun messagesFlow(threadId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: String): MessageEntity?

    /** Suppression demandée par l'auteur : seulement ses propres messages, dans ce fil. */
    @Query("DELETE FROM messages WHERE threadId = :threadId AND sender = :sender AND id IN (:ids)")
    suspend fun deleteFrom(threadId: String, sender: String, ids: List<String>): Int

    @Query("DELETE FROM messages WHERE threadId = :threadId")
    suspend fun deleteThread(threadId: String)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(m: MessageEntity)

    /** Message reçu : un doublon (même identifiant) est ignoré. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(m: MessageEntity): Long

    /** Accusé de réception : ne fait jamais reculer un statut (lu reste lu). */
    @Query("UPDATE messages SET status = :status WHERE id = :id AND sender = 'me' AND status < :status")
    suspend fun raiseStatus(id: String, status: Int)

    @Query("UPDATE messages SET status = :status WHERE id = :id")
    suspend fun setStatus(id: String, status: Int)

    @Query("UPDATE messages SET status = 3 WHERE threadId = :threadId AND sender != 'me' AND status < 3")
    suspend fun markThreadRead(threadId: String)

    /** Messages reçus de mon contact, pas encore lus (pour les accusés de lecture). */
    @Query("SELECT id FROM messages WHERE threadId = :threadId AND sender = 'peer' AND status < 3")
    suspend fun unreadFromPeers(threadId: String): List<String>

    /** Messages éphémères arrivés à échéance (effacés pour de bon grâce à secure_delete). */
    @Query("DELETE FROM messages WHERE expiresAt IS NOT NULL AND expiresAt <= :now")
    suspend fun purgeExpired(now: Long): Int
}

@Dao
interface KvDao {
    @Query("SELECT value FROM kv WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Query("SELECT value FROM kv WHERE `key` = :key")
    fun flow(key: String): Flow<String?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: KvEntity)
}

@Dao
interface PairingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertInvite(i: InviteEntity)
    @Query("SELECT * FROM invites") fun invitesFlow(): Flow<List<InviteEntity>>
    @Query("SELECT * FROM invites WHERE id = :id") suspend fun invite(id: String): InviteEntity?
    @Query("DELETE FROM invites WHERE id = :id") suspend fun deleteInvite(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertOutRequest(r: OutRequestEntity)
    @Query("SELECT * FROM requests_out ORDER BY createdAt DESC") fun outRequestsFlow(): Flow<List<OutRequestEntity>>
    @Query("DELETE FROM requests_out WHERE id = :id") suspend fun deleteOutRequest(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertInRequest(r: InRequestEntity)
    @Query("SELECT * FROM requests_in ORDER BY receivedAt DESC") fun inRequestsFlow(): Flow<List<InRequestEntity>>
    @Query("SELECT * FROM requests_in WHERE id = :id") suspend fun inRequest(id: String): InRequestEntity?
    @Query("DELETE FROM requests_in WHERE id = :id") suspend fun deleteInRequest(id: String)
    @Query("DELETE FROM requests_in WHERE inviteId = :inviteId") suspend fun deleteInRequestsFor(inviteId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertPeer(p: PeerEntity)
    @Query("SELECT * FROM peers") fun peersFlow(): Flow<List<PeerEntity>>
    @Query("SELECT * FROM peers WHERE threadId = :threadId") suspend fun peer(threadId: String): PeerEntity?
    @Query("DELETE FROM peers WHERE threadId = :threadId") suspend fun deletePeer(threadId: String)
    /** Contacts chiffrés par Olm, du plus récent au plus ancien (codes de reconnaissance de groupe). */
    @Query("SELECT * FROM peers WHERE peerIdentity IS NOT NULL ORDER BY createdAt DESC") suspend fun olmPeers(): List<PeerEntity>
    @Query("UPDATE peers SET olmSession = :pickle WHERE threadId = :threadId") suspend fun saveSession(threadId: String, pickle: ByteArray)

    /** Invitations et demandes expirées. Une demande reçue disparaît avec son invitation. */
    @Query("DELETE FROM invites WHERE expiresAt <= :now") suspend fun purgeInvites(now: Long)
    @Query("DELETE FROM requests_out WHERE expiresAt <= :now") suspend fun purgeOutRequests(now: Long)
    @Query("DELETE FROM requests_in WHERE inviteId NOT IN (SELECT id FROM invites)") suspend fun purgeOrphanInRequests()
}

@Dao
interface OlmDao {
    @Query("SELECT pickle FROM olm_account WHERE id = 0") suspend fun account(): ByteArray?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveAccount(a: OlmAccountEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM seen_blobs WHERE hash = :hash)") suspend fun seen(hash: String): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun markSeen(s: SeenBlobEntity)
    @Query("DELETE FROM seen_blobs WHERE at < :before") suspend fun purgeSeen(before: Long)
}

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(o: OutboxEntity)
    @Query("SELECT * FROM outbox ORDER BY createdAt") fun flow(): Flow<List<OutboxEntity>>
    @Query("DELETE FROM outbox WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM outbox WHERE box = :box") suspend fun deleteForBox(box: ByteArray)
    @Query("DELETE FROM outbox WHERE messageId = :messageId") suspend fun deleteForMessage(messageId: String)
    @Query("SELECT * FROM outbox") suspend fun all(): List<OutboxEntity>
}

@Dao
interface GroupDao {
    @Query("SELECT * FROM `groups` WHERE id = :id") suspend fun group(id: String): GroupEntity?
    @Query("SELECT * FROM `groups` WHERE id = :id") fun groupFlow(id: String): Flow<GroupEntity?>
    /** Groupes dont je reçois les messages : leurs boîtes sont surveillées. */
    @Query("SELECT * FROM `groups` WHERE state = 0") fun activeGroupsFlow(): Flow<List<GroupEntity>>
    @Query("SELECT * FROM `groups`") fun allGroupsFlow(): Flow<List<GroupEntity>>
    @Query("SELECT * FROM group_members") fun allMembersFlow(): Flow<List<GroupMemberEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertGroup(g: GroupEntity)

    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY rank") suspend fun members(groupId: String): List<GroupMemberEntity>
    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY rank") fun membersFlow(groupId: String): Flow<List<GroupMemberEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMember(m: GroupMemberEntity)
    @Query("UPDATE group_members SET localName = :name WHERE groupId = :groupId AND rank = :rank")
    suspend fun setLocalName(groupId: String, rank: Int, name: String?)
    @Query("UPDATE group_members SET `left` = 1 WHERE groupId = :groupId AND rank = :rank") suspend fun markLeft(groupId: String, rank: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertInvite(i: GroupInviteEntity)
    @Query("SELECT * FROM group_invites WHERE groupId = :groupId AND threadId = :threadId")
    suspend fun invite(groupId: String, threadId: String): GroupInviteEntity?
    @Query("SELECT * FROM group_invites WHERE threadId = :threadId AND outgoing = 0 ORDER BY at DESC")
    fun incomingInvitesFlow(threadId: String): Flow<List<GroupInviteEntity>>
    @Query("SELECT * FROM group_invites WHERE groupId = :groupId AND outgoing = 1 ORDER BY at")
    fun outgoingInvitesFlow(groupId: String): Flow<List<GroupInviteEntity>>
    @Query("SELECT * FROM group_invites WHERE groupId = :groupId AND outgoing = 1")
    suspend fun outgoingInvites(groupId: String): List<GroupInviteEntity>
    @Query("DELETE FROM group_invites WHERE groupId = :groupId AND threadId = :threadId") suspend fun deleteInvite(groupId: String, threadId: String)
    @Query("DELETE FROM group_invites WHERE groupId = :groupId") suspend fun deleteInvitesOf(groupId: String)
    @Query("DELETE FROM group_invites WHERE threadId = :threadId") suspend fun deleteInvitesWith(threadId: String)
    @Query("UPDATE group_members SET contactThreadId = NULL WHERE contactThreadId = :threadId") suspend fun forgetContact(threadId: String)

    /** Sessions entrantes d'un membre, de la plus récente à la plus ancienne. */
    @Query("SELECT * FROM group_sessions WHERE groupId = :groupId AND rank = :rank ORDER BY at DESC")
    suspend fun sessions(groupId: String, rank: Int): List<GroupSessionEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSession(s: GroupSessionEntity)
    @Query("UPDATE `groups` SET outboundSession = :pickle, outboundCount = :count, outboundAt = :at WHERE id = :groupId")
    suspend fun saveOutbound(groupId: String, pickle: ByteArray?, count: Int, at: Long?)
}

@Dao
interface AttachmentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(a: AttachmentEntity)

    @Query("SELECT * FROM attachments WHERE messageId = :messageId")
    suspend fun get(messageId: String): AttachmentEntity?

    @Query("SELECT data FROM attachments WHERE messageId = :messageId")
    suspend fun data(messageId: String): ByteArray?

    @Query("SELECT messageId, state, bucket, length, width, height, kind, durationMs, waveform FROM attachments WHERE threadId = :threadId")
    fun metaForThreadFlow(threadId: String): Flow<List<AttachmentMeta>>

    @Query("SELECT messageId, state, bucket, length, width, height, kind, durationMs, waveform FROM attachments WHERE threadId = :threadId")
    suspend fun metaForThread(threadId: String): List<AttachmentMeta>

    /** Médias d'une conversation (galerie), du plus récent au plus ancien. */
    @Query(
        "SELECT a.messageId, a.threadId, a.kind, a.state, a.width, a.height, a.length, a.durationMs, m.time, m.sender = 'me' AS mine " +
            "FROM attachments a JOIN messages m ON m.id = a.messageId WHERE a.threadId = :threadId ORDER BY m.time DESC"
    )
    fun mediaFlow(threadId: String): Flow<List<MediaItem>>

    /** Médias de toutes les conversations (onglet global). */
    @Query(
        "SELECT a.messageId, a.threadId, a.kind, a.state, a.width, a.height, a.length, a.durationMs, m.time, m.sender = 'me' AS mine " +
            "FROM attachments a JOIN messages m ON m.id = a.messageId ORDER BY m.time DESC"
    )
    fun allMediaFlow(): Flow<List<MediaItem>>

    @Query("SELECT messageId, state, bucket, length, width, height, kind, durationMs, waveform FROM attachments WHERE state = :state")
    suspend fun inState(state: Int): List<AttachmentMeta>

    @Query("UPDATE attachments SET state = :state, updatedAt = :at WHERE messageId = :messageId")
    suspend fun setState(messageId: String, state: Int, at: Long)

    @Query("UPDATE attachments SET data = :data, state = :state, updatedAt = :at WHERE messageId = :messageId")
    suspend fun setData(messageId: String, data: ByteArray, state: Int, at: Long)

    @Query("UPDATE attachments SET data = :data WHERE messageId = :messageId")
    suspend fun setDataOnly(messageId: String, data: ByteArray)

    @Query("UPDATE attachments SET data = NULL WHERE messageId = :messageId")
    suspend fun clearData(messageId: String)

    /** Nouvelle boîte et nouvelle clé pour un nouvel essai d'envoi. */
    @Query("UPDATE attachments SET secret = :secret, epoch = :epoch, `key` = :key, bucket = :bucket, state = :state, updatedAt = :at WHERE messageId = :messageId")
    suspend fun reseal(messageId: String, secret: ByteArray, epoch: Long, key: ByteArray, bucket: Int, state: Int, at: Long)

    /** Photos dont le message n'existe plus (message éphémère expiré) : effacées (secure_delete). */
    @Query("DELETE FROM attachments WHERE messageId NOT IN (SELECT id FROM messages)")
    suspend fun purgeOrphanRows(): Int

    @Query("DELETE FROM attachment_parts WHERE messageId NOT IN (SELECT messageId FROM attachments)")
    suspend fun purgeOrphanParts(): Int

    /** Pièces jointes dont le message a disparu, avec leurs parts. */
    @Transaction
    suspend fun purgeOrphans(): Int = purgeOrphanRows().also { purgeOrphanParts() }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPart(p: AttachmentPartEntity)

    @Query("SELECT * FROM attachment_parts WHERE messageId = :messageId AND kind = :kind ORDER BY idx")
    suspend fun parts(messageId: String, kind: Int): List<AttachmentPartEntity>

    @Query("DELETE FROM attachment_parts WHERE messageId = :messageId AND kind = :kind")
    suspend fun deleteParts(messageId: String, kind: Int)
}
