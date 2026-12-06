// SPDX-License-Identifier: MIT
package app.calc.scientific.ui

import app.calc.scientific.e2e.GroupMemberKey
import app.calc.scientific.messaging.GroupNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class AnimalArtTest {
    private val asset = File("src/main/assets/animals.txt").readText()
    private fun key(seed: Int) = Random(seed).nextBytes(32)

    @Test fun chaque_animal_a_un_dessin() {
        val art = AnimalArt.parse(asset)
        GroupNames.animals.forEach { a -> assertTrue("pas de dessin pour $a", art.drawings.containsKey(a)) }
        assertNotNull(art.generic)
        art.drawings.values.forEach { d -> assertTrue(d.startsWith("M", ignoreCase = true)) }
    }

    @Test fun lecture_du_format() {
        val art = AnimalArt.parse("# commentaire\nI a/x M1 1h2\nI b/y M2 2v3\nA Loup a/x\nA Chèvre b/y\nA * b/y\n")
        assertEquals("M1 1h2", art.drawings["Loup"])
        assertEquals("M2 2v3", art.drawings["Chèvre"])
        assertEquals("M2 2v3", art.generic)
    }

    @Test fun l_avatar_d_un_contact_suit_son_nom_genere() {
        repeat(20) { i ->
            val k = key(i)
            assertEquals(GroupNames.contactName(k).substringBefore(' '), Avatars.forContact(k).animal)
        }
    }

    @Test fun l_avatar_d_un_membre_suit_son_nom_dans_le_groupe() {
        val group = key(100)
        val members = (0 until 4).map { GroupMemberKey(it, key(200 + it)) }
        val names = GroupNames.assign(group, members)
        members.forEach { m ->
            assertEquals(names.getValue(m.rank).substringBefore(' '), Avatars.forMember(names.getValue(m.rank), m.key).animal)
        }
    }

    @Test fun animal_d_un_nom_libre() {
        assertEquals("Chauve-souris", GroupNames.animalOf("Chauve-souris rieuse"))
        assertNull(GroupNames.animalOf("Equipe jury"))
    }

    @Test fun fond_stable_et_varie() {
        assertEquals(Avatars.forContact(key(1)).tone, Avatars.forContact(key(1)).tone)
        val tones = (0 until 60).map { Avatars.forContact(key(it)).tone }.toSet()
        assertTrue("seulement ${tones.size} teintes", tones.size >= 8)
        tones.forEach { assertTrue(it in 0 until Avatars.TONES) }
    }

    @Test fun groupe_sans_animal() {
        val g = Avatars.forGroup(key(7))
        assertNull(g.animal)
        assertEquals(g.tone, Avatars.forGroup(key(7)).tone)
    }
}
