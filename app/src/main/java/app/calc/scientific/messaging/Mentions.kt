// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

/**
 * Mentions dans un message de groupe. Le texte ne contient jamais de nom : un marqueur
 * (`U+E000` suivi de `U+E100 + rang`, zone à usage privé d'Unicode) désigne le membre, et chaque
 * téléphone l'affiche avec son propre nom pour ce membre (« @Pascal » ici, « @Loutre placide »
 * chez quelqu'un qui ne le connaît pas).
 */
object Mentions {
    const val MARK = ''
    private const val BASE = 0xE100

    sealed class Part {
        data class Text(val text: String) : Part()
        data class Mention(val rank: Int) : Part()
    }

    fun token(rank: Int): String {
        require(rank in 0..255)
        return "$MARK${(BASE + rank).toChar()}"
    }

    fun parse(body: String): List<Part> {
        val parts = ArrayList<Part>()
        val sb = StringBuilder()
        var i = 0
        while (i < body.length) {
            val c = body[i]
            val next = body.getOrNull(i + 1)?.code
            if (c == MARK && next != null && next in BASE..BASE + 255) {
                if (sb.isNotEmpty()) { parts += Part.Text(sb.toString()); sb.clear() }
                parts += Part.Mention(next - BASE)
                i += 2
            } else {
                if (c != MARK) sb.append(c)
                i++
            }
        }
        if (sb.isNotEmpty()) parts += Part.Text(sb.toString())
        return parts
    }

    /**
     * Texte tapé → texte envoyé : chaque « @Nom » qui correspond au nom d'un membre tel que je le
     * vois devient le marqueur de son rang. Les noms les plus longs passent d'abord (« @Loutre
     * placide » avant « @Loutre »).
     */
    fun encode(text: String, members: List<Pair<Int, String>>): String {
        var out = text
        for ((rank, name) in members.filter { it.second.isNotBlank() }.sortedByDescending { it.second.length }) {
            out = out.replace("@$name", token(rank))
        }
        return out
    }

    /** Texte lisible (aperçus, notifications) : chaque mention devient « @Nom ». */
    fun plain(body: String, nameOf: (Int) -> String?): String =
        parse(body).joinToString("") { p ->
            when (p) {
                is Part.Text -> p.text
                is Part.Mention -> "@" + (nameOf(p.rank) ?: "Membre")
            }
        }
}
