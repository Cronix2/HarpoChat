// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Dates d'une conversation : séparateurs de jour et date complète d'un message. */
object ChatDates {
    private val FR = Locale.FRENCH

    private fun cal(t: Long, zone: TimeZone) = Calendar.getInstance(zone, FR).apply { timeInMillis = t }

    /** Numéro de jour local, pour comparer deux instants. */
    private fun dayNumber(t: Long, zone: TimeZone): Long = Math.floorDiv(t + zone.getOffset(t), 86_400_000L)

    fun sameDay(a: Long, b: Long, zone: TimeZone = TimeZone.getDefault()) = dayNumber(a, zone) == dayNumber(b, zone)

    /** « Aujourd'hui », « Hier », le jour de la semaine sur les 7 derniers jours, sinon la date. */
    fun dayLabel(t: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val diff = dayNumber(now, zone) - dayNumber(t, zone)
        return when {
            diff == 0L -> "Aujourd'hui"
            diff == 1L -> "Hier"
            diff in 2..6 -> fmt("EEEE", zone).format(Date(t)).replaceFirstChar { it.titlecase(FR) }
            cal(t, zone).get(Calendar.YEAR) == cal(now, zone).get(Calendar.YEAR) -> fmt("d MMMM", zone).format(Date(t))
            else -> fmt("d MMMM yyyy", zone).format(Date(t))
        }
    }

    /** « dimanche 6 décembre 2026 à 15:03 ». */
    fun full(t: Long, zone: TimeZone = TimeZone.getDefault()): String = fmt("EEEE d MMMM yyyy 'à' HH:mm", zone).format(Date(t))

    private fun fmt(p: String, zone: TimeZone) = SimpleDateFormat(p, FR).apply { timeZone = zone }
}
