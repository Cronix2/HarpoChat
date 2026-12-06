// SPDX-License-Identifier: MIT
package app.calc.scientific.net

import app.calc.scientific.security.Incidents
import android.util.Log
import org.corekit.FfiFrameKind
import org.corekit.FfiHop
import org.corekit.FfiNode
import org.corekit.FfiRoot
import org.corekit.FfiRoute
import org.corekit.FfiSizeClass
import org.corekit.buildDrop
import org.corekit.buildForward
import org.corekit.attachmentChunkIndex
import org.corekit.buildLoopPacket
import org.corekit.coverRateBody
import org.corekit.forwardRoute
import org.corekit.localDelivery
import org.corekit.phoneLoopRoute
import org.corekit.randomBytes
import org.corekit.sizes
import org.corekit.verifyDirectory
import app.calc.scientific.data.NetworkStatus
import app.calc.scientific.data.NetworkStatus.Phase
import app.calc.scientific.messaging.ChunkCollector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.SecureRandom
import kotlin.math.min

/**
 * Connexion de l'app au mesh, tant que la session est déverrouillée.
 *
 * 1. Se relie à une racine embarquée (WSS + Noise, identité vérifiée : [NodeLink]).
 * 2. Déclare sa boîte de réception (jeton neuf à chaque connexion), le débit descendant voulu
 *    (CoverRate), puis demande l'annuaire, vérifié jusqu'aux racines.
 * 3. Émet son trafic montant au rythme d'un processus de Poisson : un vrai paquet s'il y en a,
 *    sinon un leurre, moitié drop, moitié loop. Les loops mesurent le délai et les pertes.
 *    App verrouillée, les leurres sont tous des drops ([loopCover], voir [CoverSchedule]).
 * 4. Surveille le lien et se reconnecte avec un délai croissant.
 *
 * 5. Achemine le courrier des boîtes surveillées ([Mailboxes]) : abonnements, relèves, dépôts, ACK.
 */
/** État affiché par l'espace factice : celui d'un lien ordinaire sur le réseau de test actuel. */
private val OFFLINE_LOOK = NetworkStatus(
    NetworkStatus.Phase.ONLINE, totalRelays = 3, activeRelays = 3, loopRttMs = 1_900, loopsSent = 12, loopsReturned = 12,
    coverTraffic = true, hops = listOf("Entrée", "Relais", "Boîte"), multiHop = true, anonymous = false, gateway = "cb86ae60"
)

class MeshClient(
    private val scope: CoroutineScope,
    private val rootsProvider: () -> List<FfiRoot> = Roots::load,
    /** Débit descendant constant demandé à la gateway (trame CoverRate). */
    private val downRateHz: Double = CoverSchedule.DOWN_RATE_FOREGROUND_HZ,
    /** Débit du trafic montant (vrais paquets et leurres). */
    private val upRateHz: Double = CoverSchedule.UP_RATE_FOREGROUND_HZ,
    /** Une moitié des leurres sont des loops ; sinon, tous des drops. */
    private val loopCover: Boolean = true,
    /** Durée pendant laquelle le débit de premier plan est gardé au démarrage du lien (arrière-plan). */
    private val warmupMs: Long = 0,
    /** Rafraîchir l'annuaire périodiquement (pas app verrouillée : rien ne doit revenir sauf les PUSH). */
    private val refreshDirectory: Boolean = true,
    /**
     * Espace factice (code leurre) : aucune connexion, rien n'est émis. Chaque dépôt est « accepté »
     * aussitôt, et l'état affiché est celui d'un lien ordinaire.
     */
    private val offline: Boolean = false
) : LargeTransport {
    /** Morceaux « déposés » par boîte, en mode [offline] (pour la vérification des envois). */
    private val offlineChunks = java.util.concurrent.ConcurrentHashMap<String, MutableSet<Int>>()
    /** Silence au-delà duquel le lien est jugé mort : 8 intervalles moyens, 20 s au moins. */
    private val silenceLimitMs = maxOf(20_000L, (8_000 / downRateHz).toLong())

    private val _status = MutableStateFlow(NetworkStatus.Stopped)
    val status: StateFlow<NetworkStatus> = _status.asStateFlow()

    private val rnd = SecureRandom()
    /**
     * Un loop revient par la gateway, qui n'émet qu'au débit demandé : on lui laisse, en plus
     * des 10 s prévues, 8 intervalles moyens de ce débit (18 s au premier plan, 90 s en arrière-plan).
     */
    private val loops = LoopTracker(graceMs = 10_000L + (8_000 / downRateHz).toLong())
    private var job: Job? = null
    @Volatile private var link: NodeLink? = null
    @Volatile private var view: List<FfiNode>? = null
    @Volatile private var directoryAt = 0L
    @Volatile private var directoryWanted = false

    /** Blobs reçus dans une boîte surveillée. L'ACK part quand le traitement a réussi. */
    @Volatile var inbound: (suspend (box: ByteArray, blob: ByteArray) -> Unit)? = null
    private val largeSignal = Channel<Unit>(Channel.CONFLATED)
    /** Dépôts de médias de 4 Mio en cours : le flux LARGE ralentit à [LARGE_SLOW_HZ]. */
    private val slowPuts = AtomicInteger(0)
    private val mailboxes = Mailboxes(
        inbound = { box, blob -> inbound?.invoke(box, blob) ?: error("aucun destinataire") },
        onLargeQueued = { largeSignal.trySend(Unit) }
    )
    /** Relèves LARGE en cours : tant qu'il y en a, la passerelle descend au débit rapide. */
    private val boosts = AtomicInteger(0)

    /** Boîtes à surveiller (abonnement temps réel et relève). */
    fun setWatches(list: List<Watch>) = mailboxes.setWatches(list)

    /** Dépose [blob] dans la boîte [box] ; [onSent] quand toutes les copies ont quitté le téléphone. */
    fun put(box: ByteArray, blob: ByteArray, onSent: () -> Unit) {
        if (offline) { scope.launch { onSent() }; return }
        mailboxes.put(box, blob, onSent)
    }

    fun start() {
        if (offline) { _status.value = OFFLINE_LOOK; return }
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) { runForever() }
    }

    fun stop() {
        job?.cancel()
        job = null
        link?.close()
        link = null
        mailboxes.close()
        _status.value = NetworkStatus.Stopped
    }

    private suspend fun runForever() {
        val roots = try {
            rootsProvider()
        } catch (t: Throwable) {
            Incidents.record("racines de confiance", t)
            _status.value = NetworkStatus(Phase.OFFLINE, error = "racines de confiance illisibles")
            return
        }
        var attempt = 0
        var lastError: String? = null
        while (scope.isActive) {
            _status.update { NetworkStatus(Phase.CONNECTING, error = lastError) }
            try {
                val connected = connectAny(roots)
                attempt = 0
                runLink(connected, roots.map { it.idPub })
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                Log.d(TAG, "lien perdu : $lastError")
                Incidents.record("lien réseau", t)
            } finally {
                link?.close()
                link = null
                view = null
                loops.reset()
                mailboxes.onLinkLost()
            }
            attempt++
            val wait = backoffMs(attempt)
            _status.value = NetworkStatus(Phase.OFFLINE, error = lastError, retryAt = System.currentTimeMillis() + wait)
            delay(wait)
        }
    }

    /** Essaie chaque adresse de chaque racine, dans un ordre aléatoire. */
    private suspend fun connectAny(roots: List<FfiRoot>): NodeLink {
        var last: Throwable = LinkException("aucune adresse de nœud")
        for (root in roots.shuffled(rnd)) {
            for (endpoint in root.endpoints.shuffled(rnd)) {
                try {
                    return NodeLink.connect(endpoint, root.idPub).also { link = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    last = t
                }
            }
        }
        throw last
    }

    private suspend fun runLink(l: NodeLink, rootIds: List<ByteArray>): Nothing = coroutineScope {
        Log.d(TAG, "lien établi vers ${l.endpoint}, débits $downRateHz / $upRateHz")
        val inbox = randomBytes(32u)
        // Débit en tout premier (juste après l'inscription), puis annuaire et abonnements, pendant la fenêtre rapide.
        warmUntil = System.currentTimeMillis() + warmupMs
        l.send(FfiFrameKind.REGISTER_INBOX, inbox)
        l.send(FfiFrameKind.COVER_RATE, coverRateBody(currentDownRate()))
        l.send(FfiFrameKind.DIRECTORY_REQ, ByteArray(0))
        directoryAt = System.currentTimeMillis()
        publish(l)
        if (warmupMs > 0) launch {
            delay(warmupMs)
            l.send(FfiFrameKind.COVER_RATE, coverRateBody(currentDownRate()))
        }

        launch { uplink(l, inbox) }
        launch { largeUplink(l) }
        launch { watchdog(l) }
        receive(l, rootIds, inbox) // rend la main (ou lève) quand le lien tombe
        throw LinkException("lien fermé par le nœud")
    }

    private suspend fun receive(l: NodeLink, rootIds: List<ByteArray>, inbox: ByteArray) {
        var ready = false
        while (true) {
            val frame = l.receive() ?: return
            when (frame.kind) {
                FfiFrameKind.DIRECTORY -> {
                    val nodes = verifyDirectory(frame.body, rootIds, nowSecs())
                    view = nodes
                    directoryAt = System.currentTimeMillis()
                    if (nodes.any { it.idPub.contentEquals(l.nodeId) }) {
                        val ok = usable(nodes, l.nodeId)
                        if (!ready) mailboxes.onLinkReady(Mailboxes.Ctx(ok, l.nodeId, inbox)) else mailboxes.onNodes(ok)
                        ready = true
                    }
                    publish(l)
                }
                FfiFrameKind.DELIVER -> {
                    if (frame.body.size >= 16) {
                        val idBytes = frame.body.copyOfRange(0, 16)
                        if (loops.onReturned(idBytes.hex(), System.currentTimeMillis())) publish(l)
                        else mailboxes.onDeliver(idBytes, frame.body.copyOfRange(16, frame.body.size))
                    }
                }
                else -> Unit
            }
        }
    }

    /** Trafic montant : un paquet à chaque instant d'un processus de Poisson. */
    private suspend fun uplink(l: NodeLink, inbox: ByteArray) {
        while (true) {
            delay(CoverSchedule.nextDelayMs(upRateHz, rnd.nextDouble()))
            if (directoryWanted) {
                directoryWanted = false
                l.send(FfiFrameKind.DIRECTORY_REQ, ByteArray(0))
                continue
            }
            // Un vrai paquet s'il y en a un en attente, sinon un leurre : le rythme ne change pas.
            val real = mailboxes.nextPacket()
            if (real != null) {
                l.send(FfiFrameKind.SPHINX, real)
                continue
            }
            val nodes = view
            val packet = nodes?.let { runCatching { if (!loopCover || rnd.nextBoolean()) drop(it, l.nodeId) else loop(it, l.nodeId, inbox) }.getOrNull() }
            if (packet != null) l.send(FfiFrameKind.SPHINX, packet)
            else l.send(FfiFrameKind.PADDING, ByteArray(0))
        }
    }

    /**
     * Flux LARGE des pièces jointes, séparé du flux à rythme constant : il n'émet que pendant un
     * envoi ou une relève, à [LARGE_RATE_HZ] en moyenne. Le volume se voit (décision du porteur du
     * projet, atténuée par les paliers), le reste du trafic garde son rythme.
     */
    private suspend fun largeUplink(l: NodeLink) {
        while (true) {
            val packet = mailboxes.nextLargePacket()
            if (packet == null) { largeSignal.receive(); continue }
            l.send(FfiFrameKind.SPHINX, packet, FfiSizeClass.LARGE)
            delay(CoverSchedule.nextDelayMs(largeRateHz(), rnd.nextDouble()))
        }
    }

    // ---------------------------------------------------------------- pièces jointes

    override suspend fun putLarge(box: ByteArray, epoch: Long, blobs: List<ByteArray>, slow: Boolean) {
        if (blobs.isEmpty()) return
        if (offline) {
            offlineChunks.getOrPut("${box.hex()}:$epoch") { java.util.concurrent.ConcurrentHashMap.newKeySet() }
                .addAll(blobs.map { attachmentChunkIndex(it).toInt() })
            return
        }
        val left = AtomicInteger(blobs.size)
        val all = CompletableDeferred<Unit>()
        if (slow) slowPuts.incrementAndGet()
        try {
            blobs.forEach { b -> mailboxes.putLarge(box, epoch.toUInt(), b) { if (left.decrementAndGet() == 0) all.complete(Unit) } }
            // Deux répliques par morceau, au débit réduit : le délai suit le nombre de morceaux.
            val budget = if (slow) maxOf(PUT_LARGE_TIMEOUT_MS, (blobs.size * 2 * 1000 / LARGE_SLOW_HZ).toLong() * 2) else PUT_LARGE_TIMEOUT_MS
            withTimeout(budget) { all.await() }
        } finally {
            if (slow) slowPuts.decrementAndGet()
        }
    }

    /** Débit du flux LARGE : réduit tant qu'un média de 4 Mio est en cours de dépôt. */
    private fun largeRateHz(): Double = CoverSchedule.largeRate(slowPuts.get())

    override suspend fun presentChunks(box: ByteArray, epoch: Long): Set<Int>? {
        if (offline) return offlineChunks["${box.hex()}:$epoch"]?.toSet() ?: emptySet()
        boost(+1)
        try {
            val replicas = mailboxes.replicasOf(box, epoch.toUInt()).orEmpty()
            if (replicas.isEmpty()) return null
            val present = HashSet<Int>()
            for (replica in replicas) {
                var after: ByteArray? = null
                do {
                    val round = LargeRound(HEAD_SURBS) { head, _ -> runCatching { present += attachmentChunkIndex(head).toInt() } }
                    mailboxes.fetchHead(box, epoch.toUInt(), replica, after, round)
                    withTimeoutOrNull(HEAD_TIMEOUT_MS) { round.done.await() }
                    // Aucune réponse : nœud antérieur à v0.5.0 (il ignore la requête). Repli sur la relève complète.
                    if (!round.answered) return null
                    after = round.cursor
                } while (round.more && after != null)
            }
            return present
        } finally {
            boost(-1)
        }
    }

    override suspend fun fetchLarge(box: ByteArray, epoch: Long, collector: ChunkCollector, onProgress: (Int) -> Unit): Boolean {
        if (offline) return false
        boost(+1)
        try {
            var lastProgress = System.currentTimeMillis()
            var replicas: List<ByteArray> = emptyList()
            var r = 0
            var after: ByteArray? = null
            while (!collector.complete && System.currentTimeMillis() - lastProgress < FETCH_LARGE_IDLE_MS) {
                if (replicas.isEmpty()) {
                    replicas = mailboxes.replicasOf(box, epoch.toUInt()).orEmpty()
                    if (replicas.isEmpty()) { delay(1_000); continue }
                }
                val replica = replicas[r % replicas.size]
                collector.newBatch()
                val round = LargeRound(LARGE_SURBS) { b, id -> if (collector.add(b, id)) onProgress(collector.count) }
                mailboxes.fetchLarge(box, epoch.toUInt(), replica, after, round)
                withTimeoutOrNull(ROUND_TIMEOUT_MS) { round.done.await() }
                // Les retardataires du lot arrivent encore pendant ce court délai.
                if (!collector.complete) delay(ROUND_GRACE_MS)
                if (collector.batchNew > 0) {
                    lastProgress = System.currentTimeMillis()
                    // Curseur exact (ordre des SURB) ; à défaut, celui du collecteur.
                    after = round.cursor ?: collector.batchCursor()
                } else {
                    // Rien de neuf ici (réplique épuisée, ou réponse perdue qui a laissé un trou) :
                    // réplique suivante, depuis le début (les doublons sont écartés).
                    r++
                    after = null
                }
            }
            return collector.complete
        } finally {
            boost(-1)
        }
    }

    /** Débit descendant rapide pendant une relève LARGE, normal sinon. */
    private fun boost(delta: Int) {
        val before = boosts.getAndAdd(delta)
        val after = before + delta
        if ((before == 0) != (after == 0)) link?.send(FfiFrameKind.COVER_RATE, coverRateBody(currentDownRate()))
    }

    @Volatile private var warmUntil = 0L

    private fun currentDownRate(): Double =
        CoverSchedule.downRate(downRateHz, LARGE_DOWN_RATE_HZ, boosts.get() > 0, System.currentTimeMillis(), warmUntil)

    /** Vivacité du lien, pertes des loops, rafraîchissement de l'annuaire. */
    private suspend fun watchdog(l: NodeLink) {
        while (true) {
            delay(WATCHDOG_MS)
            val now = System.currentTimeMillis()
            if (now - l.lastRxAt > silenceLimitMs) throw LinkException("le nœud ne répond plus")
            loops.expire(now)
            mailboxes.tick(now)
            if (refreshDirectory && now - directoryAt > DIRECTORY_REFRESH_MS) { directoryWanted = true; directoryAt = now }
            publish(l)
        }
    }

    // ---------------------------------------------------------------- leurres

    /** Nœuds utilisables pour les routes : sans les nœuds jugés défaillants (la gateway reste). */
    private fun usable(nodes: List<FfiNode>, gateway: ByteArray): List<FfiNode> {
        val bad = loops.suspects()
        return nodes.filter { it.idPub.contentEquals(gateway) || it.idPub.hex() !in bad }
    }

    private fun gatewayHop(nodes: List<FfiNode>, gateway: ByteArray): FfiHop? =
        nodes.firstOrNull { it.idPub.contentEquals(gateway) }?.let { FfiHop(it.idPub, it.sphinxPub) }

    /** Un mesh de moins de 3 nœuds n'a pas de chemin anonyme : trajet direct par la gateway. */
    private fun devRoute(nodes: List<FfiNode>, gateway: ByteArray): FfiRoute? =
        gatewayHop(nodes, gateway)?.let { FfiRoute(listOf(it), listOf(0uL)) }

    private fun drop(nodes: List<FfiNode>, gateway: ByteArray): ByteArray? {
        val ok = usable(nodes, gateway)
        val route = if (ok.size >= 3) {
            val replicas = ok.filter { "mailbox" in it.roles && !it.idPub.contentEquals(gateway) }
            if (replicas.isEmpty()) return null
            forwardRoute(ok, gateway, replicas[rnd.nextInt(replicas.size)].idPub, MEAN_DELAY_MS)
        } else devRoute(ok, gateway) ?: return null
        return buildForward(buildDrop(), route.hops, localDelivery(), route.delaysMs, FfiSizeClass.SMALL)
    }

    private fun loop(nodes: List<FfiNode>, gateway: ByteArray, inbox: ByteArray): ByteArray? {
        val ok = usable(nodes, gateway)
        val route = if (ok.size >= 3) phoneLoopRoute(ok, gateway, MEAN_DELAY_MS) else devRoute(ok, gateway) ?: return null
        val loopId = randomBytes(16u)
        val packet = buildLoopPacket(route.hops, inbox, loopId, route.delaysMs)
        loops.onSent(
            loopId.hex(),
            System.currentTimeMillis(),
            route.delaysMs.sumOf { it.toLong() },
            route.hops.map { it.idPub }.filterNot { it.contentEquals(gateway) }.map { it.hex() }
        )
        return packet
    }

    // ---------------------------------------------------------------- état

    private fun publish(l: NodeLink) {
        val nodes = view.orEmpty()
        val bad = loops.suspects()
        val alive = nodes.filter { it.idPub.hex() !in bad }
        val active = alive.size
        // Plusieurs sauts dès 3 nœuds. Anonymat réel seulement si les nœuds relèvent d'au moins
        // deux opérateurs (racines de parrainage distinctes) : sinon un seul opérateur voit tout.
        val multiHop = active >= 3
        val anonymous = multiHop && operators(alive) >= 2
        _status.value = NetworkStatus(
            phase = Phase.ONLINE,
            totalRelays = nodes.size,
            activeRelays = active,
            loopRttMs = loops.medianRttMs(),
            loopsSent = loops.sent,
            loopsReturned = loops.returned,
            loopsLost = loops.lost,
            coverTraffic = true,
            hops = when {
                nodes.isEmpty() -> emptyList()
                !multiHop -> listOf("Nœud")
                active >= 12 -> listOf("Entrée", "Relais ×3", "Boîte")
                else -> listOf("Entrée", "Relais", "Boîte")
            },
            multiHop = multiHop,
            anonymous = anonymous,
            gateway = l.nodeId.hex().take(8)
        )
    }

    /** Nombre d'opérateurs distincts : la racine au bout de la chaîne de parrainage de chaque nœud. */
    private fun operators(nodes: List<FfiNode>): Int {
        val sponsorOf = nodes.associate { it.idPub.hex() to it.sponsor?.hex() }
        return nodes.map { n ->
            var id = n.idPub.hex()
            var guard = 0
            while (guard++ < 16) id = sponsorOf[id] ?: break
            id
        }.toSet().size
    }

    private fun backoffMs(attempt: Int): Long {
        val base = min(MAX_BACKOFF_MS, 2_000L shl min(attempt - 1, 5))
        return (base * (0.8 + 0.4 * rnd.nextDouble())).toLong()
    }

    private fun nowSecs(): ULong = (System.currentTimeMillis() / 1000).toULong()

    private companion object {
        const val TAG = "calc.net"
        const val MEAN_DELAY_MS = 100uL
        const val WATCHDOG_MS = 5_000L
        /** Descripteurs valables 24 h, clés Sphinx tournantes : on rafraîchit bien avant. */
        const val DIRECTORY_REFRESH_MS = 60 * 60 * 1000L
        const val MAX_BACKOFF_MS = 60_000L
        /** Flux LARGE : paquets par seconde en moyenne (la passerelle en admet 50). */
        const val LARGE_RATE_HZ = CoverSchedule.LARGE_RATE_HZ
        /** SURB d'une relève d'en-têtes : un média de 4 Mio (132 morceaux) revient en 3 réponses. */
        const val HEAD_SURBS = 3
        const val HEAD_TIMEOUT_MS = 20_000L
        /** Débit des médias de 4 Mio : les liens entre nœuds n'émettent que 10 trames/s pour tout le monde. */
        const val LARGE_SLOW_HZ = CoverSchedule.LARGE_SLOW_HZ
        /** Débit descendant demandé pendant une relève LARGE (plafond de la passerelle). */
        const val LARGE_DOWN_RATE_HZ = 10.0
        const val PUT_LARGE_TIMEOUT_MS = 120_000L
        const val ROUND_TIMEOUT_MS = 20_000L
        /** SURB par relève LARGE : la limite d'un paquet LARGE. */
        val LARGE_SURBS: Int by lazy { sizes(FfiSizeClass.LARGE).maxSurbsPerSubscribe.toInt() }
        const val ROUND_GRACE_MS = 1_500L
        /** Relève abandonnée après ce délai sans nouveau morceau. */
        const val FETCH_LARGE_IDLE_MS = 90_000L
    }
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
