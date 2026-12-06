// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.ChatRepository
import app.calc.scientific.data.THREAD_BROADCAST
import app.calc.scientific.net.MeshClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Listes de diffusion : un message, un envoi chiffré par destinataire, rangé dans la liste seulement. */
@RunWith(AndroidJUnit4::class)
class BroadcastOnDeviceTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mesh = MeshClient(scope, offline = true)
    private val repo = ChatRepository(db, scope)
    private val post = PostOffice(db, scope, mesh, repo, null, ByteArray(32) { 7 })

    @After fun close() { post.close(); scope.cancel(); db.close() }

    @Test fun une_diffusion_part_chez_chaque_destinataire() = runBlocking {
        post.start(); mesh.start()
        val a = post.createLocalContact(true)
        val b = post.createLocalContact(false)
        val list = post.createBroadcast("Amis", listOf(a, b))
        assertEquals(THREAD_BROADCAST, db.threadDao().thread(list)!!.kind)
        assertEquals(2, db.threadDao().summariesFlow().first().first { it.id == list }.memberCount)

        post.send(list, "Fête samedi")
        assertEquals(1, db.messageDao().messagesFlow(list).first().size)
        // Rien dans les conversations privées : la réponse de chacun y arrivera.
        assertTrue(db.messageDao().messagesFlow(a).first().isEmpty())
        val sent = withTimeout(10_000) {
            var m = db.messageDao().messagesFlow(list).first().single()
            while (m.status < 1) { delay(100); m = db.messageDao().messagesFlow(list).first().single() }
            m
        }
        assertEquals("Fête samedi", sent.body)
    }

    @Test fun supprimer_un_contact_le_retire_des_listes() = runBlocking {
        post.start()
        val a = post.createLocalContact(true)
        val b = post.createLocalContact(true)
        val list = post.createBroadcast("Amis", listOf(a, b))
        assertNull(post.deleteContact(a))
        assertEquals(listOf(b), db.broadcastDao().members(list))
    }

    @Test fun supprimer_la_liste() = runBlocking {
        post.start()
        val a = post.createLocalContact(true)
        val list = post.createBroadcast("Amis", listOf(a))
        post.send(list, "x")
        post.deleteBroadcast(list)
        assertNull(db.threadDao().thread(list))
        assertTrue(db.broadcastDao().members(list).isEmpty())
        assertTrue(db.messageDao().messagesFlow(list).first().isEmpty())
        // Le contact reste.
        assertEquals(a, db.threadDao().thread(a)!!.id)
    }
}
