// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import app.calc.scientific.messaging.Decoy
import kotlinx.coroutines.launch
import android.content.Context
import app.calc.scientific.bg.BackgroundPrefs
import app.calc.scientific.bg.ResultService
import app.calc.scientific.data.AppDatabase
import app.calc.scientific.data.ChatRepository
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.messaging.PostOffice
import app.calc.scientific.net.MeshClient
import kotlinx.coroutines.CoroutineScope
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import android.graphics.Bitmap
import app.calc.scientific.media.FaceDetector
import app.calc.scientific.media.PhotoDraft
import app.calc.scientific.media.Face
import app.calc.scientific.media.video.VideoDraft
import app.calc.scientific.ui.theme.Palette
import app.calc.scientific.ui.theme.ThemeMode

/**
 * Erreur non rattrapée d'une tâche de session (envoi, relève, action de groupe) : notée au journal des
 * incidents et ignorée. Sans ce garde-fou, une session fermée au verrouillage en pleine tâche ferait
 * planter l'app.
 */
private val SESSION_ERRORS = CoroutineExceptionHandler { _, t ->
    Log.w("calc.session", "tâche de session : ${t.message}")
    Incidents.record("tâche de session", t)
}

/** Une session déverrouillée : la base ouverte et ce qui en dépend. Fermée au verrouillage. */
class Session internal constructor(
    context: Context,
    val db: AppDatabase,
    private val dbKey: ByteArray,
    val scope: CoroutineScope,
    dropBox: DropBox?,
    /**
     * Espace factice ouvert par le code leurre : sa propre base, aucun réseau, aucun accès au courrier
     * rangé ni aux réglages de l'appareil. Il ressemble en tout au vrai.
     */
    val decoy: Boolean = false
) {
    val repo = ChatRepository(db, scope).also { it.startExpiryJob() }

    /** Journal des incidents, dans la base chiffrée. L'espace factice n'y reçoit rien de l'appareil. */
    val incidents = IncidentStore(db.kvDao())

    /** Lien au mesh : ouvert seulement pendant la session, coupé au verrouillage. */
    val mesh = MeshClient(scope, offline = decoy)

    /**
     * Courrier : contacts, demandes, messages. Branché sur le mesh avant son démarrage.
     * Les états Olm sont sérialisés avec une clé dérivée de celle de la base, effacée au verrouillage.
     */
    val post = PostOffice(db, scope, mesh, repo, dropBox, Crypto.hkdf(dbKey, OLM_SALT, "pickle")).also { it.start() }

    init {
        if (!decoy) Incidents.attach { i -> scope.launch { incidents.add(i) } }
        mesh.start()
        // Première ouverture : conversations crédibles ; ensuite, quelques messages récents si elles ont vieilli.
        if (decoy) scope.launch { Decoy.prepare(post, db, System.currentTimeMillis()) }
    }

    /** Détecteur de visages, chargé au premier usage. */
    private val detector = lazy { FaceDetector(context.applicationContext) }

    /** Photo en cours de préparation : en mémoire seulement, vidée au verrouillage. */
    val photo = PhotoDraft<Bitmap>(scope) { detector.value.detect(it) }

    /** Vidéo en attente de traitement : en mémoire seulement, vidée au verrouillage. */
    val video = VideoDraft()

    /** Détection des visages d'une vidéo : seuil abaissé, mieux vaut un masque de trop qu'un visage visible. */
    val videoFaces: (Bitmap) -> List<Face> = { detector.value.detect(it, VIDEO_THRESHOLD) }

    internal fun close() {
        if (!decoy) Incidents.detach()
        photo.clear()
        video.clear()
        // Une détection en cours garde le détecteur jusqu'à sa fin : fermeture hors du fil de l'interface.
        if (detector.isInitialized()) Thread({ detector.value.close() }, "detector-close").start()
        mesh.stop()
        scope.cancel()
        post.close()
        db.close()
        dbKey.fill(0) // la clé ne survit pas au verrouillage
    }

    private companion object {
        val OLM_SALT = "calc-olm-v1".toByteArray()
        const val VIDEO_THRESHOLD = 0.4f
    }
}

sealed interface LockState {
    /** Premier lancement (ou après effacement) : choisir les PIN. */
    data object NeedsSetup : LockState
    /** Façade calculatrice. */
    data object Locked : LockState
    data class Unlocked(val session: Session) : LockState
}

enum class AttemptOutcome { UNLOCKED, WIPED, NO_MATCH }

/**
 * Source de vérité unique de l'état de verrouillage.
 *
 * - Toute mise en arrière-plan de l'app verrouille ([onAppBackgrounded]) : base fermée, clé effacée.
 * - Exception explicite : une activité externe lancée par nous (scanner QR) — voir [expectExternalActivity].
 */
class AppLock(
    private val context: Context,
    private val vault: Vault
) {
    private val _state = MutableStateFlow<LockState>(
        if (vault.isConfigured()) LockState.Locked else LockState.NeedsSetup
    )
    val state: StateFlow<LockState> = _state.asStateFlow()

    private val mutex = Mutex()
    private val dropBox = DropBox(context)
    @Volatile private var externalActivityInFlight = false

    /** Premier lancement : configure les PIN puis revient à la calculatrice (verrouillée). */
    suspend fun setup(secretPin: String, duressPin: String) = mutex.withLock {
        withContext(Dispatchers.Default) {
            wipeFiles() // repart d'une ardoise vierge (restes d'une installation précédente)
            val key = vault.setup(secretPin, duressPin)
            // Crée le fichier de base avec la nouvelle clé, puis le referme aussitôt.
            withContext(Dispatchers.IO) {
                AppDatabase.open(context, key).also { it.openHelper.writableDatabase }.close()
                createDecoyFiller()
            }
            key.fill(0)
        }
        _state.value = LockState.Locked
    }

    /** Appui long sur « = ». Calculs coûteux hors du fil d'interface. */
    suspend fun attempt(pin: String): AttemptOutcome = mutex.withLock {
        if (_state.value !is LockState.Locked) return@withLock AttemptOutcome.NO_MATCH
        // Rien qui ressemble à un PIN valide : on ne fait même pas le calcul.
        if (pin.length !in PinPolicy.MIN_LENGTH..PinPolicy.MAX_LENGTH) return@withLock AttemptOutcome.NO_MATCH
        // Trop d'essais ratés : le code est vérifié comme d'habitude (même durée), mais seul le code
        // d'effacement agit ; le bon code n'ouvre pas, et rien ne le laisse deviner.
        val guard = AttemptGuard.load(context)
        val now = System.currentTimeMillis()
        val blocked = AttemptGuard.blocked(guard, now, AttemptGuard.enabled(context))
        val r = withContext(Dispatchers.Default) { vault.unlock(pin) }
        val code = when (r) {
            is Vault.UnlockResult.Secret -> AttemptGuard.Code.SECRET
            Vault.UnlockResult.Duress -> AttemptGuard.Code.DURESS
            is Vault.UnlockResult.Decoy -> AttemptGuard.Code.DECOY
            Vault.UnlockResult.NoMatch -> AttemptGuard.Code.NONE
        }
        when (AttemptGuard.verdict(blocked, code)) {
            AttemptGuard.Verdict.OPEN -> {
                r as Vault.UnlockResult.Secret
                val db = withContext(Dispatchers.IO) {
                    AppDatabase.open(context, r.dbKey).also { it.openHelper.writableDatabase }
                }
                applyTheme(db)
                _state.value = LockState.Unlocked(
                    Session(context, db, r.dbKey, CoroutineScope(SupervisorJob() + Dispatchers.IO + SESSION_ERRORS), dropBox)
                )
                ResultService.clearResult(context)
                Inactivity.recordUnlock(context)
                AttemptGuard.save(context, AttemptGuard.succeeded())
                // Installation antérieure au code leurre : emplacement et base factice créés, remplis au hasard.
                if (vault.ensureDecoySlot()) withContext(Dispatchers.IO) { createDecoyFiller() }
                AttemptOutcome.UNLOCKED
            }
            AttemptGuard.Verdict.DECOY -> {
                r as Vault.UnlockResult.Decoy
                val db = withContext(Dispatchers.IO) {
                    AppDatabase.open(context, r.dbKey, AppDatabase.DECOY_NAME).also { it.openHelper.writableDatabase }
                }
                applyTheme(db)
                _state.value = LockState.Unlocked(
                    Session(context, db, r.dbKey, CoroutineScope(SupervisorJob() + Dispatchers.IO + SESSION_ERRORS), dropBox = null, decoy = true)
                )
                // Comme le bon code : compteur des essais remis à zéro. Mais ni le décompte d'inactivité
                // (les vraies données restent effacées à l'échéance), ni la notification du service.
                AttemptGuard.save(context, AttemptGuard.succeeded())
                AttemptOutcome.UNLOCKED
            }
            AttemptGuard.Verdict.WIPE -> {
                withContext(Dispatchers.IO) { wipeEverything() }
                // On reste sur la calculatrice (état Locked) : l'effacement est silencieux.
                // Le coffre n'étant plus configuré, tout nouvel essai échoue comme un PIN faux,
                // et au prochain démarrage l'app, vierge, proposera une configuration.
                AttemptOutcome.WIPED
            }
            AttemptGuard.Verdict.FAIL -> {
                AttemptGuard.save(context, AttemptGuard.failed(guard, now))
                AttemptOutcome.NO_MATCH
            }
            AttemptGuard.Verdict.IGNORE -> {
                // Clé de base éventuellement déchiffrée : effacée de la mémoire, rien n'est ouvert.
                (r as? Vault.UnlockResult.Secret)?.dbKey?.fill(0)
                (r as? Vault.UnlockResult.Decoy)?.dbKey?.fill(0)
                AttemptOutcome.NO_MATCH
            }
        }
    }

    suspend fun changePins(currentSecret: String, newSecret: String, newDuress: String): Boolean =
        withContext(Dispatchers.Default) { vault.changePins(currentSecret, newSecret, newDuress) }

    fun protectionLevel(): ProtectionLevel = vault.protectionLevel()

    /** « Tout effacer maintenant » (Réglages) : même destruction que le code d'effacement, puis configuration. */
    suspend fun wipeNow() = mutex.withLock {
        withContext(Dispatchers.IO) { wipeEverything() }
        _state.value = LockState.NeedsSetup
    }

    /** Verrouille immédiatement (bouton, retour arrière, mise en arrière-plan). */
    fun lock() {
        val current = _state.value
        if (current is LockState.Unlocked) {
            _state.value = LockState.Locked
            current.session.close()
            // Le thème de l'espace privé ne doit pas déteindre sur la calculatrice.
            Palette.mode = ThemeMode.DARK
        }
    }

    /** Thème de l'espace qui s'ouvre, lu avant l'ouverture pour éviter un éclair de l'autre thème. */
    private suspend fun applyTheme(db: AppDatabase) {
        Palette.mode = ThemeMode.of(withContext(Dispatchers.IO) { db.kvDao().get(ChatRepository.KEY_THEME) })
    }

    /** Appelé par le cycle de vie du processus (ON_STOP). */
    fun onAppBackgrounded() {
        if (externalActivityInFlight) return
        lock()
    }

    /** À encadrer autour d'un écran externe lancé par nous (scanner QR Google). */
    fun expectExternalActivity(inFlight: Boolean) {
        externalActivityInFlight = inFlight
    }

    /**
     * Effacement après une longue inactivité, si l'option est active et le délai dépassé : même
     * destruction que le code d'effacement, silencieuse. Rend vrai si tout a été effacé.
     */
    fun wipeIfInactive(): Boolean {
        if (!vault.isConfigured() || !Inactivity.shouldWipe(context)) return false
        wipeEverything()
        _state.value = LockState.NeedsSetup
        return true
    }

    /** Après effacement, l'app redevient vierge : au prochain démarrage → configuration. */
    fun isConfigured() = vault.isConfigured()

    // ------------------------------------------------------------ code leurre

    /**
     * Choisit le code leurre : nouvelle base factice (l'ancienne est supprimée), garnie à sa première
     * ouverture. Faux si le code est celui d'un des deux autres.
     */
    suspend fun setDecoy(pin: String): Boolean = withContext(Dispatchers.Default) {
        val key = vault.setDecoy(pin) ?: return@withContext false
        withContext(Dispatchers.IO) {
            context.deleteDatabase(AppDatabase.DECOY_NAME)
            AppDatabase.open(context, key, AppDatabase.DECOY_NAME).apply { openHelper.writableDatabase; close() }
        }
        key.fill(0)
        true
    }

    /** Retire le code leurre : emplacement et base factice remplacés par du hasard (même forme). */
    suspend fun clearDecoy() = withContext(Dispatchers.Default) {
        vault.clearDecoy()
        withContext(Dispatchers.IO) { createDecoyFiller() }
    }

    /** Le code [pin] est-il le code leurre ? */
    suspend fun collidesWithDecoy(pin: String): Boolean = withContext(Dispatchers.Default) { vault.collidesWithDecoy(pin) }

    /** Base factice illisible (clé aléatoire oubliée) : sa présence ne dit pas si un code leurre existe. */
    private fun createDecoyFiller() {
        context.deleteDatabase(AppDatabase.DECOY_NAME)
        val key = ByteArray(32).also(java.security.SecureRandom()::nextBytes)
        AppDatabase.open(context, key, AppDatabase.DECOY_NAME).apply { openHelper.writableDatabase; close() }
        key.fill(0)
    }

    private fun wipeEverything() {
        lock()
        ResultService.stop(context)
        BackgroundPrefs.setEnabled(context, false)
        dropBox.wipe()
        Incidents.clear()
        vault.wipe()
        Inactivity.clear(context)
        wipeFiles()
    }

    private fun wipeFiles() {
        // Toutes les bases (la nôtre et celles d'éventuelles bibliothèques), puis tous les fichiers privés.
        context.deleteDatabase(AppDatabase.FILE_NAME)
        context.databaseList().forEach { context.deleteDatabase(it) }
        listOf(context.filesDir, context.cacheDir, context.noBackupFilesDir, context.codeCacheDir)
            .forEach { dir -> dir.listFiles()?.forEach(File::deleteRecursively) }
        // Préférences : déjà vidées (coffre, réception, inactivité) ; leurs fichiers disparaissent aussi.
        File(context.applicationInfo.dataDir, "shared_prefs").listFiles()?.forEach(File::delete)
    }
}
