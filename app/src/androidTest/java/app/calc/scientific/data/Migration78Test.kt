// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration78Test {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-7-8-test.db"

    @Test fun une_photo_existante_reste_une_photo() = runBlocking {
        ctx.deleteDatabase(name)
        // Base à jour, puis table des pièces jointes ramenée à sa forme de la version 7.
        Room.databaseBuilder(ctx, AppDatabase::class.java, name).build().apply { openHelper.writableDatabase; close() }
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE attachments")
            // Table des groupes dans sa forme d'avant la version 10.
            db.execSQL("DROP TABLE `groups`")
            db.execSQL("CREATE TABLE IF NOT EXISTS `groups` (`id` TEXT NOT NULL, `isAdmin` INTEGER NOT NULL, `adminThreadId` TEXT, `myRank` INTEGER NOT NULL, `signingSeed` BLOB NOT NULL, `generation` INTEGER NOT NULL, `secret` BLOB NOT NULL, `prevSecret` BLOB, `prevUntil` INTEGER, `nextRank` INTEGER NOT NULL, `state` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `outboundSession` BLOB, `outboundCount` INTEGER NOT NULL DEFAULT 0, `outboundAt` INTEGER, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `attachments` (`messageId` TEXT NOT NULL, `threadId` TEXT NOT NULL, `secret` BLOB NOT NULL, `epoch` INTEGER NOT NULL, `key` BLOB NOT NULL, `bucket` INTEGER NOT NULL, `length` INTEGER NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `state` INTEGER NOT NULL, `data` BLOB, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`messageId`))")
            db.execSQL("INSERT INTO attachments VALUES ('m1', 'fil', x'01', 5, x'02', 1, 3, 1600, 1200, 5, x'070707', 9)")
            db.version = 7
        }
        // Ouverture avec la migration : Room vérifie que le schéma obtenu est exactement celui attendu.
        val db = Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11).build()
        try {
            val a = db.attachmentDao().get("m1")!!
            assertEquals(KIND_PHOTO, a.kind)
            assertEquals(0, a.durationMs)
            assertEquals(1600, a.width)
            assertArrayEquals(byteArrayOf(7, 7, 7), a.data)
        } finally {
            db.close()
            ctx.deleteDatabase(name)
        }
    }
}
