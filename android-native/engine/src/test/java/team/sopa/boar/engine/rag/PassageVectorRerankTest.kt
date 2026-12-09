package team.sopa.boar.engine.rag

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * V24 (rag-search step 1, Dec 4): when every installed format-2 pack stores a vector for each passage (chunk_vecs) from
 * the app's own search model (meta.embeddingModelSha256), the search takes 24 passages, ranks them by the cosine of each
 * passage's own vector to the question and keeps the best [topK]. Nothing is embedded but the question. A pack without
 * chunk_vecs, or with another model's, keeps today's search.
 *
 * The fixture's vectors are synthetic: every passage points along axis 0 except the target, along axis 1, and the
 * question points along axis 1. So the target is the closest passage, and the others tie (they keep the pool's order).
 */
class PassageVectorRerankTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-v24").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private const val DIMS = 384
        private const val PACK_ID = "local-mini"
        private const val QUESTION = "post-quantum signature schemes based on hash functions"
        private val R2 = SearchModelFloors.GRANITE_R2_SHA256

        private fun axis(i: Int) = ByteArray(DIMS).also { it[i] = 127 }
        private val toward1: (String) -> FloatArray = { FloatArray(DIMS).also { it[1] = 1f } }

        private var n = 0

        /** mini.sqlite labelled with [sha] as its search model; with chunk_vecs when [vectors] (the target along axis 1). */
        private fun pack(sha: String?, vectors: Boolean, target: Long? = null, missing: Set<Long> = emptySet(), id: String = PACK_ID): OpenPack.Format2 {
            val copy = File(tmp, "p${n++}.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            val db = JdbcSqlite(copy.path)
            db.execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('embeddingModelSha256', ?)", listOf(sha ?: ""))
            if (vectors) {
                db.exec("CREATE TABLE chunk_vecs (chunk_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
                for (c in db.query("SELECT id FROM chunks") { it.long(0) }) {
                    if (c in missing) continue
                    db.execute("INSERT INTO chunk_vecs VALUES (?, ?, ?)", listOf(c, 1.0 / 127, axis(if (c == target) 1 else 0)))
                }
            }
            return OpenPack.Format2(id, WikiPack.open(db, jvmZstd))
        }

        private fun emptyKb() = KnowledgeBase(JdbcSqlite(File(tmp, "kb${n++}.sqlite").path))

        /** The rerank alone: item D's article companion (ArticleCompanionTest) is switched off here. */
        private fun retriever(vararg packs: OpenPack, kb: KnowledgeBase = emptyKb(), floors: SearchModelFloors = SearchModelFloors.GRANITE_R2) =
            Retriever(kb, { packs.toList() }, toward1, { emptyMap() }, floors).apply { articleCompanion = false }

        private fun ids(r: List<Chunk>) = r.map { it.chunkId }
        private fun packChunk(c: Chunk) = c.chunkId.substringAfterLast(':').toLong()

        /** Today's passages for the question at 24 (16 in this pack) (a pack without chunk_vecs), the pool V24 reranks. */
        private val pool by lazy { retriever(pack(R2, vectors = false)).retrieve(QUESTION, 24) }
    }

    @Test fun `the fixture question's pool is today's search at 24, wider than three times 4`() {
        // The mini pack has 16 passages for it: the pool's last is past anything a smaller pool (topK 4, 8 or 12) reads.
        assertTrue(ids(pool).toString(), pool.size in 13..24)
    }

    @Test fun `with chunk vectors from the app's search model the passage closest to the question comes first`() {
        val target = pool.last()
        val got = retriever(pack(R2, vectors = true, target = packChunk(target))).retrieve(QUESTION, 4)
        // The pool's last passage leads; the rest tie and keep the pool's order.
        assertEquals(ids(listOf(target) + pool.filter { it != target }.take(3)), ids(got))
    }

    @Test fun `the passages kept are the pool's, as many as asked`() {
        val target = pool[10]
        val got = retriever(pack(R2, vectors = true, target = packChunk(target))).retrieve(QUESTION, 6)
        assertEquals(6, got.size)
        assertTrue(ids(got).toString(), ids(got).all { it in ids(pool) })
        assertEquals(target.chunkId, got.first().chunkId)
    }

    @Test fun `a passage without a stored vector goes after the scored ones`() {
        val target = pool.last()
        val first = pool.first()
        val got = retriever(pack(R2, vectors = true, target = packChunk(target), missing = setOf(packChunk(first)))).retrieve(QUESTION, 4)
        assertEquals(ids(listOf(target) + pool.filter { it != target && it != first }.take(3)), ids(got))
    }

    @Test fun `a knowledge base passage is scored by its stored embedding`() {
        val target = pool.last()
        val kb = emptyKb()
        // Cosine 0_95 to the question: under the target (1_0), over the pack's other passages (0).
        val v = FloatArray(DIMS).also { it[1] = 0.95f; it[2] = 0.3122f }
        kb.insertChunk(Chunk("kb-hash-1", "kb-hash", "Hash-based signatures", "Hash-based signature schemes are post-quantum signature schemes built on hash functions."), v)
        val got = retriever(pack(R2, vectors = true, target = packChunk(target)), kb = kb).retrieve(QUESTION, 4)
        assertEquals(ids(got).toString(), listOf(target.chunkId, "kb-hash-1"), ids(got).take(2))
    }

    @Test fun `a pack without chunk vectors keeps today's search`() {
        val today = retriever(pack(R2, vectors = false)).retrieve(QUESTION, 4)
        assertEquals(4, today.size)
        // The fixture tells the two apart: today's 4 don't hold the pool's last passage, V24's lead with it.
        assertFalse(ids(today).toString(), pool.last().chunkId in ids(today))
    }

    @Test fun `chunk vectors from another search model or none named keep today's search`() {
        val today = ids(retriever(pack(R2, vectors = false)).retrieve(QUESTION, 4))
        val target = packChunk(pool.last())
        for (sha in listOf(SearchModelFloors.BGE_SMALL_SHA256, "", null)) {
            assertEquals("pack model $sha", today, ids(retriever(pack(sha, vectors = true, target = target)).retrieve(QUESTION, 4)))
        }
        // The app on bge-small, the pack's vectors from r2: not the question's model.
        val bgeToday = ids(retriever(pack(R2, vectors = false), floors = SearchModelFloors.BGE_SMALL).retrieve(QUESTION, 4))
        assertEquals(bgeToday, ids(retriever(pack(R2, vectors = true, target = target), floors = SearchModelFloors.BGE_SMALL).retrieve(QUESTION, 4)))
    }

    @Test fun `one installed pack without chunk vectors keeps today's search for every pack`() {
        val target = packChunk(pool.last())
        val today = ids(retriever(pack(R2, vectors = false), pack(R2, vectors = false, id = "local-other")).retrieve(QUESTION, 4))
        val mixed = ids(retriever(pack(R2, vectors = true, target = target), pack(R2, vectors = false, id = "local-other")).retrieve(QUESTION, 4))
        assertEquals(today, mixed)
    }

    @Test fun `the rerank can be switched off to compare with today's search`() {
        val target = pool.last()
        val r = retriever(pack(R2, vectors = true, target = packChunk(target)))
        val on = ids(r.retrieve(QUESTION, 4))
        r.passageRerank = false
        val off = ids(r.retrieve(QUESTION, 4))
        assertNotEquals(on, off)
        assertEquals(ids(retriever(pack(R2, vectors = false)).retrieve(QUESTION, 4)), off)
    }

    @Test fun `a pack knows whether its chunk vectors are from a given search model`() {
        assertTrue(pack(R2, vectors = true).pack.hasChunkVectorsFrom(R2))
        assertFalse(pack(R2, vectors = true).pack.hasChunkVectorsFrom(SearchModelFloors.BGE_SMALL_SHA256))
        assertFalse(pack("", vectors = true).pack.hasChunkVectorsFrom(""))
        assertFalse(pack(R2, vectors = false).pack.hasChunkVectorsFrom(R2))
    }

    @Test fun `the search model's floors name the model, so every retriever the app builds checks the packs against it`() {
        assertEquals(R2, SearchModelFloors.forModel(R2).modelSha256)
        assertEquals(SearchModelFloors.BGE_SMALL_SHA256, SearchModelFloors.forModel(SearchModelFloors.BGE_SMALL_SHA256).modelSha256)
    }
}
