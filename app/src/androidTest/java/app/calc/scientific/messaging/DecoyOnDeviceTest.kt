// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.ChatRepository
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Espace factice : garni à la première ouverture, l'envoi marche, rien ne part sur le réseau. */
@RunWith(AndroidJUnit4::class)
class DecoyOnDeviceTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mesh = MeshClient(scope, offline = true)
    private val repo = ChatRepository(db, scope)
    private val post = PostOffice(db, scope, mesh, repo, null, ByteArray(32) { 7 })

    @After fun close() { post.close(); scope.cancel(); db.close() }

    @Test fun garni_une_fois_puis_envoi_sans_reseau() = runBlocking {
        post.start(); mesh.start()
        val now = System.currentTimeMillis()
        Decoy.prepare(post, db, now)
        val threads = db.threadDao().summariesFlow().first()
        assertEquals(4, threads.size)
        assertTrue(threads.all { it.peerIdentity != null && !it.legacy })
        // Une seconde ouverture ne regarnit pas.
        Decoy.prepare(post, db, now + 60_000)
        assertEquals(4, db.threadDao().summariesFlow().first().size)
        // L'état affiché est celui d'un lien ordinaire.
        assertEquals(app.calc.scientific.data.NetworkStatus.Phase.ONLINE, mesh.status.value.phase)

        val t = threads.first().id
        post.send(t, "Bonjour")
        val sent = withTimeout(10_000) {
            var m = db.messageDao().messagesFlow(t).first().last()
            while (m.status < 1) { delay(100); m = db.messageDao().messagesFlow(t).first().last() }
            m
        }
        assertEquals("Bonjour", sent.body)
        assertEquals(1, sent.status) // envoyé (jamais remis : personne ne répond)
    }

    @Test fun conversations_vieillies_rafraichies() = runBlocking {
        post.start()
        val day = 24 * 3_600_000L
        val old = System.currentTimeMillis() - 10 * day
        Decoy.prepare(post, db, old)
        val before = db.messageDao().newestTime()!!
        Decoy.prepare(post, db, old + 10 * day)
        assertTrue(db.messageDao().newestTime()!! > before + 5 * day)
    }
}
