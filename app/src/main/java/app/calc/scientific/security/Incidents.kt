// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import app.calc.scientific.data.KvDao
import app.calc.scientific.data.KvEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Une erreur rattrapée : où, de quel type, un détail court, combien de fois de suite. */
data class Incident(val time: Long, val where: String, val kind: String, val detail: String, val count: Int = 1)

/**
 * Journal des incidents (décision du porteur du projet, 2026-12-06) : les erreurs rattrapées en
 * silence, consultables dans Réglages pour comprendre un souci, sans rien envoyer sur le réseau.
 *
 * - Jamais de contenu : le lieu, le type d'erreur et son message, raccourci, sans suite hexadécimale
 *   ni base64 longue (clés, identifiants).
 * - Les [MAX] dernières lignes ; une erreur identique à la précédente augmente son compteur.
 */
object IncidentLog {
    const val MAX = 50
    const val DETAIL_MAX = 120
    private val HEX = Regex("\\b[0-9a-fA-F]{16,}\\b")
    private val B64 = Regex("[A-Za-z0-9+/=_-]{32,}")

    fun of(time: Long, where: String, t: Throwable): Incident =
        Incident(time, clean(where), t.javaClass.simpleName.ifEmpty { "Erreur" }, detail(t.message.orEmpty()))

    private fun clean(s: String) = s.replace(Regex("[\\t\\r\\n]+"), " ").trim()

    private fun detail(message: String): String =
        clean(message).replace(HEX, "…").replace(B64, "…").take(DETAIL_MAX)

    fun append(log: List<Incident>, i: Incident): List<Incident> {
        val last = log.lastOrNull()
        val next = if (last != null && last.where == i.where && last.kind == i.kind && last.detail == i.detail) {
            log.dropLast(1) + last.copy(time = i.time, count = last.count + 1)
        } else log + i
        return next.takeLast(MAX)
    }

    fun encode(log: List<Incident>): String =
        log.joinToString("\n") { listOf(it.time, it.count, clean(it.where), clean(it.kind), clean(it.detail)).joinToString("\t") }

    fun decode(text: String?): List<Incident> = text.orEmpty().lineSequence().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size != 5) return@mapNotNull null
        val time = f[0].toLongOrNull() ?: return@mapNotNull null
        val count = f[1].toIntOrNull() ?: return@mapNotNull null
        Incident(time, f[2], f[3], f[4], count)
    }.toList()

    /** Texte à copier : versions, puis une ligne par incident, du plus ancien au plus récent. */
    fun report(log: List<Incident>, appVersion: String, coreVersion: String, zone: TimeZone = TimeZone.getDefault()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).apply { timeZone = zone }
        val lines = log.map { i ->
            val times = if (i.count > 1) " ×${i.count}" else ""
            "${fmt.format(Date(i.time))}  ${i.where}  ${i.kind}$times  ${i.detail}".trimEnd()
        }
        return (listOf("Version $appVersion, noyau $coreVersion") + lines).joinToString("\n")
    }
}

/**
 * Point d'entrée des incidents, pour tout le processus (interface et service d'arrière-plan).
 *
 * App verrouillée, rien ne peut être écrit : la base est fermée, et un fichier en clair trahirait
 * l'autre espace. Les incidents attendent donc en mémoire, puis la session du vrai code les range
 * dans sa base chiffrée. L'espace factice ne s'y branche jamais.
 */
object Incidents {
    private val pending = ArrayList<Incident>()
    private var sink: ((Incident) -> Unit)? = null

    fun record(where: String, t: Throwable, now: Long = System.currentTimeMillis()) {
        val i = IncidentLog.of(now, where, t)
        val target = synchronized(this) {
            sink ?: run {
                val merged = IncidentLog.append(pending, i)
                pending.clear(); pending.addAll(merged)
                null
            }
        }
        target?.invoke(i)
    }

    /** Branche la session : les incidents en attente lui sont remis, les suivants aussi. */
    fun attach(to: (Incident) -> Unit) {
        val waiting = synchronized(this) {
            sink = to
            pending.toList().also { pending.clear() }
        }
        waiting.forEach(to)
    }

    fun detach() = synchronized(this) { sink = null }

    /** Effacement de tout : rien ne survit, pas même en mémoire. */
    fun clear() = synchronized(this) { pending.clear(); sink = null }
}

/** Le journal rangé dans la base chiffrée (table kv). */
class IncidentStore(private val kv: KvDao) {
    private val mutex = Mutex()

    val log: Flow<List<Incident>> = kv.flow(KEY).map { IncidentLog.decode(it) }

    suspend fun add(i: Incident) = mutex.withLock {
        val log = IncidentLog.append(IncidentLog.decode(kv.get(KEY)), i)
        kv.put(KvEntity(KEY, IncidentLog.encode(log)))
    }

    suspend fun clear() = mutex.withLock { kv.put(KvEntity(KEY, "")) }

    private companion object {
        const val KEY = "incident_log"
    }
}
