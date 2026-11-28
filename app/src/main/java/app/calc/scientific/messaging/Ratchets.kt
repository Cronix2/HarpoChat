// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.OlmAccountEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.corekit.OlmAccount
import org.corekit.OlmSession

/**
 * États Olm de la session déverrouillée : le compte de l'appareil et une session par contact.
 *
 * - Les objets vivent en mémoire pendant la session. Leur état sérialisé (*pickle*, chiffré par le
 *   noyau avec [pickleKey]) est réécrit dans la base après chaque opération, dans la même
 *   transaction que ce qui en dépend : message inséré, accusé mis en file.
 * - Si cette transaction échoue, [forget] jette les objets en mémoire. Ils seront relus depuis la
 *   base, dans leur dernier état enregistré, et le blob concerné sera retraité à la relève suivante.
 * - Toute opération passe par [use], qui les sérialise : le cliquet n'admet pas deux opérations
 *   concurrentes sur une même session.
 */
internal class Ratchets(db: AppDatabase, private val pickleKey: ByteArray) {
    private val olm = db.olmDao()
    private val pairing = db.pairingDao()
    private val lock = Mutex()
    private var account: OlmAccount? = null
    private val sessions = HashMap<String, OlmSession>()
    @Volatile private var closed = false

    suspend fun <T> use(block: suspend Ratchets.() -> T): T {
        try {
            return lock.withLock {
                check(!closed) { "session fermée" }
                try {
                    block()
                } catch (t: Throwable) {
                    forget()
                    throw t
                }
            }
        } finally {
            // Fermeture demandée pendant l'opération : le nettoyage revient à celle-ci.
            if (closed && lock.tryLock()) {
                try { wipe() } finally { lock.unlock() }
            }
        }
    }

    /** Compte de l'appareil, créé au premier usage. */
    suspend fun account(): OlmAccount {
        account?.let { return it }
        val a = olm.account()?.let { OlmAccount.fromPickle(it, pickleKey) }
            ?: OlmAccount().also { olm.saveAccount(OlmAccountEntity(pickle = it.pickle(pickleKey))) }
        account = a
        return a
    }

    suspend fun saveAccount() {
        olm.saveAccount(OlmAccountEntity(pickle = account().pickle(pickleKey)))
    }

    /** Session Olm du contact [threadId], ou null pour un contact sans Olm (ancien chiffrement). */
    suspend fun session(threadId: String): OlmSession? {
        sessions[threadId]?.let { return it }
        val p = pairing.peer(threadId)?.olmSession ?: return null
        return OlmSession.fromPickle(p, pickleKey).also { sessions[threadId] = it }
    }

    /** Remplace la session du contact (nouvelle session ouverte ou reçue) et l'enregistre. */
    suspend fun adopt(threadId: String, s: OlmSession) {
        sessions.put(threadId, s)?.takeIf { it !== s }?.close()
        saveSession(threadId)
    }

    fun pickle(s: OlmSession): ByteArray = s.pickle(pickleKey)

    suspend fun saveSession(threadId: String) {
        val s = sessions[threadId] ?: return
        pairing.saveSession(threadId, s.pickle(pickleKey))
    }

    /** Oublie les objets en mémoire : ils seront relus depuis la base. */
    fun forget() {
        account?.close()
        account = null
        sessions.values.forEach { it.close() }
        sessions.clear()
    }

    /**
     * Fin de session (verrouillage) : objets détruits, clé effacée. Si une opération est en cours,
     * c'est elle qui nettoie en sortant, pour ne pas sérialiser un état avec une clé effacée.
     */
    fun close() {
        closed = true
        if (lock.tryLock()) {
            try { wipe() } finally { lock.unlock() }
        }
    }

    private fun wipe() {
        forget()
        pickleKey.fill(0)
    }
}
