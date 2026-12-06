// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

/**
 * Mise en forme des messages (décision du porteur du projet, 2026-12-06), par balises dans le
 * texte, à la manière de Discord :
 *
 * - `**gras**`, `*italique*`, `__souligné__`, `~~barré~~`, `==surligné==`, `||spoiler||` ;
 * - une ligne qui commence par `> ` est une citation ;
 * - un antislash devant un caractère de balise l'affiche tel quel.
 *
 * Une version antérieure de l'app affiche les balises en clair : rien ne se perd.
 */
object TextFormat {
    enum class Style(val marker: String) {
        SPOILER("||"), BOLD("**"), UNDERLINE("__"), STRIKE("~~"), HIGHLIGHT("=="), ITALIC("*")
    }

    data class Run(val text: String, val styles: Set<Style>)
    data class Block(val quote: Boolean, val runs: List<Run>)

    /** Balises essayées dans cet ordre : les doubles avant l'italique simple. */
    private val ORDER = Style.entries
    private const val ESCAPABLE = "*_~=|\\>"
    private const val SPOILER_PLACEHOLDER = "[spoiler]"

    fun parse(src: String): List<Block> {
        val blocks = ArrayList<Block>()
        val lines = src.split('\n')
        var i = 0
        while (i < lines.size) {
            val quote = isQuote(lines[i])
            val group = ArrayList<String>()
            while (i < lines.size && isQuote(lines[i]) == quote) {
                group += if (quote) lines[i].removePrefix(">").removePrefix(" ") else lines[i]
                i++
            }
            val runs = ArrayList<Run>()
            inline(group.joinToString("\n"), emptySet(), runs)
            blocks += Block(quote, merge(runs))
        }
        return blocks
    }

    private fun isQuote(line: String) = line == ">" || line.startsWith("> ")

    private fun inline(s: String, styles: Set<Style>, out: MutableList<Run>) {
        val buf = StringBuilder()
        fun flush() { if (buf.isNotEmpty()) { out += Run(buf.toString(), styles); buf.clear() } }
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] in ESCAPABLE) { buf.append(s[i + 1]); i += 2; continue }
            val style = ORDER.firstOrNull { s.startsWith(it.marker, i) && it !in styles }
            if (style != null) {
                val from = i + style.marker.length
                val close = findClose(s, from, style)
                if (close > from && s.substring(from, close).isNotBlank()) {
                    flush()
                    inline(s.substring(from, close), styles + style, out)
                    i = close + style.marker.length
                    continue
                }
            }
            buf.append(c); i++
        }
        flush()
    }

    /** Position de la balise fermante, ou -1. L'italique simple saute les « ** ». */
    private fun findClose(s: String, from: Int, style: Style): Int {
        var j = from
        while (j < s.length) {
            if (s[j] == '\\' && j + 1 < s.length && s[j + 1] in ESCAPABLE) { j += 2; continue }
            if (style == Style.ITALIC && s.startsWith("**", j)) {
                // « *a **b** c* » : le gras intérieur n'est pas une fin d'italique, mais « ***» final l'est.
                if (j + 2 < s.length && s[j + 2] == '*') return j + 2
                j += 2; continue
            }
            if (s.startsWith(style.marker, j)) {
                // « **a *b*** » : dans une suite de trois, la fin du gras est faite des deux derniers.
                val ch = style.marker[0]
                return if (style.marker.length == 2 && j + 2 < s.length && s[j + 2] == ch) j + 1 else j
            }
            j++
        }
        return -1
    }

    private fun merge(runs: List<Run>): List<Run> {
        val out = ArrayList<Run>()
        for (r in runs) {
            val last = out.lastOrNull()
            if (last != null && last.styles == r.styles) out[out.lastIndex] = Run(last.text + r.text, r.styles) else out += r
        }
        return out
    }

    /** Texte sans balises, pour un aperçu : spoilers remplacés par « [spoiler] », lignes jointes. */
    fun plain(src: String, hideSpoilers: Boolean = true): String =
        parse(src).joinToString(" ") { b ->
            b.runs.joinToString("") { r -> if (hideSpoilers && Style.SPOILER in r.styles) SPOILER_PLACEHOLDER else r.text }
        }.replace(Regex("(\\[spoiler\\])+"), SPOILER_PLACEHOLDER).replace('\n', ' ')

    fun hasSpoiler(src: String): Boolean = parse(src).any { b -> b.runs.any { Style.SPOILER in it.styles } }

    /**
     * Applique ou retire [style] sur la sélection [start, end) de [text]. Rend le texte et la nouvelle
     * sélection (le contenu, sans les balises). Sans sélection, le curseur se place entre les balises.
     */
    fun wrap(text: String, start: Int, end: Int, style: Style): Pair<String, IntRange> {
        val m = style.marker
        val a = minOf(start, end).coerceIn(0, text.length); val b = maxOf(start, end).coerceIn(0, text.length)
        val wrapped = a >= m.length && b + m.length <= text.length &&
            text.substring(a - m.length, a) == m && text.substring(b, b + m.length) == m
        return if (wrapped) {
            text.removeRange(b, b + m.length).removeRange(a - m.length, a) to (a - m.length until b - m.length)
        } else {
            text.substring(0, a) + m + text.substring(a, b) + m + text.substring(b) to (a + m.length until b + m.length)
        }
    }

    /** Cite (ou décite, si toutes le sont) les lignes touchées par la sélection [start, end). */
    fun quote(text: String, start: Int, end: Int): Pair<String, IntRange> {
        val a = minOf(start, end).coerceIn(0, text.length); val b = maxOf(start, end).coerceIn(0, text.length)
        val first = text.lastIndexOf('\n', a - 1) + 1
        val last = text.indexOf('\n', b).let { if (it < 0) text.length else it }
        val lines = text.substring(first, last).split('\n')
        val all = lines.all { isQuote(it) }
        val changed = lines.joinToString("\n") { if (all) it.removePrefix(">").removePrefix(" ") else "> $it" }
        return text.substring(0, first) + changed + text.substring(last) to (first until first + changed.length)
    }
}
