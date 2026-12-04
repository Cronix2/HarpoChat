// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PhotoDraftTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val face = Face(1f, 2f, 3f, 4f, 0.9f)

    @After fun stop() = scope.cancel()

    @Test fun `la détection remplit les visages du brouillon`() = runBlocking {
        val draft = PhotoDraft<String>(scope) { listOf(face) }
        draft.start("fil", "photo")
        assertEquals(listOf(face), withTimeout(2000) { draft.faces.first { it != null } })
        assertEquals("photo", draft.image)
        assertEquals("fil", draft.threadId)
    }

    @Test fun `clear vide le brouillon et ignore une détection qui finit après`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val draft = PhotoDraft<String>(scope) {
            started.countDown()
            release.await(2, TimeUnit.SECONDS)
            listOf(face).also { finished.countDown() }
        }
        draft.start("fil", "photo")
        started.await(2, TimeUnit.SECONDS)
        draft.clear()
        assertNull(draft.image)
        assertNull(draft.threadId)
        release.countDown()
        finished.await(2, TimeUnit.SECONDS)
        Thread.sleep(100)
        assertNull(draft.faces.value)
    }
}
