// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import app.calc.scientific.media.Ellipse

/** Calculs de la chaîne graphique de la vidéo, sans dépendance à OpenGL (testés sur la JVM). */
object GpuMath {
    /**
     * Passage d'un point de l'image affichée (u vers la droite, v vers le bas, dans [0, 1]) aux
     * coordonnées de texture de l'image décodée (s vers la droite, t vers le haut), selon la rotation
     * horaire [rotation] des métadonnées. Rend (a, b, c, d, e, f) : s = a·u + b·v + c, t = d·u + e·v + f.
     * Même correspondance que l'échantillonnage processeur d'[I420.sample].
     */
    fun displayToTexture(rotation: Int): FloatArray = when (rotation) {
        90 -> floatArrayOf(0f, 1f, 0f, 1f, 0f, 0f)
        180 -> floatArrayOf(-1f, 0f, 1f, 0f, 1f, 0f)
        270 -> floatArrayOf(0f, -1f, 1f, -1f, 0f, 1f)
        else -> floatArrayOf(1f, 0f, 0f, 0f, -1f, 1f)
    }

    /**
     * Rectangle englobant de l'ovale [e] (pixels de la sortie, y vers le bas) en coordonnées
     * normalisées d'OpenGL (y vers le haut) : gauche, haut, droite, bas.
     */
    fun ellipseQuad(e: Ellipse, width: Int, height: Int): FloatArray = floatArrayOf(
        (e.cx - e.rx) / width * 2f - 1f,
        1f - (e.cy - e.ry) / height * 2f,
        (e.cx + e.rx) / width * 2f - 1f,
        1f - (e.cy + e.ry) / height * 2f
    )
}
