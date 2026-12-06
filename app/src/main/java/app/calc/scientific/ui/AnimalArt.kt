// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.calc.scientific.data.THREAD_GROUP
import app.calc.scientific.data.ThreadSummary
import app.calc.scientific.e2e.unhex
import app.calc.scientific.ui.theme.LineIcons
import app.calc.scientific.ui.theme.Palette
import app.calc.scientific.e2e.Crypto
import app.calc.scientific.messaging.GroupNames

/**
 * Dessins des animaux (fichier `assets/animals.txt`, tracés de game-icons.net sous licence CC BY 3.0,
 * auteurs cités dans le fichier, dans « À propos » et dans le README).
 */
class AnimalArt(val drawings: Map<String, String>, val generic: String?) {
    companion object {
        @Volatile private var loaded: AnimalArt? = null

        /** Chargé une fois, à la première image affichée. */
        fun get(ctx: Context): AnimalArt = loaded ?: synchronized(this) {
            loaded ?: parse(ctx.assets.open("animals.txt").bufferedReader().use { it.readText() }).also { loaded = it }
        }

        /** Lignes `I <icône> <tracé>` puis `A <animal> <icône>` ; `A * <icône>` donne le dessin générique. */
        fun parse(text: String): AnimalArt {
            val icons = HashMap<String, String>()
            val animals = HashMap<String, String>()
            var generic: String? = null
            text.lineSequence().forEach { line ->
                val parts = line.split(' ', limit = 3)
                if (parts.size < 3) return@forEach
                when (parts[0]) {
                    "I" -> icons[parts[1]] = parts[2]
                    "A" -> icons[parts[2]]?.let { d -> if (parts[1] == "*") generic = d else animals[parts[1]] = d }
                }
            }
            return AnimalArt(animals, generic)
        }
    }
}

/** Image d'un contact, d'un membre ou d'un groupe : un animal (nul pour un groupe) sur un fond d'une des [Avatars.TONES] teintes. */
data class AvatarArt(val animal: String?, val tone: Int)

/**
 * L'image ne dépend que de clés : personne ne la choisit, et renommer un contact ne la change pas.
 * L'animal est celui du nom généré ; la teinte du fond vient de la même clé.
 */
object Avatars {
    const val TONES = 12

    /** Contact : l'animal de son nom généré à l'ajout, tiré de sa clé d'identité. */
    fun forContact(identityKey: ByteArray) = AvatarArt(GroupNames.animalOf(GroupNames.contactName(identityKey)), tone("contact", identityKey))

    /** Membre d'un groupe que je ne connais pas : l'animal de son nom dans ce groupe. */
    fun forMember(generatedName: String, signingKey: ByteArray) = AvatarArt(GroupNames.animalOf(generatedName), tone("member", signingKey))

    /** Groupe : pas d'animal (son nom est choisi par l'administrateur), une teinte tirée de son identifiant. */
    fun forGroup(groupId: ByteArray) = AvatarArt(null, tone("group", groupId))

    private fun tone(kind: String, key: ByteArray): Int =
        (Crypto.sha256("calc-avatar-tone-v1-$kind".toByteArray(), key)[0].toInt() and 0xff) % TONES
}

/** Image d'une conversation : groupe, contact actuel, ou nulle (ancien contact : initiale). */
fun ThreadSummary.art(): AvatarArt? = when {
    kind == THREAD_GROUP -> Avatars.forGroup(id.unhex())
    else -> peerIdentity?.let(Avatars::forContact)
}

/** Tracés déjà lus, par dessin : une liste de conversations ne relit pas le même animal. */
private val paths = HashMap<String, Path>()

private fun pathOf(d: String): Path = synchronized(paths) { paths.getOrPut(d) { PathParser().parsePathString(d).toPath() } }

/**
 * Avatar dessiné : l'animal clair sur un fond sombre de sa teinte, ou le pictogramme du groupe.
 * Un contact vérifié porte un anneau d'accent.
 */
@Composable
internal fun AnimalAvatar(art: AvatarArt, size: Dp, highlighted: Boolean) {
    val ctx = LocalContext.current
    val drawing = remember(art.animal) { art.animal?.let { a -> AnimalArt.get(ctx).let { it.drawings[a] ?: it.generic }?.let(::pathOf) } }
    val hue = art.tone * (360f / Avatars.TONES)
    val fg = Color.hsl(hue, 0.55f, 0.80f)
    Box(
        Modifier.size(size).clip(CircleShape).background(Color.hsl(hue, 0.30f, 0.22f))
            .then(if (highlighted) Modifier.border(2.dp, Palette.Mint, CircleShape) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        if (drawing != null) {
            Canvas(Modifier.fillMaxSize(0.66f)) {
                withTransform({ scale(this.size.width / 512f, this.size.height / 512f, pivot = Offset.Zero) }) { drawPath(drawing, fg) }
            }
        } else {
            Icon(LineIcons.Users, null, tint = fg, modifier = Modifier.fillMaxSize(0.5f))
        }
    }
}
