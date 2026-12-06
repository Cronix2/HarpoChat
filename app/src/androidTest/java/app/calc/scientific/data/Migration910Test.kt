// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration910Test {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-9-10-test.db"

    @Test fun un_groupe_existant_garde_son_administrateur_au_rang_0() = runBlocking {
        ctx.deleteDatabase(name)
        Room.databaseBuilder(ctx, AppDatabase::class.java, name).build().apply { openHelper.writableDatabase; close() }
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE `groups`")
            db.execSQL("CREATE TABLE IF NOT EXISTS `groups` (`id` TEXT NOT NULL, `isAdmin` INTEGER NOT NULL, `adminThreadId` TEXT, `myRank` INTEGER NOT NULL, `signingSeed` BLOB NOT NULL, `generation` INTEGER NOT NULL, `secret` BLOB NOT NULL, `prevSecret` BLOB, `prevUntil` INTEGER, `nextRank` INTEGER NOT NULL, `state` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `outboundSession` BLOB, `outboundCount` INTEGER NOT NULL DEFAULT 0, `outboundAt` INTEGER, PRIMARY KEY(`id`))")
            db.execSQL("INSERT INTO `groups` (id, isAdmin, adminThreadId, myRank, signingSeed, generation, secret, nextRank, state, createdAt) VALUES ('g', 0, 't-admin', 2, x'01', 4, x'02', 0, 0, 9)")
            db.version = 9
        }
        val db = Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11).build()
        try {
            val g = db.groupDao().group("g")!!
            assertEquals(0, g.adminRank)
            assertEquals(-1, g.transferOffer)
            assertEquals("t-admin", g.adminThreadId)
            assertTrue(!g.isAdmin)
        } finally {
            db.close()
            ctx.deleteDatabase(name)
        }
    }
}
