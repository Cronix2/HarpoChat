// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration89Test {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-8-9-test.db"

    @Test fun migration_8_9() = runBlocking {
        ctx.deleteDatabase(name)
        Room.databaseBuilder(ctx, AppDatabase::class.java, name).build().apply { openHelper.writableDatabase; close() }
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE attachment_parts")
            // Table des groupes dans sa forme d'avant la version 10.
            db.execSQL("DROP TABLE `groups`")
            db.execSQL("CREATE TABLE IF NOT EXISTS `groups` (`id` TEXT NOT NULL, `isAdmin` INTEGER NOT NULL, `adminThreadId` TEXT, `myRank` INTEGER NOT NULL, `signingSeed` BLOB NOT NULL, `generation` INTEGER NOT NULL, `secret` BLOB NOT NULL, `prevSecret` BLOB, `prevUntil` INTEGER, `nextRank` INTEGER NOT NULL, `state` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `outboundSession` BLOB, `outboundCount` INTEGER NOT NULL DEFAULT 0, `outboundAt` INTEGER, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO attachments (messageId, threadId, secret, epoch, key, bucket, length, width, height, state, data, updatedAt, kind, durationMs, waveform) VALUES ('m1', 'fil', x'01', 5, x'02', 1, 3, 1600, 1200, 5, x'070707', 9, 0, 0, NULL)")
            db.version = 8
        }
        val db = Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11).build()
        try {
            assertArrayEquals(byteArrayOf(7, 7, 7), db.attachmentDao().data("m1"))
            db.attachmentDao().insertPart(AttachmentPartEntity("m1", PART_SEALED, 0, byteArrayOf(1, 2)))
            assertArrayEquals(byteArrayOf(1, 2), db.attachmentDao().parts("m1", PART_SEALED).single().data)
        } finally {
            db.close()
            ctx.deleteDatabase(name)
        }
    }
}
