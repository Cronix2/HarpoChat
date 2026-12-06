// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        ThreadEntity::class, MessageEntity::class, KvEntity::class,
        InviteEntity::class, OutRequestEntity::class, InRequestEntity::class, PeerEntity::class, OutboxEntity::class,
        OlmAccountEntity::class, SeenBlobEntity::class,
        GroupEntity::class, GroupMemberEntity::class, GroupInviteEntity::class, GroupSessionEntity::class,
        AttachmentEntity::class, AttachmentPartEntity::class
    ],
    version = 10,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun threadDao(): ThreadDao
    abstract fun messageDao(): MessageDao
    abstract fun kvDao(): KvDao
    abstract fun pairingDao(): PairingDao
    abstract fun outboxDao(): OutboxDao
    abstract fun olmDao(): OlmDao
    abstract fun groupDao(): GroupDao
    abstract fun attachmentDao(): AttachmentDao

    companion object {
        /** Nom de fichier neutre. */
        const val FILE_NAME = "calc_cache.db"

        @Volatile private var nativeLoaded = false

        /** v3 : ajout de contacts et acheminement par le mesh. Conversations et réglages conservés. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `invites` (`id` TEXT NOT NULL, `secret` BLOB NOT NULL, `expiresAt` INTEGER NOT NULL, `inPerson` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `requests_out` (`id` TEXT NOT NULL, `secret` BLOB NOT NULL, `ePrivate` BLOB NOT NULL, `ePublic` BLOB NOT NULL, `kB` BLOB NOT NULL, `sas` TEXT NOT NULL, `inPerson` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `requests_in` (`id` TEXT NOT NULL, `inviteId` TEXT NOT NULL, `ePublic` BLOB NOT NULL, `kB` BLOB NOT NULL, `name` TEXT NOT NULL, `sas` TEXT NOT NULL, `receivedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `peers` (`threadId` TEXT NOT NULL, `boxOut` BLOB NOT NULL, `boxIn` BLOB NOT NULL, `keyOut` BLOB NOT NULL, `keyIn` BLOB NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`threadId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `outbox` (`id` TEXT NOT NULL, `box` BLOB NOT NULL, `blob` BLOB NOT NULL, `messageId` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            }
        }

        /**
         * v4 : chiffrement Olm. Les contacts existants gardent l'ancien chiffrement (colonnes Olm
         * nulles). Les demandes en attente, au format précédent, ne peuvent plus aboutir : elles
         * sont retirées, et l'invitation est à refaire.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `peers` ADD COLUMN `peerIdentity` BLOB")
                db.execSQL("ALTER TABLE `peers` ADD COLUMN `olmSession` BLOB")
                db.execSQL("DROP TABLE IF EXISTS `requests_in`")
                db.execSQL("CREATE TABLE IF NOT EXISTS `requests_in` (`id` TEXT NOT NULL, `inviteId` TEXT NOT NULL, `ePublic` BLOB NOT NULL, `kB` BLOB NOT NULL, `identityKey` BLOB NOT NULL, `oneTimeKey` BLOB NOT NULL, `name` TEXT NOT NULL, `sas` TEXT NOT NULL, `receivedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("DELETE FROM `requests_out`")
                db.execSQL("CREATE TABLE IF NOT EXISTS `olm_account` (`id` INTEGER NOT NULL, `pickle` BLOB NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `seen_blobs` (`hash` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`hash`))")
            }
        }

        /** v5 : groupes. Les fils existants deviennent des fils de contact. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `threads` ADD COLUMN `kind` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS `groups` (`id` TEXT NOT NULL, `isAdmin` INTEGER NOT NULL, `adminThreadId` TEXT, `myRank` INTEGER NOT NULL, `signingSeed` BLOB NOT NULL, `generation` INTEGER NOT NULL, `secret` BLOB NOT NULL, `prevSecret` BLOB, `prevUntil` INTEGER, `nextRank` INTEGER NOT NULL, `state` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `group_members` (`groupId` TEXT NOT NULL, `rank` INTEGER NOT NULL, `signingKey` BLOB NOT NULL, `contactThreadId` TEXT, `localName` TEXT, `left` INTEGER NOT NULL, PRIMARY KEY(`groupId`, `rank`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `group_invites` (`groupId` TEXT NOT NULL, `threadId` TEXT NOT NULL, `outgoing` INTEGER NOT NULL, `name` TEXT NOT NULL, `memberCount` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`groupId`, `threadId`))")
            }
        }

        /** v6 : messages de groupe (sessions Megolm). */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `outboundSession` BLOB")
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `outboundCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `outboundAt` INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS `group_sessions` (`groupId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `rank` INTEGER NOT NULL, `pickle` BLOB NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`groupId`, `sessionId`))")
            }
        }

        /** v7 : photos (pièces jointes). */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `attachments` (`messageId` TEXT NOT NULL, `threadId` TEXT NOT NULL, `secret` BLOB NOT NULL, `epoch` INTEGER NOT NULL, `key` BLOB NOT NULL, `bucket` INTEGER NOT NULL, `length` INTEGER NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `state` INTEGER NOT NULL, `data` BLOB, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`messageId`))")
            }
        }

        /** Vocaux : sorte de pièce jointe, durée et forme d'onde (les photos existantes restent des photos). */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `attachments` ADD COLUMN `kind` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `attachments` ADD COLUMN `durationMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `attachments` ADD COLUMN `waveform` BLOB")
            }
        }

        /** Vidéos : parts des pièces jointes de plus de 1 Mio, et morceaux scellés gardés pendant l'envoi. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `attachment_parts` (`messageId` TEXT NOT NULL, `kind` INTEGER NOT NULL, `idx` INTEGER NOT NULL, `data` BLOB NOT NULL, PRIMARY KEY(`messageId`, `kind`, `idx`))")
            }
        }

        /** Transfert du rôle d'administrateur : rang de l'administrateur et offre en cours. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `adminRank` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `transferOffer` INTEGER NOT NULL DEFAULT -1")
            }
        }

        /**
         * Ouvre la base chiffrée avec [key] (32 octets issus du coffre).
         * Appelé uniquement au déverrouillage ; la base est fermée au verrouillage.
         */
        fun open(ctx: Context, key: ByteArray): AppDatabase {
            if (!nativeLoaded) {
                System.loadLibrary("sqlcipher")
                nativeLoaded = true
            }
            return Room.databaseBuilder(ctx.applicationContext, AppDatabase::class.java, FILE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(key))
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        // Les lignes supprimées sont écrasées par des zéros, pas juste « libérées ».
                        db.query("PRAGMA secure_delete = ON").use { it.moveToFirst() }
                    }
                })
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }
}
