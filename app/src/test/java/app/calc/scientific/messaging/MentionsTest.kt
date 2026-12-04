// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import org.junit.Assert.assertEquals
import org.junit.Test

class MentionsTest {

    private val names = mapOf(0 to "Pascal", 3 to "Loutre placide")

    @Test fun un_marqueur_par_rang_et_retour() {
        val body = "Salut " + Mentions.token(3) + ", tu as vu " + Mentions.token(0) + " ?"
        assertEquals(
            listOf(Mentions.Part.Text("Salut "), Mentions.Part.Mention(3), Mentions.Part.Text(", tu as vu "), Mentions.Part.Mention(0), Mentions.Part.Text(" ?")),
            Mentions.parse(body)
        )
    }

    @Test fun rendu_avec_les_noms_du_telephone() {
        val body = Mentions.token(0) + " et " + Mentions.token(3)
        assertEquals("@Pascal et @Loutre placide", Mentions.plain(body) { names[it] })
        // Un rang inconnu reste lisible.
        assertEquals("@Membre", Mentions.plain(Mentions.token(9)) { names[it] })
    }

    @Test fun texte_sans_marqueur_inchange() {
        assertEquals(listOf(Mentions.Part.Text("bonjour @tout le monde")), Mentions.parse("bonjour @tout le monde"))
        assertEquals("bonjour", Mentions.plain("bonjour") { null })
    }

    @Test fun marqueur_coupe_ignore() {
        // Un marqueur seul en fin de texte (message tronqué) n'est pas une mention.
        assertEquals(listOf(Mentions.Part.Text("fin")), Mentions.parse("fin" + Mentions.MARK))
    }

    @Test fun encode_remplace_les_noms_tapes() {
        val members = listOf(0 to "Pascal", 3 to "Loutre placide", 4 to "Loutre")
        val body = Mentions.encode("@Loutre placide et @Loutre, pas @Paul ni Pascal", members)
        assertEquals(
            listOf(Mentions.Part.Mention(3), Mentions.Part.Text(" et "), Mentions.Part.Mention(4), Mentions.Part.Text(", pas @Paul ni Pascal")),
            Mentions.parse(body)
        )
        // Le texte affiché chez un autre membre suit ses propres noms.
        assertEquals("@Hibou ponctuel et @Pascal", Mentions.plain(Mentions.encode("@Loutre placide et @Pascal", members)) { if (it == 3) "Hibou ponctuel" else "Pascal" })
    }

    @Test fun rang_255_accepte() {
        assertEquals(listOf(Mentions.Part.Mention(255)), Mentions.parse(Mentions.token(255)))
    }
}
