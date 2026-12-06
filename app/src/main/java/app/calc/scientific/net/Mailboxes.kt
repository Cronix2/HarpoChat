// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import app.calc.scientific.security.Incidents
import android.util.Log
import org.corekit.FfiBlob
import org.corekit.FfiHop
import org.corekit.FfiMailboxKeys
import org.corekit.FfiMessage
import org.corekit.FfiNode
import org.corekit.FfiRoute
import org.corekit.FfiSizeClass
import org.corekit.buildAck
import org.corekit.buildFetch
import org.corekit.buildFetchAfter
import org.corekit.buildFetchHead
import org.corekit.attachmentSizes
import org.corekit.buildForward
import org.corekit.buildPut
import org.corekit.buildSubscribe
import org.corekit.buildSubscribeWithToken
import org.corekit.createSurb
import org.corekit.decodeMessage
import org.corekit.epochOf
import org.corekit.forwardRoute
import org.corekit.localDelivery
import org.corekit.mailboxNodes
import org.corekit.randomBytes
import org.corekit.recoverReply
import org.corekit.replyRoute
import org.corekit.sizes
import java.security.MessageDigest
import java.util.PriorityQueue

/** Boîte surveillée : son secret de paire (directionnel) et la date depuis laquelle elle peut contenir du courrier. */
/**
 * Boîte à surveiller. Une boîte [shared] (groupe) n'est jamais acquittée : un ACK la viderait pour
 * tous les membres. Elle est suivie avec un jeton d'abonné ([token], E25) et relevée après le
 * dernier blob lu (E26).
 */
class Watch(val box: ByteArray, val sinceMs: Long, val shared: Boolean = false, val token: ByteArray? = null)

/**
 * Boîtes aux lettres côté téléphone (spec §7, guide d'intégration §7 et §8.3).
 *
 * - **Abonnement** : à chaque connexion, un SUBSCRIBE (3 SURB) par boîte surveillée, par époque
 *   (courante et précédente) et par réplique. Chaque PUSH reçu consomme un SURB : on réabonne.
 * - **Relève** : FETCH des époques depuis la création de la boîte (7 jours au plus), en repli du temps réel.
 * - **Dépôt** : une copie du PUT par réplique (jamais sur sa propre gateway, sauf mesh de test).
 * - **Réception** : déduplication sur le contenu (chaque réplique pousse sa copie), puis ACK à chaque réplique.
 *
 * Rien ne part directement : [nextPacket] fournit le prochain paquet au rythme de Poisson de [MeshClient],
 * par ordre de priorité. Les `recovery` des SURB restent en RAM et meurent avec la connexion.
 */
internal class Mailboxes(
    private val inbound: suspend (box: ByteArray, blob: ByteArray) -> Unit,
    /** Un paquet LARGE attend dans la file : réveille le flux LARGE. */
    private val onLargeQueued: () -> Unit = {}
) {


    /** Contexte de routage de la connexion courante. */
    class Ctx(val nodes: List<FfiNode>, val gateway: ByteArray, val inbox: ByteArray) {
        val dev: Boolean get() = nodes.size < 3
    }

    private enum class Kind { SUBSCRIBE, FETCH, PUT, ACK, PUT_LARGE, FETCH_LARGE, FETCH_HEAD }

    private class Job(
        val kind: Kind,
        val box: ByteArray,
        val epoch: UInt,
        val priority: Int,
        /** Réplique visée ; null = toutes (développé au moment de l'envoi). */
        val replica: ByteArray? = null,
        val blob: ByteArray? = null,
        val ids: List<ByteArray> = emptyList(),
        val put: PutTracker? = null,
        /** Relève LARGE : lot à nourrir, et id après lequel reprendre. */
        val round: LargeRound? = null,
        val after: ByteArray? = null
    ) {
        val large get() = kind == Kind.PUT_LARGE || kind == Kind.FETCH_LARGE
        var seq = 0L
    }

    /** Un PUT est « parti » quand sa copie a quitté le téléphone pour chaque réplique. */
    private class PutTracker(val onSent: () -> Unit) {
        var remaining = -1
    }

    private class SurbCtx(
        val kind: Kind, val box: ByteArray, val epoch: UInt, val replica: ByteArray, val recovery: ByteArray, val expiresAt: Long,
        val round: LargeRound? = null,
        /** Rang du SURB dans la liste envoyée (relève LARGE : curseur exact). */
        val rank: Int = 0
    )

    @Volatile private var ctx: Ctx? = null
    private val lock = Any()
    private var seq = 0L
    private val queue = PriorityQueue<Job>(compareBy<Job>({ it.priority }, { it.seq }))
    /** Paquets LARGE (pièces jointes) : flux séparé, émis seulement quand il y en a. */
    private val largeQueue = PriorityQueue<Job>(compareBy<Job>({ it.priority }, { it.seq }))
    private val watches = LinkedHashMap<String, Watch>()
    private val surbs = HashMap<String, SurbCtx>()
    private val keys = HashMap<String, FfiMailboxKeys>()
    private val seen = object : LinkedHashMap<String, Boolean>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 2048
    }
    private var subscribedEpoch = 0u
    /** Boîtes partagées : dernier blob lu, par boîte, époque et réplique (identifiants propres à chaque réplique). */
    private val lastIds = HashMap<String, ByteArray>()
    private var lastRefreshAt = 0L

    // ---------------------------------------------------------------- API

    fun setWatches(list: List<Watch>) = synchronized(lock) {
        val next = list.associateBy { it.box.hex() }
        val added = next.keys - watches.keys
        watches.clear(); watches.putAll(next)
        if (ctx != null) added.forEach { k -> next[k]?.let { subscribeAndFetch(it, initial = true) } }
    }

    fun put(box: ByteArray, blob: ByteArray, onSent: () -> Unit) = synchronized(lock) {
        enqueue(Job(Kind.PUT, box, epochNow(), priority = 0, blob = blob, put = PutTracker(onSent)))
    }

    /** Dépose un morceau LARGE dans la boîte [box] à l'époque [epoch] (toutes les répliques). */
    fun putLarge(box: ByteArray, epoch: UInt, blob: ByteArray, onSent: () -> Unit) = synchronized(lock) {
        enqueue(Job(Kind.PUT_LARGE, box, epoch, priority = 0, blob = blob, put = PutTracker(onSent)))
    }

    /** Répliques de la boîte [box] à l'époque [epoch], ou null sans lien. */
    fun replicasOf(box: ByteArray, epoch: UInt): List<ByteArray>? = synchronized(lock) {
        val c = ctx ?: return@synchronized null
        replicas(keysFor(box, epoch).mailboxId(), c)
    }

    /** Relève LARGE de [box] sur [replica], après le blob [after] s'il est donné. */
    fun fetchLarge(box: ByteArray, epoch: UInt, replica: ByteArray, after: ByteArray?, round: LargeRound) = synchronized(lock) {
        enqueue(Job(Kind.FETCH_LARGE, box, epoch, priority = 0, replica = replica, round = round, after = after))
    }

    /**
     * Relève « en-têtes seulement » (E28) de la boîte [box] sur la réplique [replica] : chaque blob
     * revient réduit à ses premiers octets (l'en-tête du morceau, avec son index). Paquet Small.
     */
    fun fetchHead(box: ByteArray, epoch: UInt, replica: ByteArray, after: ByteArray?, round: LargeRound) = synchronized(lock) {
        enqueue(Job(Kind.FETCH_HEAD, box, epoch, priority = 0, replica = replica, round = round, after = after))
    }

    /** Prochain paquet LARGE à émettre, ou null. */
    fun nextLargePacket(): ByteArray? = synchronized(lock) {
        val c = ctx ?: return@synchronized null
        while (true) {
            val job = largeQueue.poll() ?: return@synchronized null
            val packet = try {
                if (job.replica == null) { expand(job, c); null } else build(job, c)
            } catch (t: Throwable) {
                Log.d(TAG, "paquet LARGE abandonné : ${t.message}")
                Incidents.record("réception : morceau de média", t)
                null
            }
            if (packet != null) return@synchronized packet
        }
        null
    }

    fun onLinkReady(c: Ctx) = synchronized(lock) {
        Log.d(TAG, "lien prêt : ${watches.size} boîte(s), ${c.nodes.size} nœud(s)")
        ctx = c
        surbs.clear()
        // Les abonnements et relèves en attente visaient l'ancienne connexion : on les refait.
        queue.removeAll { it.kind == Kind.SUBSCRIBE || it.kind == Kind.FETCH }
        subscribedEpoch = epochNow()
        lastRefreshAt = System.currentTimeMillis()
        watches.values.forEach { subscribeAndFetch(it, initial = true) }
    }

    fun onNodes(nodes: List<FfiNode>) = synchronized(lock) {
        ctx = ctx?.let { Ctx(nodes, it.gateway, it.inbox) }
    }

    fun onLinkLost() = synchronized(lock) {
        ctx = null
        surbs.clear()
    }

    /** Rotation d'époque, réabonnement périodique (repli si le nœud a redémarré), SURB expirés. */
    fun tick(now: Long) = synchronized(lock) {
        if (ctx == null) return@synchronized
        surbs.entries.removeAll { it.value.expiresAt <= now }
        val epoch = epochNow()
        if (epoch != subscribedEpoch) {
            subscribedEpoch = epoch
            watches.values.forEach { enqueue(Job(Kind.SUBSCRIBE, it.box, epoch, priority = 0)) }
        }
        if (now - lastRefreshAt > REFRESH_MS) {
            lastRefreshAt = now
            watches.values.forEach {
                enqueue(Job(Kind.SUBSCRIBE, it.box, epoch, priority = 1))
                enqueue(Job(Kind.FETCH, it.box, epoch, priority = 2))
            }
        }
    }

    /** Prochain paquet Sphinx à émettre, ou null (le rythme enverra alors un leurre). */
    fun nextPacket(): ByteArray? = synchronized(lock) {
        val c = ctx ?: return@synchronized null
        repeat(4) {
            val job = queue.poll() ?: return@synchronized null
            val packet = try {
                if (job.replica == null) { expand(job, c); null } else build(job, c)
            } catch (t: Throwable) {
                Log.d(TAG, "paquet abandonné : ${t.message}")
                Incidents.record("réception : paquet", t)
                null
            }
            if (packet != null) return@synchronized packet
        }
        null
    }

    /** Trame DELIVER qui n'est pas un loop : réponse à l'un de nos SURB. */
    suspend fun onDeliver(surbId: ByteArray, payload: ByteArray) {
        val sc = synchronized(lock) { surbs.remove(surbId.hex()) }
        if (sc == null) { Log.d(TAG, "DELIVER pour un SURB inconnu ${surbId.hex().take(8)}"); return }
        val msg = runCatching { decodeMessage(recoverReply(sc.recovery, payload)) }
            .onFailure { Log.d(TAG, "réponse ${sc.kind} illisible : ${it.message}") }.getOrNull() ?: return
        Log.d(TAG, "réponse ${sc.kind} de ${sc.replica.hex().take(8)} : ${msg.javaClass.simpleName}")
        val round = sc.round
        if (round != null) {
            // Morceaux d'une pièce jointe : au collecteur, jamais à la messagerie, jamais d'ACK.
            val fr = msg as? FfiMessage.FetchResponse
            round.reply(sc.rank, fr?.blobs?.map { it.blob to it.id }.orEmpty(), more = fr?.more ?: true)
            return
        }
        when (msg) {
            is FfiMessage.FetchResponse -> {
                deliver(sc, msg.blobs)
                if (msg.more) synchronized(lock) { enqueue(Job(Kind.FETCH, sc.box, sc.epoch, 1, replica = sc.replica)) }
            }
            is FfiMessage.Push -> {
                deliver(sc, msg.blobs)
                synchronized(lock) { enqueue(Job(Kind.SUBSCRIBE, sc.box, sc.epoch, 1, replica = sc.replica)) }
            }
            is FfiMessage.Notify ->
                synchronized(lock) { enqueue(Job(Kind.FETCH, sc.box, sc.epoch, 0, replica = sc.replica)) }
            else -> Unit
        }
    }

    fun close() = synchronized(lock) {
        queue.clear(); largeQueue.clear(); surbs.clear(); watches.clear()
        keys.values.forEach { runCatching { it.close() } }
        keys.clear()
    }

    // ---------------------------------------------------------------- interne

    private suspend fun deliver(sc: SurbCtx, blobs: List<FfiBlob>) {
        val shared = synchronized(lock) { watches[sc.box.hex()]?.shared == true }
        var stalled = false
        for (b in blobs) {
            val h = MessageDigest.getInstance("SHA-256").digest(b.blob).hex()
            val fresh = synchronized(lock) { seen.put(h, true) == null }
            if (fresh) {
                try {
                    inbound(sc.box, b.blob)
                } catch (t: Throwable) {
                    // Pas d'ACK : le blob reste sur la réplique et reviendra à la prochaine relève.
                    synchronized(lock) { seen.remove(h) }
                    Log.d(TAG, "blob non traité : ${t.message}")
                    stalled = true
                    continue
                }
            }
            synchronized(lock) {
                if (!shared) enqueue(Job(Kind.ACK, sc.box, sc.epoch, 1, replica = sc.replica, ids = listOf(b.id)))
                // Boîte partagée : la relève suivante reprend après ce blob, sauf si un blob précédent a échoué.
                else if (!stalled) lastIds[cursorKey(sc.box, sc.epoch, sc.replica)] = b.id
            }
        }
    }

    private fun subscribeAndFetch(w: Watch, initial: Boolean) {
        val now = epochNow()
        val since = epochOf((w.sinceMs / 1000).toULong()).let { if (it > now) now else it }
        val oldest = maxOf(since, if (now >= 6u) now - 6u else 0u) // 7 époques : TTL de 7 jours
        enqueue(Job(Kind.SUBSCRIBE, w.box, now, priority = 0))
        if (now > 0u && now - 1u >= since) enqueue(Job(Kind.SUBSCRIBE, w.box, now - 1u, priority = 1))
        var e = now
        while (true) {
            enqueue(Job(Kind.FETCH, w.box, e, priority = if (now - e <= 1u) 1 else 2))
            if (e == oldest || e == 0u || !initial && now - e >= 1u) break
            e--
        }
    }

    private fun enqueue(j: Job) {
        j.seq = seq++
        if (j.large) { largeQueue.add(j); onLargeQueued() } else queue.add(j)
    }

    /** Développe un travail « toutes répliques » en un travail par réplique. */
    private fun expand(job: Job, c: Ctx) {
        val reps = replicas(keysFor(job.box, job.epoch).mailboxId(), c)
        job.put?.remaining = reps.size
        reps.forEach {
            enqueue(Job(job.kind, job.box, job.epoch, job.priority, it, job.blob, job.ids, job.put, job.round, job.after).also { j -> j.seq = job.seq })
        }
    }

    private fun build(job: Job, c: Ctx): ByteArray {
        val k = keysFor(job.box, job.epoch)
        val now = nowSecs()
        val replica = job.replica!!
        val packet = when (job.kind) {
            Kind.PUT -> forward(buildPut(k, job.blob!!), replica, c)
            Kind.PUT_LARGE -> forward(buildPut(k, job.blob!!), replica, c, FfiSizeClass.LARGE)
            Kind.FETCH_LARGE -> {
                // Plus de 3 SURB : paquet LARGE. Chaque morceau revient seul dans une réponse LARGE.
                val round = job.round!!
                val n = round.surbs
                val surbs = surbsFor(Kind.FETCH_LARGE, job, replica, c, n, round)
                val max = n.toUShort()
                val env = if (job.after != null) buildFetchAfter(k, max, job.after, surbs, now) else buildFetch(k, max, surbs, now)
                forward(env, replica, c, FfiSizeClass.LARGE)
            }
            Kind.FETCH_HEAD -> {
                val round = job.round!!
                val surbs = surbsFor(Kind.FETCH_HEAD, job, replica, c, round.surbs, round)
                val max = (round.surbs * HEADS_PER_REPLY).toUShort()
                forward(buildFetchHead(k, HEAD_LEN, max, job.after, surbs, now), replica, c)
            }
            Kind.ACK -> forward(buildAck(k, job.ids, now), replica, c)
            Kind.FETCH -> {
                val surbs = surbsFor(Kind.FETCH, job, replica, c, FETCH_SURBS)
                val after = lastIds[cursorKey(job.box, job.epoch, replica)]
                val env = if (after != null) buildFetchAfter(k, FETCH_MAX, after, surbs, now) else buildFetch(k, FETCH_MAX, surbs, now)
                forward(env, replica, c)
            }
            Kind.SUBSCRIBE -> {
                val n = sizes(FfiSizeClass.SMALL).maxSurbsPerSubscribe.toInt()
                val surbs = surbsFor(Kind.SUBSCRIBE, job, replica, c, n)
                val token = watches[job.box.hex()]?.token
                val env = if (token != null) buildSubscribeWithToken(k, token, surbs, now + SUBSCRIBE_SECS, now)
                else buildSubscribe(k, surbs, now + SUBSCRIBE_SECS, now)
                forward(env, replica, c)
            }
        }
        job.put?.let { t -> if (--t.remaining == 0) t.onSent() }
        Log.d(TAG, "envoi ${job.kind} époque ${job.epoch} vers ${replica.hex().take(8)}")
        return packet
    }

    private fun replicas(mailboxId: ByteArray, c: Ctx): List<ByteArray> =
        if (c.dev) listOf(c.gateway)
        else mailboxNodes(mailboxId, c.nodes).filterNot { it.contentEquals(c.gateway) }

    private fun devRoute(c: Ctx): FfiRoute {
        val gw = c.nodes.first { it.idPub.contentEquals(c.gateway) }
        return FfiRoute(listOf(FfiHop(gw.idPub, gw.sphinxPub)), listOf(0uL))
    }

    private fun forward(envelope: ByteArray, replica: ByteArray, c: Ctx, size: FfiSizeClass = FfiSizeClass.SMALL): ByteArray {
        val route = if (c.dev) devRoute(c) else forwardRoute(c.nodes, c.gateway, replica, MEAN_DELAY_MS)
        return buildForward(envelope, route.hops, localDelivery(), route.delaysMs, size)
    }

    private fun surbsFor(kind: Kind, job: Job, replica: ByteArray, c: Ctx, n: Int, round: LargeRound? = null): List<ByteArray> = List(n) { rank ->
        val route = if (c.dev) devRoute(c) else replyRoute(c.nodes, c.gateway, replica, MEAN_DELAY_MS)
        val id = randomBytes(16u)
        val s = createSurb(route.hops, c.inbox, id, route.delaysMs)
        val ttl = if (kind == Kind.SUBSCRIBE) SUBSCRIBE_SECS.toLong() * 1000 else FETCH_SURB_TTL_MS
        surbs[id.hex()] = SurbCtx(kind, job.box, job.epoch, replica, s.recovery, System.currentTimeMillis() + ttl, round, rank)
        s.surb
    }

    private fun cursorKey(box: ByteArray, epoch: UInt, replica: ByteArray) = box.hex() + ":" + epoch + ":" + replica.hex()

    private fun keysFor(box: ByteArray, epoch: UInt): FfiMailboxKeys =
        keys.getOrPut(box.hex() + ":" + epoch) {
            if (keys.size > 256) { keys.values.forEach { runCatching { it.close() } }; keys.clear() }
            FfiMailboxKeys.derive(box, epoch)
        }

    private fun epochNow(): UInt = epochOf(nowSecs())
    private fun nowSecs(): ULong = (System.currentTimeMillis() / 1000).toULong()

    private companion object {
        const val TAG = "calc.box"
        const val MEAN_DELAY_MS = 100uL
        val FETCH_MAX: UShort = 16u
        /** Octets gardés par blob dans une relève d'en-têtes : l'en-tête d'un morceau (4). */
        val HEAD_LEN: UByte = attachmentSizes().chunkHeader.toUByte()
        /** En-têtes au plus par réponse d'une réplique v0.5.0. */
        const val HEADS_PER_REPLY = 64
        const val FETCH_SURBS = 3
        const val FETCH_SURB_TTL_MS = 120_000L
        /**
         * Durée d'un abonnement : 30 min, renouvelé toutes les 15 min. Des abonnements courts
         * limitent les SURB morts (anciennes connexions) dans la réserve des répliques.
         */
        val SUBSCRIBE_SECS: ULong = 30uL * 60uL
        /** Réabonnement et relève périodiques, au cas où un nœud aurait redémarré (SURB perdus). */
        const val REFRESH_MS = 15 * 60 * 1000L
    }
}
