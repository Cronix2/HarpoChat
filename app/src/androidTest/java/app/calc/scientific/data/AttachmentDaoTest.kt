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
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttachmentDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    private val dao = db.attachmentDao()

    @After fun close() = db.close()

    private fun att(id: String, data: ByteArray? = null, state: Int = ATT_REMOTE) =
        AttachmentEntity(id, "fil", ByteArray(32) { 1 }, 20_000, ByteArray(32) { 2 }, 1, 340_000, 1600, 1200, state, data, 0)

    @Test fun une_photo_effacee_avec_son_message() = runBlocking {
        db.messageDao().insert(MessageEntity("m1", "fil", "me", "Photo", 1, 0, expiresAt = 10))
        db.messageDao().insert(MessageEntity("m2", "fil", "me", "Photo", 1, 0))
        dao.insert(att("m1", ByteArray(1000) { 7 }))
        dao.insert(att("m2", ByteArray(10) { 8 }))
        db.messageDao().purgeExpired(now = 20)
        dao.purgeOrphans()
        assertNull(dao.get("m1"))
        assertNotNull(dao.get("m2"))
    }

    @Test fun etats_et_donnees() = runBlocking {
        db.messageDao().insert(MessageEntity("m1", "fil", "peer", "Photo", 1, 2))
        dao.insert(att("m1"))
        assertNull(dao.data("m1"))
        dao.setData("m1", ByteArray(5) { 3 }, ATT_READY, 9)
        assertArrayEquals(ByteArray(5) { 3 }, dao.data("m1"))
        val meta = dao.metaForThread("fil").single()
        assertEquals(ATT_READY, meta.state)
        assertEquals(1600, meta.width)
        dao.setState("m1", ATT_DOWNLOAD_FAILED, 10)
        assertEquals(listOf("m1"), dao.inState(ATT_DOWNLOAD_FAILED).map { it.messageId })
    }

    @Test fun un_vocal_garde_sa_sorte_sa_duree_et_sa_forme_d_onde() = runBlocking {
        db.messageDao().insert(MessageEntity("v1", "fil", "peer", "Message vocal", 1, 2))
        dao.insert(AttachmentEntity("v1", "fil", ByteArray(32), 20_000, ByteArray(32), 0, 90_000, 0, 0, ATT_REMOTE, null, 0, KIND_VOICE, 30_000, ByteArray(32) { 9 }))
        val meta = dao.metaForThread("fil").single()
        assertEquals(KIND_VOICE, meta.kind)
        assertEquals(30_000, meta.durationMs)
        assertArrayEquals(ByteArray(32) { 9 }, meta.waveform)
        // Une photo garde la sorte par défaut.
        db.messageDao().insert(MessageEntity("p1", "fil", "peer", "Photo", 1, 2))
        dao.insert(att("p1"))
        assertEquals(KIND_PHOTO, dao.get("p1")!!.kind)
    }
}
