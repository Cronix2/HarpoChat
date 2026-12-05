// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Random

@RunWith(AndroidJUnit4::class)
class AttachmentStoreTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    @After fun close() = db.close()

    private suspend fun row(id: String, kind: Int) {
        db.messageDao().insert(MessageEntity(id, "fil", "me", "Vidéo", 1, 0))
        db.attachmentDao().insert(AttachmentEntity(id, "fil", ByteArray(32), 0, ByteArray(32), 2, 0, 848, 480, ATT_READY, null, 0, kind))
    }

    private fun bytes(n: Int) = ByteArray(n).also { Random(n.toLong()).nextBytes(it) }

    @Test fun video_de_3_mio_en_parts() = runBlocking {
        row("v", KIND_VIDEO)
        val data = bytes(3 * 1024 * 1024 + 123)
        AttachmentStore.put(db, "v", data)
        assertNull(db.attachmentDao().data("v")) // rien de plus de 1 Mio dans une ligne
        assertEquals(4, db.attachmentDao().parts("v", PART_PLAIN).size)
        assertArrayEquals(data, AttachmentStore.get(db, "v"))
    }

    @Test fun photo_reste_en_ligne() = runBlocking {
        row("p", KIND_PHOTO)
        val data = bytes(400_000)
        AttachmentStore.put(db, "p", data)
        assertArrayEquals(data, db.attachmentDao().data("p"))
        assertTrue(db.attachmentDao().parts("p", PART_PLAIN).isEmpty())
        assertArrayEquals(data, AttachmentStore.get(db, "p"))
    }

    @Test fun suppression_efface_les_parts() = runBlocking {
        row("v", KIND_VIDEO)
        AttachmentStore.put(db, "v", bytes(2 * 1024 * 1024))
        db.attachmentDao().insertPart(AttachmentPartEntity("v", PART_SEALED, 0, byteArrayOf(1)))
        db.messageDao().delete("v")
        db.attachmentDao().purgeOrphans()
        assertNull(db.attachmentDao().get("v"))
        assertTrue(db.attachmentDao().parts("v", PART_PLAIN).isEmpty())
        assertTrue(db.attachmentDao().parts("v", PART_SEALED).isEmpty())
    }

    @Test fun rien_pour_une_piece_jointe_absente() = runBlocking {
        assertNull(AttachmentStore.get(db, "inconnue"))
        row("vide", KIND_VIDEO)
        assertNull(AttachmentStore.get(db, "vide"))
        assertNotNull(db.attachmentDao().get("vide"))
    }
}
