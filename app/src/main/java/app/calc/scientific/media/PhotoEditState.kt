// SPDX-License-Identifier: MIT
package app.calc.scientific.media

/**
 * État de l'éditeur de photo, en coordonnées de l'image. Les visages détectés sont tous
 * masqués au départ : un oubli doit laisser un visage caché, jamais un visage visible.
 */
class PhotoEditState(val faces: List<Ellipse>) {
    private sealed interface Action {
        data class Toggle(val face: Int) : Action
        data class Paint(val stroke: Mask.Stroke) : Action
    }

    private val _hidden = faces.indices.toMutableSet()
    private val _strokes = ArrayList<Mask.Stroke>()
    private val history = ArrayList<Action>()

    val hidden: Set<Int> get() = _hidden
    val strokes: List<Mask.Stroke> get() = _strokes
    val hiddenCount get() = _hidden.size
    val visibleCount get() = faces.size - _hidden.size
    val canUndo get() = history.isNotEmpty()

    /** Bascule le premier visage qui contient le point ; false si le point n'est sur aucun visage. */
    fun tap(x: Float, y: Float): Boolean {
        val i = faces.indexOfFirst { it.contains(x, y) }
        if (i < 0) return false
        toggle(i)
        history += Action.Toggle(i)
        return true
    }

    fun addStroke(s: Mask.Stroke) {
        _strokes += s
        history += Action.Paint(s)
    }

    fun undo() {
        when (val last = history.removeLastOrNull() ?: return) {
            is Action.Toggle -> toggle(last.face)
            is Action.Paint -> _strokes.removeAt(_strokes.lastIndex)
        }
    }

    /** Ce qui sera gravé : les visages masqués, puis les traits de pinceau. */
    fun masks(): List<Mask> = faces.indices.filter { it in _hidden }.map { Mask.Oval(faces[it]) } + _strokes

    private fun toggle(i: Int) {
        if (!_hidden.remove(i)) _hidden += i
    }
}

/** Point de l'écran vers l'image : [scale] px d'écran par px d'image, image dessinée à ([offsetX], [offsetY]). */
fun viewToImage(px: Float, py: Float, scale: Float, offsetX: Float, offsetY: Float): Pair<Float, Float> =
    (px - offsetX) / scale to (py - offsetY) / scale
