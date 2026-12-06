// SPDX-License-Identifier: MIT
package app.calc.scientific.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/** Schéma Material 3 tiré de la palette courante (sombre ou clair). */
private fun scheme(dark: Boolean) = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = Palette.Mint,
    onPrimary = Palette.OnMint,
    primaryContainer = Palette.MintAvatar,
    onPrimaryContainer = Palette.MintText,
    secondary = Palette.Muted,
    background = Palette.Ink,
    onBackground = Palette.Text,
    surface = Palette.Ink,
    onSurface = Palette.Text,
    surfaceVariant = Palette.Surface,
    onSurfaceVariant = Palette.TextSoft,
    surfaceContainerLowest = Palette.Ink,
    surfaceContainerLow = Palette.Sheet,
    surfaceContainer = Palette.Sheet,
    surfaceContainerHigh = Palette.Surface,
    surfaceContainerHighest = Palette.SurfaceHigh,
    outline = Palette.Line,
    outlineVariant = Palette.Line,
    error = Palette.Danger,
    scrim = Palette.Scrim
)

/**
 * Thème de l'app, appliqué une seule fois à la racine (MainActivity). Il suit [Palette.mode] ;
 * « Comme le téléphone » lit le réglage sombre du système.
 */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    Palette.systemDark = isSystemInDarkTheme()
    MaterialTheme(colorScheme = scheme(!Palette.isLight), typography = Typography, content = content)
}
