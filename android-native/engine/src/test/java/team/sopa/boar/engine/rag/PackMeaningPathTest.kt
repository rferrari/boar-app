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
 * A format-2 pack with lead vectors and a search model with a meaning floor (granite r2): the articles whose lead is
 * closest to the question are candidates of their own, merged with the keyword shortlist, and keyword hits far from the
 * question are dropped. Without a meaning floor (bge-small) the search is as before.
 *
 * The fixture's lead vectors are synthetic: article n points along axis n, so a question vector along an axis is close
 * to exactly one article.
 */
class PackMeaningPathTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-pack-meaning").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private const val DIMS = 384

        private fun packWithLeads(name: String, leads: Boolean = true): WikiPack {
            val copy = File(tmp, "$name.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            val db = JdbcSqlite(copy.path)
            if (leads) {
                db.exec("CREATE TABLE lead_vecs (article_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
                for (id in db.query("SELECT id FROM articles") { it.long(0) }) {
                    db.execute("INSERT INTO lead_vecs VALUES (?, ?, ?)", listOf(id, 1.0 / 127, axis(id)))
                }
            }
            return WikiPack.open(db, jvmZstd)
        }

        private fun axis(id: Long) = ByteArray(DIMS).also { it[(id % DIMS).toInt()] = 127 }

        private fun toward(pack: WikiPack, title: String): FloatArray {
            val id = pack.resolveTitle(title, fuzzy = false)!!
            return FloatArray(DIMS).also { it[(id % DIMS).toInt()] = 1f }
        }

        private fun titles(hits: List<PackHit>) = hits.map { "${it.title} ${it.via}" }
    }

    @Test fun `the meaning path finds an article no keyword reaches, marked as found by meaning`() {
        val pack = packWithLeads("alone")
        // No word of this question is in the pack: only its vector can find anything.
        val q = "zqxv wibblefrob plonk"
        val vec = toward(pack, "Kuala Kubu Bharu")
        assertTrue(pack.search(q, PackSearchOptions(queryVec = vec)).isEmpty())
        val hits = pack.search(q, PackSearchOptions(queryVec = vec, meaningFloor = 0.5, semanticKeep = 0.8))
        assertEquals(titles(hits).toString(), listOf("Kuala Kubu Bharu meaning"), titles(hits))
    }

    @Test fun `an article over the meaning floor but under the keep line still reaches the model`() {
        val pack = packWithLeads("between")
        val q = "zqxv wibblefrob plonk"
        val kuala = toward(pack, "Kuala Kubu Bharu")
        val other = toward(pack, "Black hole")
        // Cosine 0_8 to Kuala Kubu Bharu: over the floor (0_5), under the keep line (0_9).
        val vec = FloatArray(kuala.size) { 0.8f * kuala[it] + 0.6f * other[it] }
        val hits = pack.search(q, PackSearchOptions(queryVec = vec, meaningFloor = 0.5, semanticKeep = 0.9))
        assertTrue(titles(hits).toString(), hits.any { it.title == "Kuala Kubu Bharu" && it.via == "meaning" })
    }

    @Test fun `a keyword hit far from the question is dropped under the meaning floor`() {
        val pack = packWithLeads("drop")
        val q = "How do jabs train the body to fight a virus"
        val vec = toward(pack, "Vaccine")
        val before = pack.search(q, PackSearchOptions(queryVec = vec))
        assertTrue(titles(before).toString(), before.any { it.title == "Quantum computing" })
        val hits = pack.search(q, PackSearchOptions(queryVec = vec, meaningFloor = 0.5, semanticKeep = 0.8))
        assertTrue(titles(hits).toString(), hits.any { it.title == "Vaccine" })
        assertFalse(titles(hits).toString(), hits.any { it.title == "Quantum computing" })
    }

    @Test fun `a weakly named title far from the question is not named under the meaning floor`() {
        val pack = packWithLeads("weakname")
        // "French Revolution" holds about a third of this question's weight: named at the small-pack gate, under 0_5.
        val q = WikiPackGateTest.QUESTION
        val away = toward(pack, "Vaccine")
        assertTrue(pack.search(q, PackSearchOptions(queryVec = away)).any { it.title == "French Revolution" && it.via == "title" })
        val hits = pack.search(q, PackSearchOptions(queryVec = away, meaningFloor = 0.5, semanticKeep = 0.8))
        assertTrue(titles(hits).toString(), hits.none { it.title == "French Revolution" && it.via == "title" })
        // Close to the question, it stays named.
        val near = pack.search(q, PackSearchOptions(queryVec = toward(pack, "French Revolution"), meaningFloor = 0.5, semanticKeep = 0.8))
        assertEquals("French Revolution title", titles(near).first())
    }

    @Test fun `without lead vectors a meaning floor changes nothing`() {
        val pack = packWithLeads("noleads", leads = false)
        val q = "How do jabs train the body to fight a virus"
        val vec = FloatArray(DIMS).also { it[0] = 1f }
        assertEquals(titles(pack.search(q, PackSearchOptions(queryVec = vec))),
            titles(pack.search(q, PackSearchOptions(queryVec = vec, meaningFloor = 0.5, semanticKeep = 0.8))))
    }

    @Test fun `the nearest leads come closest first and stop at the floor`() {
        val pack = packWithLeads("nearest")
        val v = toward(pack, "Vaccine")
        val other = toward(pack, "Black hole")
        val q = FloatArray(DIMS) { 0.8f * v[it] + 0.6f * other[it] }
        val near = pack.nearestLeads(q, 0.5, 10).map { pack.article(it.first).title }
        assertEquals(listOf("Vaccine", "Black hole"), near)
        assertEquals(listOf("Vaccine"), pack.nearestLeads(q, 0.7, 10).map { pack.article(it.first).title })
    }
}
