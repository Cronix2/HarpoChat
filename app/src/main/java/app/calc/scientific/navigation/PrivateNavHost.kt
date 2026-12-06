// SPDX-License-Identifier: MIT
package app.calc.scientific.navigation

import app.calc.scientific.messaging.NewBroadcastScreen
import app.calc.scientific.ui.theme.Palette
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import android.app.Activity
import app.calc.scientific.settings.DecoyCodeScreen
import app.calc.scientific.settings.IncidentsScreen
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import app.calc.scientific.media.CameraScreen
import app.calc.scientific.media.PhotoEditorScreen
import app.calc.scientific.media.PhotoLoader
import app.calc.scientific.media.voice.VoiceScreen
import app.calc.scientific.media.MaskBaker
import app.calc.scientific.media.render
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.calc.scientific.messaging.AddContactScreen
import app.calc.scientific.messaging.AttachmentPost
import app.calc.scientific.messaging.ChatRoute
import app.calc.scientific.messaging.MediaGalleryScreen
import app.calc.scientific.messaging.ConversationsScreen
import app.calc.scientific.messaging.GroupInfoScreen
import app.calc.scientific.messaging.NewGroupScreen
import app.calc.scientific.messaging.VerifyContactScreen
import app.calc.scientific.media.video.VideoCameraScreen
import app.calc.scientific.media.video.VideoDraft
import app.calc.scientific.media.video.VideoScreen
import app.calc.scientific.media.video.VideoPlayerScreen
import app.calc.scientific.security.AppLock
import app.calc.scientific.security.Session
import app.calc.scientific.settings.ChangeCodesScreen
import app.calc.scientific.settings.SettingsScreen
import app.calc.scientific.ui.Motion

private object Routes {
    const val CONVERSATIONS = "conversations"
    const val CHAT = "chat/{threadId}"
    const val ADD = "add"
    const val SETTINGS = "settings"
    const val CODES = "codes"
    const val DECOY = "decoy"
    const val INCIDENTS = "incidents"
    const val NEW_GROUP = "group/new"
    const val NEW_BROADCAST = "broadcast/new"
    const val BROADCAST_ADD = "broadcast/{listId}/add"
    const val GROUP_INVITE = "group/{groupId}/invite"
    const val GROUP_INFO = "group/{groupId}"
    const val CAMERA = "camera/{threadId}"
    const val PHOTO = "photo/{threadId}"
    const val VOICE = "voice/{threadId}"
    const val VERIFY = "verify/{threadId}"
    const val VIDEO_CAMERA = "videocam/{threadId}"
    const val VIDEO = "video/{threadId}"
    const val PLAYER = "player/{messageId}"
    const val MEDIA = "media"
    const val THREAD_MEDIA = "media/{threadId}"
    fun chat(id: String) = "chat/$id"
    fun groupInvite(id: String) = "group/$id/invite"
    fun broadcastAdd(id: String) = "broadcast/$id/add"
    fun groupInfo(id: String) = "group/$id"
    fun camera(id: String) = "camera/$id"
    fun photo(id: String) = "photo/$id"
    fun voice(id: String) = "voice/$id"
    fun verify(id: String) = "verify/$id"
    fun videoCamera(id: String) = "videocam/$id"
    fun video(id: String) = "video/$id"
    fun player(id: String) = "player/$id"
    fun media(id: String) = "media/$id"
}

/**
 * Espace privé (déverrouillé). Il n'existe que pendant une [Session] :
 * au verrouillage, ce graphe disparaît et sa pile de navigation avec lui.
 */
@Composable
fun PrivateNavHost(session: Session, appLock: AppLock) {
    // Icônes des barres système lisibles sur le thème courant ; claires de nouveau à la fermeture.
    val view = LocalView.current
    val light = Palette.isLight
    SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            (view.context as? Activity)?.window?.let { w ->
                WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false }
            }
        }
    }
    val nav = rememberNavController()
    val protection = remember { appLock.protectionLevel() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Photo : la conversation qui l'attend, le temps du sélecteur du système.
    var photoThread by rememberSaveable { mutableStateOf<String?>(null) }
    fun openEditor(threadId: String, bitmap: Bitmap) {
        session.photo.start(threadId, bitmap)
        nav.navigate(Routes.photo(threadId)) { popUpTo(Routes.chat(threadId)) }
    }
    // Sélecteur de photos du système : aucune permission ; le verrouillage automatique l'ignore.
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        appLock.expectExternalActivity(false)
        val threadId = photoThread ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { runCatching { PhotoLoader.load(context.contentResolver, uri) }.getOrNull() }
            if (bmp == null) Toast.makeText(context, "Photo illisible", Toast.LENGTH_SHORT).show()
            else openEditor(threadId, bmp)
        }
    }
    // Vidéo de la galerie : lue sans copie, par son descripteur, une fois le sélecteur refermé.
    var videoThread by rememberSaveable { mutableStateOf<String?>(null) }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        appLock.expectExternalActivity(false)
        val threadId = videoThread ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        session.video.start(threadId, VideoDraft.Source.Gallery(uri))
        nav.navigate(Routes.video(threadId)) { popUpTo(Routes.chat(threadId)) }
    }
    fun openVideoGallery(threadId: String) {
        videoThread = threadId
        appLock.expectExternalActivity(true)
        pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }
    fun openGallery(threadId: String) {
        photoThread = threadId
        appLock.expectExternalActivity(true)
        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    NavHost(
        navController = nav,
        startDestination = Routes.CONVERSATIONS,
        // Ressorts plutôt que durées fixes : l'écran arrive, dépasse à peine et se pose.
        enterTransition = { slideInHorizontally(Motion.screen) { it / 4 } + fadeIn(tween(220)) },
        exitTransition = { slideOutHorizontally(Motion.screen) { -it / 12 } + fadeOut(tween(200)) },
        popEnterTransition = { slideInHorizontally(Motion.screen) { -it / 12 } + fadeIn(tween(220)) },
        popExitTransition = { slideOutHorizontally(Motion.screen) { it / 4 } + fadeOut(tween(200)) }
    ) {
        composable(Routes.CONVERSATIONS) {
            // Retour depuis la racine = on referme l'espace privé (retour à la calculatrice).
            BackHandler(onBack = appLock::lock)
            ConversationsScreen(
                session = session,
                protection = protection,
                onOpenThread = { nav.navigate(Routes.chat(it)) },
                onAddContact = { nav.navigate(Routes.ADD) },
                onNewGroup = { nav.navigate(Routes.NEW_GROUP) },
                onNewBroadcast = { nav.navigate(Routes.NEW_BROADCAST) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onLock = appLock::lock,
                onOpenMedia = { nav.navigate(Routes.MEDIA) }
            )
        }
        composable(Routes.MEDIA) {
            MediaGalleryScreen(session, null, onBack = { nav.popBackStack() }, onOpenVideo = { nav.navigate(Routes.player(it)) })
        }
        composable(Routes.THREAD_MEDIA, arguments = listOf(navArgument("threadId") { type = NavType.StringType })) { entry ->
            MediaGalleryScreen(session, entry.arguments?.getString("threadId").orEmpty(), onBack = { nav.popBackStack() }, onOpenVideo = { nav.navigate(Routes.player(it)) })
        }
        composable(Routes.CHAT, arguments = listOf(navArgument("threadId") { type = NavType.StringType })) { entry ->
            ChatRoute(
                session, entry.arguments?.getString("threadId").orEmpty(),
                onBack = { nav.popBackStack() },
                onOpenGroupInfo = { nav.navigate(Routes.groupInfo(it)) },
                onOpenThread = { id -> nav.navigate(Routes.chat(id)) { popUpTo(Routes.CONVERSATIONS) } },
                onCamera = { nav.navigate(Routes.camera(entry.arguments?.getString("threadId").orEmpty())) },
                onGallery = { openGallery(entry.arguments?.getString("threadId").orEmpty()) },
                onVoice = { nav.navigate(Routes.voice(entry.arguments?.getString("threadId").orEmpty())) },
                onVerify = { nav.navigate(Routes.verify(entry.arguments?.getString("threadId").orEmpty())) },
                onAddContact = { nav.navigate(Routes.ADD) },
                onVideo = { nav.navigate(Routes.videoCamera(entry.arguments?.getString("threadId").orEmpty())) },
                onVideoGallery = { openVideoGallery(entry.arguments?.getString("threadId").orEmpty()) },
                onOpenVideo = { id -> nav.navigate(Routes.player(id)) },
                onOpenMedia = { nav.navigate(Routes.media(entry.arguments?.getString("threadId").orEmpty())) },
                onAddRecipients = { nav.navigate(Routes.broadcastAdd(entry.arguments?.getString("threadId").orEmpty())) }
            )
        }
        composable(Routes.VIDEO_CAMERA, arguments = listOf(navArgument("threadId") { type = NavType.StringType })) { entry ->
            val threadId = entry.arguments?.getString("threadId").orEmpty()
            VideoCameraScreen(
                onRecorded = { mp4 ->
                    session.video.start(threadId, VideoDraft.Source.Recorded(mp4))
                    nav.navigate(Routes.video(threadId)) { popUpTo(Routes.chat(threadId)) }
                },
                onUseGallery = { nav.popBackStack(); openVideoGallery(threadId) },
                onClose = { nav.popBackStack() },
                onExternal = appLock::expectExternalActivity
            )
        }
        composable(Routes.PLAYER, arguments = listOf(navArgument("messageId") { type = NavType.StringType })) { entry ->
            VideoPlayerScreen(session, entry.arguments?.getString("messageId").orEmpty(), onClose = {
                if (nav.currentDestination?.route == Routes.PLAYER) nav.popBackStack()
            })
        }
        composable(Routes.VIDEO, arguments = listOf(navArgument("threadId") { type = NavType.StringType })) {
            // Un seul retour, même si « Envoyer » et le retour arrivent ensemble.
            VideoScreen(session, onDone = { if (nav.currentDestination?.route == Routes.VIDEO) nav.popBackStack() })
        }
        composable(Routes.VERIFY, arguments = listOf(navArgument("threadId") { type = NavType.StringType })) { entry ->
            VerifyContactScreen(session, appLock, entry.arguments?.getString("threadId").orEmpty(), onBack = { nav.popBackStack() })
        }
        composable(Routes.CAMERA, arguments = listOf(navArgument("threadId") { type = NavType.StringType })) { entry ->
            val threadId = entry.arguments?.getString("threadId").orEmpty()
            CameraScreen(
                onCaptured = { openEditor(threadId, it) },
                onUseGallery = { nav.popBackStack(); openGallery(threadId) },
                onClose = { nav.popBackStack() },
                onExternal = appLock::expectExternalActivity
            )
        }
        composable(Routes.VOICE, arguments = listOf(navArgument("threadId") { type = NavType.StringType })) { entry ->
            val threadId = entry.arguments?.getString("threadId").orEmpty()
            // Un seul retour, même si « Envoyer » et le retour arrivent ensemble.
            fun leave() { if (nav.currentDestination?.route == Routes.VOICE) nav.popBackStack() }
            VoiceScreen(
                onSend = { note, spoiler ->
                    // Envoi dans la portée de session : il survit à la navigation, pas au verrouillage.
                    session.scope.launch {
                        runCatching { session.post.attachments.send(threadId, note.adts, AttachmentPost.Media.Voice(note.durationMs, note.waveform), spoiler) }
                    }
                    leave()
                },
                onClose = ::leave,
                onExternal = appLock::expectExternalActivity
            )
        }
        composable(Routes.PHOTO, arguments = listOf(navArgument("threadId") { type = NavType.StringType })) {
            // Un seul retour : vider le brouillon fait se refermer l'éditeur pendant son animation de sortie.
            fun leave() {
                if (nav.currentDestination?.route == Routes.PHOTO) nav.popBackStack()
                session.photo.clear()
            }
            PhotoEditorScreen(
                session.photo,
                onClose = ::leave,
                onSend = { bitmap, masks, spoiler ->
                    val threadId = session.photo.threadId
                    // Gravure et envoi dans la portée de session : ils survivent à la navigation, pas au verrouillage.
                    if (threadId != null) session.scope.launch {
                        val jpeg = withContext(Dispatchers.Default) { MaskBaker.render(bitmap, masks) }
                        runCatching { session.post.attachments.send(threadId, jpeg, AttachmentPost.Media.Photo(bitmap.width, bitmap.height), spoiler) }
                    }
                    leave()
                }
            )
        }
        composable(Routes.NEW_BROADCAST) {
            NewBroadcastScreen(session, listId = null, onBack = { nav.popBackStack() }) { id ->
                nav.navigate(Routes.chat(id)) { popUpTo(Routes.CONVERSATIONS) }
            }
        }
        composable(Routes.BROADCAST_ADD, arguments = listOf(navArgument("listId") { type = NavType.StringType })) { entry ->
            NewBroadcastScreen(session, listId = entry.arguments?.getString("listId").orEmpty(), onBack = { nav.popBackStack() }) {
                nav.popBackStack()
            }
        }
        composable(Routes.NEW_GROUP) {
            NewGroupScreen(session, groupId = null, onBack = { nav.popBackStack() }) { id ->
                nav.navigate(Routes.chat(id)) { popUpTo(Routes.CONVERSATIONS) }
            }
        }
        composable(Routes.GROUP_INVITE, arguments = listOf(navArgument("groupId") { type = NavType.StringType })) { entry ->
            NewGroupScreen(session, groupId = entry.arguments?.getString("groupId").orEmpty(), onBack = { nav.popBackStack() }) {
                nav.popBackStack()
            }
        }
        composable(Routes.GROUP_INFO, arguments = listOf(navArgument("groupId") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("groupId").orEmpty()
            GroupInfoScreen(
                session, id,
                onBack = { nav.popBackStack() },
                onInvite = { nav.navigate(Routes.groupInvite(id)) },
                onOpenMedia = { nav.navigate(Routes.media(id)) },
                onDissolved = { nav.popBackStack() }
            )
        }
        composable(Routes.ADD) {
            AddContactScreen(
                session = session,
                appLock = appLock,
                onBack = { nav.popBackStack() },
                onOpenThread = { id -> nav.navigate(Routes.chat(id)) { popUpTo(Routes.CONVERSATIONS) } }
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(session, appLock, onBack = { nav.popBackStack() }, onChangeCodes = { nav.navigate(Routes.CODES) }, onDecoy = { nav.navigate(Routes.DECOY) }, onIncidents = { nav.navigate(Routes.INCIDENTS) })
        }
        composable(Routes.CODES) { ChangeCodesScreen(appLock, onBack = { nav.popBackStack() }) }
        composable(Routes.DECOY) { DecoyCodeScreen(session, appLock, onBack = { nav.popBackStack() }) }
        composable(Routes.INCIDENTS) { IncidentsScreen(session, onBack = { nav.popBackStack() }) }
    }
}
