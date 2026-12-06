// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration1011Test {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "migration-10-11-test.db"

    @Test fun un_message_existant_n_est_ni_une_reponse_ni_un_spoiler() = runBlocking {
        ctx.deleteDatabase(name)
        Room.databaseBuilder(ctx, AppDatabase::class.java, name).build().apply { openHelper.writableDatabase; close() }
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE `messages`")
            db.execSQL("CREATE TABLE IF NOT EXISTS `messages` (`id` TEXT NOT NULL, `threadId` TEXT NOT NULL, `sender` TEXT NOT NULL, `body` TEXT NOT NULL, `time` INTEGER NOT NULL, `status` INTEGER NOT NULL, `expiresAt` INTEGER, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_threadId_time` ON `messages` (`threadId`, `time`)")
            db.execSQL("INSERT INTO `messages` (id, threadId, sender, body, time, status) VALUES ('m', 't', 'peer', 'ancien', 5, 2)")
            db.version = 10
        }
        val db = Room.databaseBuilder(ctx, AppDatabase::class.java, name).addMigrations(AppDatabase.MIGRATION_10_11).build()
        try {
            val m = db.messageDao().get("m")!!
            assertEquals("ancien", m.body)
            assertNull(m.replyTo)
            assertFalse(m.spoiler)
            // Table des listes de diffusion créée, vide.
            assertEquals(emptyList<String>(), db.broadcastDao().members("x"))
        } finally {
            db.close()
            ctx.deleteDatabase(name)
        }
    }
}
