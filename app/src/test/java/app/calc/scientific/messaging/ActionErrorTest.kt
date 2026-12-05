// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class ActionErrorTest {
    @Test fun succes_rien_a_afficher() = runBlocking {
        var ran = false
        assertNull(actionError { ran = true })
        assertEquals(true, ran)
    }

    @Test fun echec_un_message() = runBlocking {
        assertEquals(ACTION_FAILED, actionError { throw IllegalStateException("session fermée") })
    }

    @Test fun annulation_repasse() = runBlocking {
        try {
            actionError { throw CancellationException("verrouillage") }
            fail("l'annulation doit remonter")
        } catch (e: CancellationException) {
            // attendu
        }
    }
}
