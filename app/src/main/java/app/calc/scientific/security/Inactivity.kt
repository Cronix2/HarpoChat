// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import app.calc.scientific.CalcApp

/**
 * Effacement après une longue inactivité (choix du porteur du projet, 2026-12-05) : si personne
 * n'ouvre l'espace privé pendant [days] jours, tout est effacé comme avec le code d'effacement.
 *
 * Désactivé par défaut. Le délai et la date du dernier déverrouillage (arrondie au jour) sont dans
 * des préférences privées, hors de la base chiffrée : ils doivent être lisibles app verrouillée.
 * Le contrôle a lieu au lancement de l'app et une fois par jour ([InactivityJob]).
 */
object Inactivity {
    /** Délais proposés, en jours (0 : désactivé). */
    val CHOICES = listOf(0, 7, 30, 90)
    private const val DAY_MS = 86_400_000L
    private const val PREFS = "calc_inactivity"
    private const val KEY_DAYS = "days"
    private const val KEY_LAST = "last"
    private const val JOB_ID = 4_821

    fun roundToDay(ms: Long): Long = ms / DAY_MS * DAY_MS

    /** Faut-il effacer ? Jamais si désactivé, sans déverrouillage connu, ou si l'horloge a reculé. */
    fun expired(lastUnlockMs: Long, days: Int, nowMs: Long): Boolean {
        if (days <= 0 || lastUnlockMs <= 0 || nowMs < lastUnlockMs) return false
        return nowMs - lastUnlockMs >= days * DAY_MS
    }

    // ------------------------------------------------------------ préférences

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun days(ctx: Context): Int = prefs(ctx).getInt(KEY_DAYS, 0)

    /** Choisit le délai ; le compte repart d'aujourd'hui, et la tâche quotidienne est (dé)programmée. */
    fun setDays(ctx: Context, days: Int, now: Long = System.currentTimeMillis()) {
        require(days in CHOICES)
        prefs(ctx).edit { putInt(KEY_DAYS, days); putLong(KEY_LAST, roundToDay(now)) }
        schedule(ctx)
    }

    fun recordUnlock(ctx: Context, now: Long = System.currentTimeMillis()) {
        if (days(ctx) > 0) prefs(ctx).edit { putLong(KEY_LAST, roundToDay(now)) }
    }

    fun shouldWipe(ctx: Context, now: Long = System.currentTimeMillis()): Boolean =
        expired(prefs(ctx).getLong(KEY_LAST, 0), days(ctx), now)

    /** Oublié après un effacement (l'app redevient vierge). */
    fun clear(ctx: Context) {
        prefs(ctx).edit { clear() }
        ctx.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
    }

    /** Tâche quotidienne, gardée après un redémarrage, tant que l'option est active. */
    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (days(ctx) <= 0) { js.cancel(JOB_ID); return }
        js.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(ctx, InactivityJob::class.java))
                .setPeriodic(DAY_MS)
                .setPersisted(true)
                .build()
        )
    }
}

/** Contrôle quotidien de l'inactivité, sans ouvrir l'app. */
class InactivityJob : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        (application as CalcApp).appLock.wipeIfInactive()
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
