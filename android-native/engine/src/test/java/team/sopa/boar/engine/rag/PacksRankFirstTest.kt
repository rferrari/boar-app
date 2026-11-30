package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.SqlDatabase
import team.sopa.boar.engine.db.SqlRow

/**
 * Fix A (t9 1706, measured 30 Nov on the F3): on cp-enwiki-core the format-1 query joined every FTS match to `chunks`
 * (body and vec, ~300k rows, 3 GB read) before keeping the best 400, 29-34 s per question. The ranking now happens
 * inside FTS and only the 400 are joined. The rows and their order must not change.
 */
class PacksRankFirstTest {
    /** The query as it was before fix A, kept here as the reference for the rows and their order. */
    private val before = """SELECT c.id, c.title, c.body, c.vec, bm25(chunks_fts) AS rank, c.source
               FROM chunks_fts f JOIN chunks c ON c.id = f.rowid
               WHERE chunks_fts MATCH ? ORDER BY rank LIMIT ?"""

    /** A format-1 pack with more matches than [Packs.PACK_CANDIDATES], so the cut at 400 decides what comes back. */
    private fun bigPack(): JdbcSqlite {
        val db = JdbcSqlite()
        db.exec("CREATE TABLE chunks(id INTEGER PRIMARY KEY, title TEXT, body TEXT, source TEXT, scale REAL, vec BLOB)")
        db.exec("CREATE VIRTUAL TABLE chunks_fts USING fts5(title, body, content='chunks', content_rowid='id')")
        val words = listOf("mozi", "love", "universal", "view", "harm", "principle", "river", "stone")
        val rnd = java.util.Random(7)
        db.transaction {
            for (i in 1..1500) {
                val body = (1..(8 + rnd.nextInt(30))).joinToString(" ") { words[rnd.nextInt(words.size)] } + " passage $i"
                val vec = ByteArray(384) { (rnd.nextInt(255) - 127).toByte() }
                db.execute("INSERT INTO chunks(id, title, body, source, scale, vec) VALUES (?, ?, ?, ?, 1.0, ?)",
                    listOf(i.toLong(), "Article ${i % 97}", body, if (i % 5 == 0) "Wikipedia — https://example.org/$i" else null, vec))
            }
        }
        db.exec("INSERT INTO chunks_fts(chunks_fts) VALUES('rebuild')")
        return db
    }

    @Test fun `the 400 kept rows and their order are the same as before fix A`() {
        bigPack().use { db ->
            for (q in listOf("Explain Mozi's views on universal love.", "What is the harm principle?", "river stone")) {
                val lq = RagPure.buildLexicalQuery(q)!!
                val ref = db.query(before, listOf(lq.match, Packs.PACK_CANDIDATES)) { it.long(0) to it.double(4) }
                assertTrue("$q matches more rows than the cut", db.query("SELECT count(*) FROM chunks_fts WHERE chunks_fts MATCH ?", listOf(lq.match)) { it.long(0) }.first() > Packs.PACK_CANDIDATES)
                val seen = ArrayList<Pair<Long, Double>>()
                val recording = Recording(db) { sql, rows -> if ("chunks_fts MATCH" in sql) seen += rows }
                val vec = GoldenEmbedding.hashVec(q)
                val r = Packs.searchFormat1(recording, "local-fixture", q, vec, 8)
                assertEquals("ids and rank order: $q", ref, seen)
                // The lists built from them, against the same lists built from the old rows.
                val old = Packs.searchFormat1(Recording(db, replace = before), "local-fixture", q, vec, 8)
                assertEquals("lexical: $q", old.lexical, r.lexical)
                assertEquals("semantic: $q", old.semantic, r.semantic)
            }
        }
    }

    @Test fun `the limit sits inside the FTS subquery, before the join to chunks`() {
        bigPack().use { db ->
            val sqls = ArrayList<String>()
            Packs.searchFormat1(Recording(db) { sql, _ -> sqls += sql }, "local-fixture", "Mozi universal love", GoldenEmbedding.hashVec("x"), 8)
            val sql = sqls.single { "chunks_fts MATCH" in it }.replace(Regex("\\s+"), " ")
            val inner = Regex("\\(SELECT rowid AS id, bm25\\(chunks_fts\\) AS rank FROM chunks_fts WHERE chunks_fts MATCH \\? ORDER BY rank LIMIT \\?\\)").find(sql)
            assertTrue("the ranking and its LIMIT run inside FTS: $sql", inner != null)
            assertTrue("chunks is joined after the cut: $sql", sql.indexOf("JOIN chunks") > inner!!.range.last)
        }
    }

    /** A database that records each query's SQL and its (id, rank) rows, or runs [replace] in place of the pack query. */
    private class Recording(
        private val db: SqlDatabase, private val replace: String? = null,
        private val onQuery: (String, List<Pair<Long, Double>>) -> Unit = { _, _ -> },
    ) : SqlDatabase by db {
        override fun <T> query(sql: String, args: List<Any?>, map: (SqlRow) -> T): List<T> {
            val run = if (replace != null && "chunks_fts MATCH" in sql) replace else sql
            val ids = ArrayList<Pair<Long, Double>>()
            val out = db.query(run, args) { row -> ids += row.long(0) to row.double(4); map(row) }
            onQuery(run, ids)
            return out
        }
    }
}
