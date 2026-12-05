// SPDX-License-Identifier: MIT
package app.calc.scientific.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ThreadVerifyTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    private val dao = db.threadDao()

    @After fun close() = db.close()

    @Test fun marquer_puis_retirer_la_verification() = runBlocking {
        dao.insertIfAbsent(ThreadEntity("a", "Lézard alpin"))
        dao.insertIfAbsent(ThreadEntity("b", "Poulpe vigilant"))
        dao.setVerified("a", true)
        assertTrue(dao.thread("a")!!.verified)
        assertFalse(dao.thread("b")!!.verified)
        dao.setVerified("a", false)
        assertFalse(dao.thread("a")!!.verified)
        assertEquals("Lézard alpin", dao.thread("a")!!.title)
    }
}
