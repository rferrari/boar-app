package team.sopa.boar.engine.rag

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * NothingRelevant's real words (nr-lexicon, Dec 5 2026): a rare real word no pack has ("cozinhei", "hubby", "unclog")
 * isn't an unknown name, so it doesn't take the sources away. Measured on 75 answerable questions with such a word
 * (files/nr-lexicon-20261205): the shipped rule declined 70 of them, this 17, with the same held-out catches.
 */
class RealWordsTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-realwords").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private var n = 0
        private val embed: (String) -> FloatArray = { FloatArray(384).also { it[1] = 1f } }

        private fun pack(): OpenPack.Format2 {
            val copy = File(tmp, "p${n++}.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            val db = JdbcSqlite(copy.path)
            db.execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('language', 'en')")
            return OpenPack.Format2("local-mini$n", WikiPack.open(db, jvmZstd))
        }

        private fun retriever(vararg packs: OpenPack) =
            Retriever(KnowledgeBase(JdbcSqlite(File(tmp, "kb${n++}.sqlite").path)), { packs.toList() }, embed, { emptyMap() }, SearchModelFloors.GRANITE_R2)
                .also { it.nothingRelevantMinArticles = 0 }

        /** A pack that has exactly [words]. */
        private fun has(vararg words: String): (Collection<String>) -> Boolean = { c -> c.any { it in words } }
    }

    // --- Portuguese: an inflection of a word the pack has ---

    @Test fun `a Portuguese verb form counts when the pack has its infinitive or a sibling form`() {
        assertTrue(RealWords.known("cozinhei", "Cozinhei mandioca brava, ela tem cianeto?", "pt", has("cozinhar")))
        assertTrue(RealWords.known("instalo", "Onde eu instalo um para-raios?", "pt", has("instalado")))
        assertTrue(RealWords.known("viajaríamos", "Viajaríamos para Machu Picchu?", "pt", has("viajar")))
        // gu and qu before e go back to g and c: refoguei is refogar, descasquei is descascar.
        assertTrue(RealWords.known("refoguei", "Refoguei alho e cebola", "pt", has("refogar")))
        assertTrue(RealWords.known("descasquei", "Descasquei mandioca", "pt", has("descascado")))
        // An infinitive the pack lacks, with a noun of it the pack has.
        assertTrue(RealWords.known("desparasitar", "Preciso desparasitar meu gato", "pt", has("desparasitacao")))
    }

    @Test fun `a Portuguese diminutive or plural counts when the pack has the word`() {
        assertTrue(RealWords.known("barriguinha", "dor na barriguinha", "pt", has("barriga")))
        assertTrue(RealWords.known("cafezinhos", "Tomo três cafezinhos por dia", "pt", has("cafe")))
        assertTrue(RealWords.known("filhotinho", "Meu filhotinho de gato", "pt", has("filhote")))
        assertTrue(RealWords.known("tapiocas", "Vendo tapiocas na feira", "pt", has("tapioca")))
        assertTrue(RealWords.known("composteira", "Coloquei minhocas na composteira", "pt", has("composto")))
    }

    @Test fun `an ending only goes back to forms of its own conjugation, and the pluperfect isn't read`() {
        // "Vantara" isn't vantar's pluperfect, and a bare -e isn't a form of an -ara word.
        assertFalse(RealWords.known("vantara", "Quem ganhou a Copa Vantara?", "pt", has("vante", "vanta", "vantar")))
        // Madagastar ends like an infinitive in -ar: madagaster (-er) is another verb, not its form.
        assertFalse(RealWords.known("madagastar", "Qual é a capital de madagastar?", "pt", has("madagaster")))
        // A form the rules do reach (portinaresca) is still a name when the question writes it as one.
        assertTrue(RealWords.known("portinaresco", "obras do pintor portinaresco", "pt", has("portinaresca")))
        assertFalse(RealWords.known("portinaresco", "Obras do pintor Teodoro Portinaresco", "pt", has("portinaresca")))
    }

    // --- English ---

    @Test fun `an English word with a prefix or a -y counts when the pack has the rest`() {
        assertTrue(RealWords.known("unclog", "How do I unclog a toilet?", "en", has("clog")))
        assertTrue(RealWords.known("reupholster", "I want to reupholster an armchair", "en", has("upholster")))
        assertTrue(RealWords.known("underinflated", "What happens when tyres are underinflated?", "en", has("inflated")))
        assertTrue(RealWords.known("mildewy", "Why do my towels smell mildewy?", "en", has("mildew")))
    }

    @Test fun `an English dictionary word counts though no pack has it`() {
        assertTrue(RealWords.inEnglishList("hubby"))
        assertTrue(RealWords.inEnglishList("decaf"))
        assertFalse(RealWords.inEnglishList("glamsterveld"))
        assertTrue(RealWords.known("hubby", "My hubby has gout", "en", has()))
        assertTrue(RealWords.known("defog", "How do I defog my glasses?", "en", has()))
    }

    @Test fun `chat words count in both languages`() {
        assertTrue(RealWords.known("obg", "obg! e qual é a capital do Canadá?", "pt", has()))
        assertTrue(RealWords.known("blz", "blz, e quem chegou ao Brasil em 1500?", "pt", has()))
        assertTrue(RealWords.known("nope", "nope, I meant the tallest mountain in Africa", "en", has()))
    }

    // --- names stay names ---

    @Test fun `a capital after an opening quote starts the quoted sentence`() {
        assertFalse(RealWords.nameLike("'Hubby has gout' - what should he do?", "hubby"))
        assertFalse(RealWords.nameLike("She wrote \u2018Hubby has gout\u2019", "hubby"))
        assertFalse(RealWords.nameLike("Ele disse \u00abMarido tem gota\u00bb", "marido"))
        assertTrue(RealWords.nameLike("'My Hubby has gout'", "hubby"))
        assertTrue(RealWords.nameLike("Is O'Neill here?", "neill"))
    }

    @Test fun `a word written as a name never counts as a real word`() {
        assertTrue(RealWords.nameLike("My Hubby has gout", "hubby"))
        assertFalse(RealWords.nameLike("Hubby has gout", "hubby"))
        assertFalse(RealWords.nameLike("My hubby has gout. Hubby is 50.", "hubby"))
        assertTrue(RealWords.nameLike("Install EIP7805 now", "eip7805"))
        assertTrue(RealWords.nameLike("What is the HomeHub?", "homehub"))
        assertFalse(RealWords.known("hubby", "My Hubby has gout", "en", has()))
        assertFalse(RealWords.known("q8", "Qual é o preço do q8?", "pt", has("q8")))
        assertFalse(RealWords.known("glamsterveld", "what is the population of glamsterveld?", "en", has()))
        assertFalse(RealWords.known("zentrix", "o que é zentrix?", "pt", has()))
    }

    @Test fun `the candidate forms are few and long enough`() {
        val c = RealWords.ptCandidates("cozinhei")
        assertTrue(c.toString(), "cozinhar" in c)
        assertTrue(c.toString(), c.size < 60 && c.all { it.length >= 3 })
        assertEquals(setOf("clog"), RealWords.enCandidates("unclog"))
    }

    // --- in the search ---

    private val real = "What are post-quantum signature schemes based on hash functions?"

    @Test fun `a rare real word the pack lacks keeps the sources`() {
        val p = pack()
        val q = "My hubby asks: what are post-quantum signature schemes based on hash functions?"
        // Porter makes it "hubbi".
        assertTrue("hubby is unknown to the mini pack", p.pack.unknownTerms(q).any { it.startsWith("hubb") })
        assertTrue(retriever(p).retrieve(q, 4).isNotEmpty())
    }

    @Test fun `a prefixed word whose rest the pack has keeps the sources`() {
        val p = pack()
        val q = "What are post-quantum signature schemes based on rehashed functions?"
        assertTrue(p.pack.hasAnyWord(listOf("hashed")))
        assertTrue(retriever(p).retrieve(q, 4).isNotEmpty())
    }

    @Test fun `the same word written as a name still declines`() {
        val q = "What are post-quantum signature schemes based on Hubby hash functions?"
        assertEquals(emptyList<Chunk>(), retriever(pack()).retrieve(q, 4))
        assertTrue(retriever(pack()).retrieve(real, 4).isNotEmpty())
    }

    @Test fun `a pack has a word when FTS5's term for it is in some passage`() {
        val p = pack().pack
        assertTrue(p.hasAnyWord(listOf("zzzqqq", "signatures")))
        assertFalse(p.hasAnyWord(listOf("zzzqqq", "glamsterveld")))
        assertFalse(p.hasAnyWord(emptyList()))
    }
}
