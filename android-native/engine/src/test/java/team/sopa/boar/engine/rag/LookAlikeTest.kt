package team.sopa.boar.engine.rag

import org.junit.After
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
 * Look-alikes (nr-lexicon, Dec 5 2026, adam: "take the +6"): a word a passage spells within the typo tolerance keeps the
 * sources only when the edits are ones people make - a dropped or doubled letter, two neighbours swapped, a vowel for a
 * vowel, an extra vowel or h, a phonetic pair (c/k, s/z, i/y, x/ch...), a key next to the right one. Madagastar (t for c),
 * Amazonaria (an extra "ar"), Tordesilhanas (an extra "na") aren't typos of the real names. Held-out catches 31 to 37 of
 * 51; typo control 3 to 4 of 40 declined and generated typos 28 to 30 of 138, none of the new ones with the gold
 * article in its sources.
 */
class LookAlikeTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-lookalike").toFile()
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
    }

    @After fun restore() { NothingRelevant.lookAlikes = true; NothingRelevant.enabled = true }

    private fun near(t: String, vararg w: String) = NothingRelevant.nearSpelling(t, w.toSet())

    @Test fun `a look-alike one unlikely edit from a real name is not a typo of it`() {
        assertFalse(near("madagastar", "madagascar"))
        assertFalse(near("amazonaria", "amazonia"))
        assertFalse(near("tordesilhanas", "tordesilhas"))
        assertFalse(near("austerwitz", "austerlitz"))
    }

    @Test fun `typos people make still keep the sources`() {
        assertTrue(near("newtonn", "newton"))       // a doubled letter
        assertTrue(near("picaso", "picasso"))       // a dropped letter
        assertTrue(near("moutn", "mount"))          // two neighbours swapped
        assertTrue(near("conselhero", "conselheiro"))
        assertTrue(near("zumby", "zumbi"))          // i and y
        assertTrue(near("garrinxa", "garrincha"))   // x for ch
        assertTrue(near("pedru", "pedro"))          // a vowel for a vowel
        assertTrue(near("noronya", "noronha"))
        assertTrue(near("portugsl", "portugal"))    // the key next to it
        assertTrue(near("liteeatur", "literature")) // a stem against the passage word's start
    }

    @Test fun `look-alikes that change only vowels are still taken for typos`() {
        assertTrue(near("kilimanjira", "kilimanjaro"))
        assertTrue(near("lesothia", "lesotho"))
        assertTrue(near("albertia", "alberta"))
    }

    @Test fun `the human edit distance counts only the edits people make`() {
        assertEquals(1, NothingRelevant.humanDistance("madagasar", "madagascar", 2))
        assertTrue(NothingRelevant.humanDistance("madagastar", "madagascar", 2) > 2)
        assertEquals(1, NothingRelevant.humanDistance("pluronium", "plutonium", 2)) // r and t are neighbours
        assertEquals(0, NothingRelevant.humanDistance("newton", "newton", 2))
    }

    @Test fun `with the switch off any near spelling is a typo, as first shipped`() {
        NothingRelevant.lookAlikes = false
        assertTrue(near("madagastar", "madagascar"))
        assertTrue(near("tordesilhanas", "tordesilhas"))
    }

    @Test fun `in the search a look-alike of a passage word gets no sources, a real typo keeps them`() {
        val lookAlike = "What are post-quantum signature schemes based on hash functiors?"
        NothingRelevant.lookAlikes = false
        assertTrue(retriever(pack()).retrieve(lookAlike, 4).isNotEmpty())
        NothingRelevant.lookAlikes = true
        assertEquals(emptyList<Chunk>(), retriever(pack()).retrieve(lookAlike, 4))
        assertTrue(retriever(pack()).retrieve("What are post-quantum signature schemes based on hash fucntions?", 4).isNotEmpty())
    }
}
