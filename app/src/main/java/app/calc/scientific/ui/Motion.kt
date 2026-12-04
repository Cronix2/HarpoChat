// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset

/**
 * Mouvement de l'app : des ressorts légers plutôt que des durées fixes. Un geste suivi d'une
 * réponse souple se lit comme « ça marche », là où un saut sec se lit comme un défaut.
 */
object Motion {
    /** Ressort des éléments qui apparaissent ou se déplacent (listes, bulles) : un léger rebond. */
    fun <T> soft(visibility: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = visibility)

    /** Ressort des écrans qui glissent (navigation). */
    val screen: FiniteAnimationSpec<IntOffset> =
        spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset.VisibilityThreshold)

    /** Échelle d'un élément appuyé. */
    const val PRESSED = 0.96f
}

/** Réduit légèrement l'élément pendant l'appui, puis le relâche avec un rebond. */
fun Modifier.pressScale(interaction: MutableInteractionSource): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) Motion.PRESSED else 1f,
        spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "appui"
    )
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** `clickable` avec la réaction souple à l'appui. */
fun Modifier.bouncyClickable(role: Role? = null, onClickLabel: String? = null, onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    this.pressScale(interaction).clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), role = role, onClickLabel = onClickLabel, onClick = onClick)
}

/** Source d'interaction mémorisée, pour les boutons Material qui en acceptent une. */
@Composable
fun rememberPress(): MutableInteractionSource = remember { MutableInteractionSource() }
