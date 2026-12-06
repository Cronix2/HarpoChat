// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DropBoxSignalTest {
    @Test fun un_blob_range_reveille_la_session() = runBlocking {
        val drop = DropBox(InstrumentationRegistry.getInstrumentation().targetContext)
        val box = ByteArray(32) { 0x5a }
        val heard = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { DropBox.appended.first() } }
        drop.append(box, ByteArray(40) { 7 })
        heard.await()
        // Nettoyage : rien de ce test ne doit rester dans la boîte de l'app.
        val mine = drop.pending().filter { it.box.contentEquals(box) }
        assertTrue(mine.isNotEmpty())
        mine.forEach(drop::delete)
    }
}
