// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.messaging.TextFormat.Style.BOLD
import app.calc.scientific.messaging.TextFormat.Style.HIGHLIGHT
import app.calc.scientific.messaging.TextFormat.Style.ITALIC
import app.calc.scientific.messaging.TextFormat.Style.SPOILER
import app.calc.scientific.messaging.TextFormat.Style.STRIKE
import app.calc.scientific.messaging.TextFormat.Style.UNDERLINE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFormatTest {
    private fun runs(s: String) = TextFormat.parse(s).single().runs.map { it.text to it.styles }

    @Test fun texte_simple() = assertEquals(listOf("bonjour" to emptySet<TextFormat.Style>()), runs("bonjour"))

    @Test fun chaque_balise() {
        assertEquals(listOf("a " to emptySet(), "gras" to setOf(BOLD), " b" to emptySet()), runs("a **gras** b"))
        assertEquals(listOf("pench" to setOf(ITALIC)), runs("*pench*"))
        assertEquals(listOf("sous" to setOf(UNDERLINE)), runs("__sous__"))
        assertEquals(listOf("barré" to setOf(STRIKE)), runs("~~barré~~"))
        assertEquals(listOf("vu" to setOf(HIGHLIGHT)), runs("==vu=="))
        assertEquals(listOf("fin du film" to setOf(SPOILER)), runs("||fin du film||"))
    }

    @Test fun balises_imbriquees() {
        assertEquals(listOf("tout " to setOf(BOLD), "ici" to setOf(BOLD, ITALIC)), runs("**tout *ici***"))
        assertEquals(listOf("x" to setOf(SPOILER, STRIKE)), runs("||~~x~~||"))
    }

    @Test fun balise_sans_fin_ou_vide_reste_du_texte() {
        assertEquals("2 * 3 = 6", TextFormat.plain("2 * 3 = 6"))
        assertEquals("**", TextFormat.plain("**"))
        assertEquals("a **** b", TextFormat.plain("a **** b"))
        assertEquals("|| ||", TextFormat.plain("|| ||"))
    }

    @Test fun antislash_echappe_une_balise() = assertEquals("**pas gras**", TextFormat.plain("\\*\\*pas gras\\*\\*"))

    @Test fun citation_en_debut_de_ligne() {
        val blocks = TextFormat.parse("> il a dit ça\n> hier\nje confirme")
        assertEquals(2, blocks.size)
        assertTrue(blocks[0].quote)
        assertEquals("il a dit ça\nhier", blocks[0].runs.joinToString("") { it.text })
        assertFalse(blocks[1].quote)
        assertEquals("je confirme", blocks[1].runs.joinToString("") { it.text })
    }

    @Test fun apercu_sans_balises_et_spoiler_cache() {
        assertEquals("Vu le film ? [spoiler] !", TextFormat.plain("Vu le **film** ? ||il meurt|| !"))
        assertEquals("il meurt", TextFormat.plain("||il meurt||", hideSpoilers = false))
        assertEquals("citée réponse", TextFormat.plain("> citée\nréponse"))
        assertTrue(TextFormat.hasSpoiler("a ||b||"))
        assertFalse(TextFormat.hasSpoiler("a || b"))
    }

    @Test fun envelopper_la_selection() {
        val (t, sel) = TextFormat.wrap("on se voit demain", 11, 17, BOLD)
        assertEquals("on se voit **demain**", t)
        assertEquals(13 until 19, sel)
    }

    @Test fun envelopper_une_selection_deja_balisee_la_libere() {
        val (t, sel) = TextFormat.wrap("on se voit **demain**", 13, 19, BOLD)
        assertEquals("on se voit demain", t)
        assertEquals(11 until 17, sel)
    }

    @Test fun envelopper_sans_selection_place_le_curseur_entre_les_balises() {
        val (t, sel) = TextFormat.wrap("ok ", 3, 3, SPOILER)
        assertEquals("ok ||||", t)
        assertEquals(5 until 5, sel)
    }

    @Test fun citer_les_lignes_selectionnees() {
        val (t, _) = TextFormat.quote("un\ndeux\ntrois", 4, 6)
        assertEquals("un\n> deux\ntrois", t)
        val (back, _) = TextFormat.quote(t, 6, 8)
        assertEquals("un\ndeux\ntrois", back)
    }
}
