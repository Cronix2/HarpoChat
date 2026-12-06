// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import android.app.job.JobScheduler
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Réglage et décompte de l'inactivité, avec les vraies préférences et le vrai JobScheduler (sans effacement). */
@RunWith(AndroidJUnit4::class)
class InactivityOnDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val day = 86_400_000L
    // Date du jour : la vraie tâche quotidienne, programmée par ces tests, peut tourner aussitôt et
    // effacerait réellement l'app si la date de référence était ancienne.
    private val now = System.currentTimeMillis()

    @After fun reset() = Inactivity.setDays(ctx, 0)

    private fun jobs() = ctx.getSystemService(JobScheduler::class.java).allPendingJobs.count { it.service.className.endsWith("InactivityJob") }

    @Test fun delai_depasse_effacement_demande() {
        Inactivity.setDays(ctx, 7, now)
        assertFalse(Inactivity.shouldWipe(ctx, now + 6 * day))
        assertTrue(Inactivity.shouldWipe(ctx, now + 7 * day))
    }

    @Test fun un_deverrouillage_relance_le_decompte() {
        Inactivity.setDays(ctx, 7, now)
        Inactivity.recordUnlock(ctx, now + 5 * day)
        assertFalse(Inactivity.shouldWipe(ctx, now + 10 * day))
        assertTrue(Inactivity.shouldWipe(ctx, now + 12 * day))
    }

    @Test fun tache_quotidienne_programmee_puis_annulee() {
        Inactivity.setDays(ctx, 30)
        assertEquals(1, jobs())
        Inactivity.setDays(ctx, 0, now)
        assertEquals(0, jobs())
        assertFalse(Inactivity.shouldWipe(ctx, now + 400 * day))
    }
}
