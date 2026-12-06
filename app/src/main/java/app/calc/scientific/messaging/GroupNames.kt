// SPDX-License-Identifier: MIT
package app.calc.scientific.messaging

import app.calc.scientific.e2e.Crypto
import app.calc.scientific.e2e.GroupMemberKey

/**
 * Noms générés des membres d'un groupe, à la manière de Docker : un animal et un adjectif accordé
 * (« Loutre placide », « Hibou ponctuel »).
 *
 * Le nom ne dépend que de l'identifiant du groupe et de la clé de signature du membre : tous les
 * téléphones calculent le même, et le même membre porte un autre nom dans un autre groupe.
 * En cas de doublon, le membre de rang le plus élevé prend la combinaison suivante.
 */
object GroupNames {
    private const val M = false
    private const val F = true

    /** Animal et genre (vrai = féminin). Un seul mot, éventuellement composé avec un trait d'union. */
    private val ANIMALS: List<Pair<String, Boolean>> = listOf(
        "Hibou" to M, "Renard" to M, "Blaireau" to M, "Castor" to M, "Héron" to M, "Faucon" to M,
        "Lynx" to M, "Loup" to M, "Cerf" to M, "Chamois" to M, "Bouquetin" to M, "Lièvre" to M,
        "Hérisson" to M, "Écureuil" to M, "Merle" to M, "Pinson" to M, "Corbeau" to M, "Moineau" to M,
        "Rossignol" to M, "Martinet" to M, "Goéland" to M, "Cormoran" to M, "Albatros" to M, "Pélican" to M,
        "Flamant" to M, "Ibis" to M, "Toucan" to M, "Perroquet" to M, "Colibri" to M, "Pingouin" to M,
        "Manchot" to M, "Phoque" to M, "Morse" to M, "Dauphin" to M, "Narval" to M, "Requin" to M,
        "Saumon" to M, "Brochet" to M, "Poulpe" to M, "Crabe" to M, "Homard" to M, "Ours" to M,
        "Bison" to M, "Yack" to M, "Chameau" to M, "Lama" to M, "Alpaga" to M, "Zèbre" to M,
        "Guépard" to M, "Jaguar" to M, "Puma" to M, "Ocelot" to M, "Tigre" to M, "Lion" to M,
        "Léopard" to M, "Panda" to M, "Koala" to M, "Kangourou" to M, "Wombat" to M, "Tatou" to M,
        "Tapir" to M, "Rhinocéros" to M, "Éléphant" to M, "Gorille" to M, "Lémurien" to M, "Suricate" to M,
        "Chacal" to M, "Coyote" to M, "Furet" to M, "Vison" to M, "Mulot" to M, "Hamster" to M,
        "Lapin" to M, "Bouvreuil" to M, "Geai" to M, "Condor" to M, "Aigle" to M, "Milan" to M,
        "Grillon" to M, "Scarabée" to M, "Papillon" to M, "Bourdon" to M, "Lézard" to M, "Gecko" to M,
        "Caméléon" to M, "Iguane" to M, "Triton" to M, "Crapaud" to M, "Escargot" to M,
        "Loutre" to F, "Belette" to F, "Hermine" to F, "Marmotte" to F, "Chouette" to F, "Mésange" to F,
        "Hirondelle" to F, "Cigogne" to F, "Grue" to F, "Mouette" to F, "Baleine" to F, "Orque" to F,
        "Raie" to F, "Sardine" to F, "Truite" to F, "Carpe" to F, "Méduse" to F, "Tortue" to F,
        "Grenouille" to F, "Salamandre" to F, "Gazelle" to F, "Antilope" to F, "Girafe" to F, "Panthère" to F,
        "Hyène" to F, "Zibeline" to F, "Musaraigne" to F, "Taupe" to F, "Chauve-souris" to F, "Fourmi" to F,
        "Abeille" to F, "Libellule" to F, "Coccinelle" to F, "Cigale" to F, "Luciole" to F, "Pie" to F,
        "Corneille" to F, "Fauvette" to F, "Alouette" to F, "Perdrix" to F, "Caille" to F, "Bécasse" to F,
        "Pintade" to F, "Autruche" to F, "Mangouste" to F, "Gerboise" to F, "Chèvre" to F, "Biche" to F,
        "Couleuvre" to F, "Pieuvre" to F, "Seiche" to F, "Langouste" to F, "Crevette" to F, "Genette" to F
    )

    /** Adjectif au masculin et au féminin. */
    private val ADJECTIVES: List<Pair<String, String>> = listOf(
        "placide" to "placide", "ponctuel" to "ponctuelle", "discret" to "discrète", "curieux" to "curieuse",
        "agile" to "agile", "calme" to "calme", "paisible" to "paisible", "rapide" to "rapide",
        "prudent" to "prudente", "patient" to "patiente", "malin" to "maligne", "rusé" to "rusée",
        "sage" to "sage", "joyeux" to "joyeuse", "serein" to "sereine", "vif" to "vive",
        "fier" to "fière", "brave" to "brave", "tenace" to "tenace", "loyal" to "loyale",
        "habile" to "habile", "adroit" to "adroite", "attentif" to "attentive", "studieux" to "studieuse",
        "songeur" to "songeuse", "rêveur" to "rêveuse", "poli" to "polie", "timide" to "timide",
        "hardi" to "hardie", "gracieux" to "gracieuse", "élégant" to "élégante", "robuste" to "robuste",
        "frileux" to "frileuse", "matinal" to "matinale", "nocturne" to "nocturne", "bavard" to "bavarde",
        "silencieux" to "silencieuse", "taquin" to "taquine", "espiègle" to "espiègle", "farceur" to "farceuse",
        "gourmand" to "gourmande", "distrait" to "distraite", "vigilant" to "vigilante", "sérieux" to "sérieuse",
        "modeste" to "modeste", "aimable" to "aimable", "affable" to "affable", "cordial" to "cordiale",
        "jovial" to "joviale", "enjoué" to "enjouée", "flegmatique" to "flegmatique", "pensif" to "pensive",
        "lucide" to "lucide", "perspicace" to "perspicace", "ingénieux" to "ingénieuse", "inventif" to "inventive",
        "créatif" to "créative", "intrépide" to "intrépide", "vaillant" to "vaillante", "généreux" to "généreuse",
        "honnête" to "honnête", "sincère" to "sincère", "fidèle" to "fidèle", "tranquille" to "tranquille",
        "posé" to "posée", "réfléchi" to "réfléchie", "méthodique" to "méthodique", "minutieux" to "minutieuse",
        "soigneux" to "soigneuse", "ordonné" to "ordonnée", "précis" to "précise", "rigoureux" to "rigoureuse",
        "endurant" to "endurante", "infatigable" to "infatigable", "véloce" to "véloce", "leste" to "leste",
        "souple" to "souple", "svelte" to "svelte", "trapu" to "trapue", "dodu" to "dodue",
        "moelleux" to "moelleuse", "duveteux" to "duveteuse", "tacheté" to "tachetée", "rayé" to "rayée",
        "argenté" to "argentée", "doré" to "dorée", "cuivré" to "cuivrée", "nacré" to "nacrée",
        "rieur" to "rieuse", "chanceux" to "chanceuse", "audacieux" to "audacieuse", "astucieux" to "astucieuse",
        "débrouillard" to "débrouillarde", "sociable" to "sociable", "solitaire" to "solitaire", "voyageur" to "voyageuse",
        "nomade" to "nomade", "sédentaire" to "sédentaire", "fantasque" to "fantasque", "lunaire" to "lunaire",
        "solaire" to "solaire", "polaire" to "polaire", "alpin" to "alpine", "sylvestre" to "sylvestre",
        "marin" to "marine", "fluvial" to "fluviale", "bienveillant" to "bienveillante", "courtois" to "courtoise"
    )

    init {
        require(ANIMALS.map { it.first }.toSet().size == ANIMALS.size) { "animal en double" }
        require(ADJECTIVES.map { it.first }.toSet().size == ADJECTIVES.size) { "adjectif en double" }
    }

    /** Nombre de noms possibles. */
    val size: Int = ANIMALS.size * ADJECTIVES.size

    /** Nom d'indice [i] (0 ≤ i < [size]). */
    fun nameAt(i: Int): String {
        val (animal, feminine) = ANIMALS[i / ADJECTIVES.size]
        val (m, f) = ADJECTIVES[i % ADJECTIVES.size]
        return "$animal ${if (feminine) f else m}"
    }

    fun isFeminine(animal: String): Boolean = ANIMALS.first { it.first == animal }.second

    /** Tous les animaux (pour vérifier que chacun a son dessin). */
    internal val animals: List<String> get() = ANIMALS.map { it.first }

    /** Animal d'un nom généré (« Loutre placide » → « Loutre »), nul si le nom n'en commence pas par un. */
    fun animalOf(name: String): String? = name.substringBefore(' ').takeIf { a -> ANIMALS.any { it.first == a } }

    /**
     * Nom donné à un nouveau contact, tiré de sa clé d'identité : personne ne choisit le nom sous
     * lequel il apparaît chez l'autre. On le renomme ensuite à sa guise.
     */
    fun contactName(identityKey: ByteArray): String =
        nameAt(baseIndex("calc-contact-name-v1".toByteArray(), identityKey))

    /** Nom de chaque membre (par rang), unique dans le groupe. */
    fun assign(groupId: ByteArray, members: List<GroupMemberKey>): Map<Int, String> {
        val sorted = members.sortedBy { it.rank }
        val indices = assignIndices(sorted.map { baseIndex(groupId, it.key) })
        return sorted.indices.associate { sorted[it].rank to nameAt(indices[it]) }
    }

    /** Indices dans l'ordre reçu : un indice déjà pris passe au suivant libre. */
    internal fun assignIndices(base: List<Int>): List<Int> {
        val taken = HashSet<Int>()
        return base.map { b ->
            var i = b
            while (!taken.add(i)) i = (i + 1) % size
            i
        }
    }

    private fun baseIndex(groupId: ByteArray, key: ByteArray): Int {
        val h = Crypto.sha256(groupId, key)
        val v = ((h[0].toLong() and 0xff) shl 24) or ((h[1].toLong() and 0xff) shl 16) or
            ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)
        return (v % size).toInt()
    }
}
