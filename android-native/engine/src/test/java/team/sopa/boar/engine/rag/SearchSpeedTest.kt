package team.sopa.boar.engine.rag

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.SqlDatabase
import team.sopa.boar.engine.db.SqlRow
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * The search's speed fixes (F3 profile, 2 Dec 2026), each with the same sources in the same order: the warm-up when the
 * app opens, one search's two passes sharing what they both compute, the knowledge base's embeddings in memory, and
 * another language's pack not searched when the question's own language fills the places.
 */
class SearchSpeedTest {
    /** Counts the statements that match [counted], forwarding everything. */
    private class CountingSql(private val inner: SqlDatabase, private val counted: (String) -> Boolean = { true }) : SqlDatabase {
        var n = 0
        override fun <T> query(sql: String, args: List<Any?>, map: (SqlRow) -> T): List<T> { if (counted(sql)) n++; return inner.query(sql, args, map) }
        override fun execute(sql: String, args: List<Any?>): Long { if (counted(sql)) n++; return inner.execute(sql, args) }
        override fun exec(script: String) = inner.exec(script)
        override fun lastInsertRowid() = inner.lastInsertRowid()
        override fun <T> transaction(block: () -> T): T = inner.transaction(block)
        override fun close() = inner.close()
    }

    /** A lexicon map that counts how often it is hashed whole. */
    private class HashCountingMap(m: Map<String, String>) : HashMap<String, String>(m) {
        var hashes = 0
        override fun hashCode(): Int { hashes++; return super.hashCode() }
    }

    companion object {
        private val dir = File("src/test/resources/golden/packs")
        private val tmp = Files.createTempDirectory("boar-search-speed").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private var n = 0
        private fun copy(name: String) = File(tmp, "${n++}-$name").also { File(dir, name).copyTo(it, overwrite = true) }.path
        private const val DIMS = 384

        /** The English fixture pack labelled English, with lead vectors (article n along axis n), over [db]. */
        private fun englishPack(wrap: (SqlDatabase) -> SqlDatabase = { it }): WikiPack {
            val path = copy("mini.sqlite")
            JdbcSqlite(path).apply {
                execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('language', 'en')")
                exec("CREATE TABLE lead_vecs (article_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
                for (id in query("SELECT id FROM articles") { it.long(0) }) execute("INSERT INTO lead_vecs VALUES (?, ?, ?)", listOf(id, 1.0 / 127, axis(id)))
                close()
            }
            return WikiPack.open(wrap(JdbcSqlite(path)), jvmZstd)
        }

        private fun axis(id: Long) = ByteArray(DIMS).also { it[(id % DIMS).toInt()] = 127 }
        private fun ptPack(wrap: (SqlDatabase) -> SqlDatabase = { it }) = WikiPack.open(wrap(JdbcSqlite(copy("pt-mini.sqlite"))), jvmZstd)
        private fun kb(wrap: (SqlDatabase) -> SqlDatabase = { it }) = KnowledgeBase(wrap(JdbcSqlite(copy("kb.sqlite"))))
        /** The knowledge base's meaning scan (the read of every embedding). */
        private val embeddingScan: (String) -> Boolean = { it.contains("FROM chunk_embeddings e") }
    }

    // --- Pass 2 reuses pass 1 --------------------------------------------------------------------------------------

    @Test fun `the English-names pass doesn't embed or scan again a text the first pass already did`() {
        // A Portuguese question whose lexicon name is its own text: the second pass searches the very same text.
        val q = "fotossíntese das plantas"
        assertTrue(RagPure.searchesInPortuguese(q))
        val lexicon = mapOf(q to q)
        assertEquals(listOf(q), PtLexicon.englishNamesIn(q, lexicon))
        val embedded = ArrayList<String>()
        val sql = arrayOf<CountingSql?>(null)
        val kb = kb { CountingSql(it, embeddingScan).also { c -> sql[0] = c } }
        kb.semanticSearch(GoldenEmbedding.hashVec("warm"), 1)
        val scansBefore = sql[0]!!.n
        Retriever(kb, { emptyList() }, { t -> embedded += t; GoldenEmbedding.hashVec(t) }, { lexicon }).retrieve(q, 6)
        assertEquals("one embedding per text a search reads", listOf(q), embedded)
        assertEquals("the knowledge base isn't read again", scansBefore, sql[0]!!.n)
    }

    @Test fun `a pack search asks the pack for the stems of a text once`() {
        val inserts = arrayOf<CountingSql?>(null)
        val pack = englishPack { CountingSql(it) { s -> s.startsWith("INSERT INTO temp.qtok") }.also { c -> inserts[0] = c } }
        // The English-names pass: its query is its titles, joined, so the pack stems the same text twice.
        val names = listOf("Black hole", "Vaccine")
        pack.search(names.joinToString(" "), PackSearchOptions(titles = names))
        val first = inserts[0]!!.n
        assertTrue("the search stems something", first > 0)
        // Every text stemmed once: the same search again stems nothing.
        pack.search(names.joinToString(" "), PackSearchOptions(titles = names))
        assertEquals(first, inserts[0]!!.n)
    }

    @Test fun `a pack scans its lead vectors once per vector`() {
        val pack = englishPack()
        val vec = FloatArray(DIMS).also { it[(pack.resolveTitle("Vaccine", fuzzy = false)!! % DIMS).toInt()] = 1f }
        val opts = PackSearchOptions(queryVec = vec, meaningFloor = 0.5, semanticKeep = 0.8)
        val a = pack.search("How do jabs train the body", opts)
        val b = pack.search("How do jabs train the body to fight", opts)
        assertEquals(1, pack.meaningScans)
        assertTrue(a.any { it.title == "Vaccine" } && b.any { it.title == "Vaccine" })
    }

    @Test fun `a pack that forgot its queries scans the same vector again`() {
        val pack = englishPack()
        val vec = FloatArray(DIMS).also { it[(pack.resolveTitle("Vaccine", fuzzy = false)!! % DIMS).toInt()] = 1f }
        val opts = PackSearchOptions(queryVec = vec, meaningFloor = 0.5, semanticKeep = 0.8)
        pack.search("How do jabs train the body", opts)
        pack.forgetQueries()
        pack.search("How do jabs train the body", opts)
        assertEquals(2, pack.meaningScans)
    }

    // --- The knowledge base's embeddings in memory ----------------------------------------------------------------

    @Test fun `the knowledge base reads its embeddings once, not on every search`() {
        val sql = arrayOf<CountingSql?>(null)
        val kb = kb { CountingSql(it, embeddingScan).also { c -> sql[0] = c } }
        for (q in listOf("What is a black hole made of", "How do vaccines work", "photosynthesis in plants")) kb.semanticSearch(GoldenEmbedding.hashVec(q), 12, 0.0)
        assertEquals(1, sql[0]!!.n)
    }

    @Test fun `a passage added or removed is searched at once, and a collection switched off is left out`() {
        val kb = kb()
        val vec = GoldenEmbedding.hashVec("zqxv wibblefrob plonk")
        kb.semanticSearch(vec, 6, 0.0)
        val loads = kb.vectorLoads
        kb.createCollection("c1", "Mine", "mine.txt", 1, 1, 10)
        kb.insertChunk(Chunk("c1-d1-c0", "c1-d1", "Wibblefrob notes", "zqxv wibblefrob plonk", collectionId = "c1"), vec)
        assertEquals("c1-d1-c0", kb.semanticSearch(vec, 6, 0.0).first().chunkId)
        assertEquals("the change reads them again", loads + 1, kb.vectorLoads)
        assertEquals("c1-d1-c0", kb.semanticSearch(vec, 6, 0.0, ownOnly = true).single().chunkId)
        kb.setCollectionActive("c1", false)
        assertTrue(kb.semanticSearch(vec, 6, 0.0).none { it.chunkId == "c1-d1-c0" })
        kb.setCollectionActive("c1", true)
        assertEquals("c1-d1-c0", kb.semanticSearch(vec, 6, 0.0).first().chunkId)
        kb.deleteCollection("c1")
        assertTrue(kb.semanticSearch(vec, 6, 0.0).none { it.chunkId == "c1-d1-c0" })
    }

    @Test fun `a change written through another connection is searched too`() {
        val path = copy("kb.sqlite")
        val kb = KnowledgeBase(JdbcSqlite(path))
        val vec = GoldenEmbedding.hashVec("zqxv wibblefrob plonk")
        kb.semanticSearch(vec, 6, 0.0)
        KnowledgeBase(JdbcSqlite(path)).insertChunk(Chunk("seed-x", "seed-x", "Wibblefrob", "zqxv wibblefrob plonk"), vec)
        assertEquals("seed-x", kb.semanticSearch(vec, 6, 0.0).first().chunkId)
    }

    // --- Warm-up -------------------------------------------------------------------------------------------------

    @Test fun `the lexicon isn't hashed whole on each search`() {
        val lexicon = HashCountingMap(mapOf("fotossintese" to "Photosynthesis", "vacina" to "Vaccine"))
        // "Fotossíntese e vacinas": single words looked up among the English names too.
        repeat(3) { PtLexicon.englishNamesIn("Como funciona a vacinação e a fotossíntese hoje?", lexicon) }
        assertEquals(0, lexicon.hashes)
    }

    @Test fun `the warm-up loads everything once and the searches after it load nothing`() {
        val lexicon = HashMap(RagTextGoldenTest.lexicon)
        val kb = kb()
        val en = OpenPack.Format2("local-mini-en", englishPack())
        val retriever = Retriever(kb, { listOf(en) }, GoldenEmbedding::hashVec, { lexicon }, SearchModelFloors.GRANITE_R2)
        val builds = PtLexicon.titleIndexBuilds
        retriever.warmUp()
        retriever.warmUp()
        assertEquals(1, en.pack.leadMatrixLoads)
        assertEquals(1, kb.vectorLoads)
        assertEquals(builds + 1, PtLexicon.titleIndexBuilds)
        retriever.retrieve("O que é um buraco negro?", 6)
        retriever.retrieve("What is a black hole?", 6)
        assertEquals(1, en.pack.leadMatrixLoads)
        assertEquals(1, kb.vectorLoads)
        assertEquals(builds + 1, PtLexicon.titleIndexBuilds)
    }

    @Test fun `without a meaning floor the warm-up and the searches leave the lead vectors unread`() {
        val kb = kb()
        val en = OpenPack.Format2("local-mini-en", englishPack())
        val retriever = Retriever(kb, { listOf(en) }, GoldenEmbedding::hashVec, { RagTextGoldenTest.lexicon }, SearchModelFloors.BGE_SMALL)
        retriever.warmUp()
        assertEquals(0, en.pack.leadMatrixLoads)
        assertEquals(1, kb.vectorLoads)
        retriever.retrieve("What is a black hole?", 6)
        assertEquals(0, en.pack.leadMatrixLoads)
    }

    @Test fun `a search that arrives during the warm-up gets the same result and nothing is loaded twice`() {
        val q = "O que é um buraco negro e como funciona uma vacina?"
        fun retriever(kb: KnowledgeBase, en: OpenPack.Format2, lexicon: Map<String, String>) =
            Retriever(kb, { listOf(en) }, GoldenEmbedding::hashVec, { lexicon }, SearchModelFloors.GRANITE_R2)
        val expected = retriever(kb(), OpenPack.Format2("local-mini-en", englishPack()), HashMap(RagTextGoldenTest.lexicon)).retrieve(q, 6)
        repeat(3) {
            val kb = kb()
            val en = OpenPack.Format2("local-mini-en", englishPack())
            val r = retriever(kb, en, HashMap(RagTextGoldenTest.lexicon))
            val builds = PtLexicon.titleIndexBuilds
            val warm = Thread { r.warmUp() }.apply { start() }
            val found = r.retrieve(q, 6)
            warm.join()
            assertEquals(expected, found)
            assertEquals(1, en.pack.leadMatrixLoads)
            assertEquals(1, kb.vectorLoads)
            assertEquals(builds + 1, PtLexicon.titleIndexBuilds)
        }
    }

    // --- The other language's pack -------------------------------------------------------------------------------

    @Test fun `another language's pack isn't searched when the question's own language fills the places, and the result is the same`() {
        val ptQueries = CountingSql(JdbcSqlite(copy("pt-mini.sqlite")))
        val pt = OpenPack.Format2("local-pt-mini", WikiPack.open(ptQueries, jvmZstd))
        val en = OpenPack.Format2("local-mini-en", englishPack())
        val kb = kb()
        fun search(q: String, vararg packs: OpenPack) = Retriever(kb, { packs.toList() }, GoldenEmbedding::hashVec, { RagTextGoldenTest.lexicon }).retrieve(q, 6)
        for (q in listOf("How does post-quantum cryptography protect a digital signature from quantum computing?", "Which signature schemes resist Shor's algorithm?")) {
            val alone = search(q, en)
            ptQueries.n = 0
            val both = search(q, en, pt)
            assertEquals("${alone.map { it.title }}", 6, alone.size)
            assertEquals(q, 0, ptQueries.n)
            assertEquals(q, alone, both)
        }
    }

    @Test fun `another language's pack is still searched when places are left`() {
        val enQueries = arrayOf<CountingSql?>(null)
        val en = OpenPack.Format2("local-mini-en", englishPack { CountingSql(it).also { c -> enQueries[0] = c } })
        val pt = OpenPack.Format2("local-pt-mini", ptPack())
        enQueries[0]!!.n = 0
        val r = Retriever(kb(), { listOf(en, pt) }, GoldenEmbedding::hashVec, { RagTextGoldenTest.lexicon })
            .retrieve("Fale sobre a Revolução Francesa e o fado em Lisboa", 6)
        assertTrue(enQueries[0]!!.n > 0)
        assertTrue(r.map { it.title }.toString(), r.any { it.chunkId.startsWith("pack:local-mini-en:") && it.title == "French Revolution" })
    }
}
