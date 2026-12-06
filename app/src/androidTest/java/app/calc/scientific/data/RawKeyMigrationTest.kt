// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Random

/** Base chiffrée à l'ancienne (phrase de passe étirée par SQLCipher), passée en clé brute sans rien perdre. */
@RunWith(AndroidJUnit4::class)
class RawKeyMigrationTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "raw-key-test.db"
    private val key = ByteArray(32).also { Random(4).nextBytes(it) }

    init { System.loadLibrary("sqlcipher") }

    @After fun clean() { ctx.deleteDatabase(name) }

    @Test fun ancienne_base_rouverte_en_cle_brute() = runBlocking {
        ctx.deleteDatabase(name)
        Room.databaseBuilder(ctx, AppDatabase::class.java, name).openHelperFactory(SupportOpenHelperFactory(key.copyOf())).build().apply {
            messageDao().insert(MessageEntity("m1", "fil", "me", "Avant la migration", 1, 1))
            close()
        }
        val db = AppDatabase.open(ctx, key.copyOf(), name)
        try {
            assertEquals("Avant la migration", db.messageDao().messagesFlow("fil").first().single().body)
        } finally {
            db.close()
        }
        // Rouverte en clé brute : elle s'ouvre sans conversion.
        assertTrue(AppDatabase.opensWithRawKey(ctx, key.copyOf(), name))
        val again = AppDatabase.open(ctx, key.copyOf(), name)
        try {
            assertEquals(1, again.messageDao().messagesFlow("fil").first().size)
        } finally {
            again.close()
        }
    }

    @Test fun base_neuve_directement_en_cle_brute() = runBlocking {
        ctx.deleteDatabase(name)
        AppDatabase.open(ctx, key.copyOf(), name).apply { openHelper.writableDatabase; close() }
        assertTrue(AppDatabase.opensWithRawKey(ctx, key.copyOf(), name))
    }
}
