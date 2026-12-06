// SPDX-License-Identifier: MIT
package app.calc.scientific.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Choix du thème de l'espace privé (Réglages). */
enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "Comme le téléphone"), DARK("dark", "Sombre"), LIGHT("light", "Clair");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: DARK
    }
}

/** Les couleurs d'un thème. */
class SilenceColors(
    val ink: Color, val sheet: Color, val surface: Color, val surfaceHigh: Color, val line: Color, val scrim: Color,
    val text: Color, val textSoft: Color, val muted: Color, val faint: Color,
    val mint: Color, val onMint: Color, val mintText: Color, val mintAvatar: Color, val mintBubble: Color,
    val mintBubbleMeta: Color, val mintPanel: Color, val mintPanelLine: Color, val mintTrack: Color, val mintChip: Color,
    val avatar: Color, val avatarText: Color,
    val amber: Color, val amberBg: Color, val danger: Color, val dangerBg: Color, val dangerLine: Color,
    val readTick: Color, val highlight: Color, val onHighlight: Color, val quoteBg: Color, val spoilerVeil: Color,
    val handle: Color, val card: Color, val spoilerInk: Color
)

/**
 * Palette « Silence » de l'espace privé : encre, un seul accent vert d'eau, ambre réservé aux
 * alertes, rouge doux réservé aux actions destructrices. (La façade calculatrice a sa propre
 * palette, volontairement banale : CalcColors.)
 *
 * Deux thèmes, sombre et clair (décision du porteur du projet, 2026-12-06). Chaque couleur se lit
 * dans le thème courant : un écran qui lit `Palette.Ink` se redessine quand le thème change.
 */
object Palette {
    val DarkColors = SilenceColors(
        ink = Color(0xFF0B0D10), sheet = Color(0xFF12151A), surface = Color(0xFF15181D), surfaceHigh = Color(0xFF1E242B),
        line = Color(0xFF1E2228), scrim = Color(0x99050608),
        text = Color(0xFFE9EDF0), textSoft = Color(0xFFC9D0D6), muted = Color(0xFF8A949E), faint = Color(0xFF6F7983),
        mint = Color(0xFF8FD6B8), onMint = Color(0xFF0B0D10), mintText = Color(0xFFBFEBD8), mintAvatar = Color(0xFF1C2A25),
        mintBubble = Color(0xFF1C3A30), mintBubbleMeta = Color(0xFF9DCDB8), mintPanel = Color(0xFF111A17),
        mintPanelLine = Color(0xFF1E2E28), mintTrack = Color(0xFF2B4A3F), mintChip = Color(0xFF16241F),
        avatar = Color(0xFF1F2229), avatarText = Color(0xFFD5DAE0),
        amber = Color(0xFFF0C27A), amberBg = Color(0xFF221B12), danger = Color(0xFFFF9B8A), dangerBg = Color(0xFF1A1210),
        dangerLine = Color(0xFF4A2A26),
        readTick = Color(0xFF7FD3FF), highlight = Color(0xFF6B5A1E), onHighlight = Color(0xFFFFF4CC),
        quoteBg = Color(0x22000000), spoilerVeil = Color(0xFF232930),
        handle = Color(0xFF2E343C), card = Color(0xFF181C22), spoilerInk = Color(0xFF39424C)
    )

    val LightColors = SilenceColors(
        ink = Color(0xFFF6F8F7), sheet = Color(0xFFFFFFFF), surface = Color(0xFFECF0EE), surfaceHigh = Color(0xFFDDE3E0),
        line = Color(0xFFDCE2DF), scrim = Color(0x66000000),
        text = Color(0xFF101418), textSoft = Color(0xFF2E363D), muted = Color(0xFF5B6670), faint = Color(0xFF6E7983),
        mint = Color(0xFF1B7F5C), onMint = Color(0xFFFFFFFF), mintText = Color(0xFF0E3B2C), mintAvatar = Color(0xFFD4EEE3),
        mintBubble = Color(0xFFD3F0E3), mintBubbleMeta = Color(0xFF3B735D), mintPanel = Color(0xFFE6F5EE),
        mintPanelLine = Color(0xFFC5E6D7), mintTrack = Color(0xFFB9DDCD), mintChip = Color(0xFFDCF1E8),
        avatar = Color(0xFFE2E6E9), avatarText = Color(0xFF2B3238),
        amber = Color(0xFF8A5A00), amberBg = Color(0xFFFBF0DC), danger = Color(0xFFB3261E), dangerBg = Color(0xFFFCEBE8),
        dangerLine = Color(0xFFF0C4BC),
        readTick = Color(0xFF1570B0), highlight = Color(0xFFFFE58A), onHighlight = Color(0xFF3A2E00),
        quoteBg = Color(0x12000000), spoilerVeil = Color(0xFFD2D8DC),
        handle = Color(0xFFC7CED3), card = Color(0xFFF0F3F2), spoilerInk = Color(0xFF9AA5AD)
    )

    /** Thème choisi ; [systemDark] est tenu à jour par la racine de l'interface. */
    var mode by mutableStateOf(ThemeMode.DARK)
    var systemDark by mutableStateOf(true)

    val isLight: Boolean get() = when (mode) { ThemeMode.LIGHT -> true; ThemeMode.DARK -> false; ThemeMode.SYSTEM -> !systemDark }
    val current: SilenceColors get() = if (isLight) LightColors else DarkColors

    // Fonds et surfaces
    val Ink get() = current.ink
    val Sheet get() = current.sheet
    val Surface get() = current.surface
    val SurfaceHigh get() = current.surfaceHigh
    val Line get() = current.line
    val Scrim get() = current.scrim

    // Texte
    val Text get() = current.text
    val TextSoft get() = current.textSoft
    val Muted get() = current.muted
    val Faint get() = current.faint

    // Accent
    val Mint get() = current.mint
    val OnMint get() = current.onMint
    val MintText get() = current.mintText
    val MintAvatar get() = current.mintAvatar
    val MintBubble get() = current.mintBubble
    val MintBubbleMeta get() = current.mintBubbleMeta
    val MintPanel get() = current.mintPanel
    val MintPanelLine get() = current.mintPanelLine
    val MintTrack get() = current.mintTrack
    val MintChip get() = current.mintChip

    // Neutres d'avatar
    val Avatar get() = current.avatar
    val AvatarText get() = current.avatarText

    // Sémantique
    val Amber get() = current.amber
    val AmberBg get() = current.amberBg
    val Danger get() = current.danger
    val DangerBg get() = current.dangerBg
    val DangerLine get() = current.dangerLine

    // Conversation
    val ReadTick get() = current.readTick
    val Highlight get() = current.highlight
    val OnHighlight get() = current.onHighlight
    val QuoteBg get() = current.quoteBg
    val SpoilerVeil get() = current.spoilerVeil

    // Divers
    val Handle get() = current.handle
    val Card get() = current.card
    /** Pavé d'un spoiler encore masqué dans un texte. */
    val SpoilerInk get() = current.spoilerInk
}
