// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.data.KIND_PHOTO
import app.calc.scientific.data.KIND_VIDEO
import app.calc.scientific.data.KIND_VOICE
import app.calc.scientific.data.MediaItem
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** Galerie des médias : rangement par mois, photos et vidéos d'un côté, vocaux de l'autre. */
object MediaGallery {
    data class Section(val label: String, val items: List<MediaItem>)

    fun visual(items: List<MediaItem>) = items.filter { it.kind == KIND_PHOTO || it.kind == KIND_VIDEO }

    fun voices(items: List<MediaItem>) = items.filter { it.kind == KIND_VOICE }

    /** Sections par mois, du plus récent au plus ancien : « Ce mois-ci », « Novembre », « Décembre 2025 ». */
    fun sections(items: List<MediaItem>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Section> {
        val current = month(now, zone)
        return items.sortedByDescending { it.time }
            .groupBy { month(it.time, zone) }
            .map { (m, list) -> Section(label(m, current), list) }
    }

    private fun month(t: Long, zone: ZoneId) = YearMonth.from(Instant.ofEpochMilli(t).atZone(zone))

    private fun label(m: YearMonth, current: YearMonth): String {
        if (m == current) return "Ce mois-ci"
        val name = m.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.FRENCH).replaceFirstChar { it.titlecase(Locale.FRENCH) }
        return if (m.year == current.year) name else "$name ${m.year}"
    }
}
