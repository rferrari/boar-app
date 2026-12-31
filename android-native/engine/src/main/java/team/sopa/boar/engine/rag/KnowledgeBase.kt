package team.sopa.boar.engine.rag

import team.sopa.boar.engine.db.SqlDatabase
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The on-phone knowledge base (port of src/rag/db.ts + the searches of src/rag/retrieve.ts): an FTS5 table for
 * keyword search and float32 embeddings for semantic search, plus chat history, feedback, telemetry and user
 * collections. Same file and schema as the Expo app (files/SQLite/aoair_knowledge.db), so an upgrade keeps them.
 */
data class CollectionDoc(val title: String, val source: String, val body: String)

class KnowledgeBase(private val db: SqlDatabase) {
    data class Collection(
        val id: String, val name: String, val sourceFilename: String?, val docCount: Long, val chunkCount: Long,
        val sizeBytes: Long, val active: Boolean, val createdAt: Long,
        /** Its passages as the text page lists them: the stored parts without the file's card ([collectionPassages]). */
        val passages: Long = chunkCount,
    )

    init { migrate() }

    private fun migrate() {
        db.exec(SCHEMA)
        val columns = db.query("PRAGMA table_info(chunks)") { it.string("name") }
        if ("collection_id" !in columns) db.exec("ALTER TABLE chunks ADD COLUMN collection_id TEXT REFERENCES custom_collections(id)")
        // A file's parts and a collection's chunks are looked up by these (the files' cards, a source read whole, a
        // collection removed): without an index each is a scan of every chunk. After the ALTER, which adds the column.
        db.exec("CREATE INDEX IF NOT EXISTS idx_chunks_doc ON chunks(doc_id); CREATE INDEX IF NOT EXISTS idx_chunks_collection ON chunks(collection_id);")
        // The imports' on/off switch is gone (adam, Dec 14): one switched off before is searched again, since nothing
        // could switch it back on.
        db.exec("UPDATE custom_collections SET active = 1 WHERE active = 0")
    }

    fun insertChunk(chunk: Chunk, embedding: FloatArray) = db.transaction {
        db.execute(
            "INSERT OR REPLACE INTO chunks (chunk_id, doc_id, title, body, source, collection_id) VALUES (?, ?, ?, ?, ?, ?)",
            listOf(chunk.chunkId, chunk.docId, chunk.title, chunk.body, chunk.source, chunk.collectionId),
        )
        db.execute("INSERT OR REPLACE INTO chunks_fts (chunk_id, doc_id, title, body) VALUES (?, ?, ?, ?)", listOf(chunk.chunkId, chunk.docId, chunk.title, chunk.body))
        db.execute("INSERT OR REPLACE INTO chunk_embeddings (chunk_id, embedding, dim) VALUES (?, ?, ?)", listOf(chunk.chunkId, toBlob(embedding), embedding.size))
    }.also { changed() }

    /** Seed chunks (bundled corpus and corpus packs, not imported documents). */
    fun seedChunkCount(): Long = db.query("SELECT COUNT(*) FROM chunks WHERE collection_id IS NULL$NOT_BOAR") { it.long(0) }.first()

    fun hasChunk(chunkId: String): Boolean = db.query("SELECT 1 FROM chunks WHERE chunk_id = ?", listOf(chunkId)) { 1 }.isNotEmpty()

    fun chunkCount(): Long = db.query("SELECT COUNT(*) FROM chunks") { it.long(0) }.first()

    /** Deletes seed-corpus chunks (never user-imported ones) by id. */
    fun deleteSeedChunks(ids: List<String>) {
        if (ids.isEmpty()) return
        val marks = ids.joinToString(", ") { "?" }
        val seed = "SELECT chunk_id FROM chunks WHERE collection_id IS NULL AND chunk_id IN ($marks)"
        db.transaction {
            db.execute("DELETE FROM chunks_fts WHERE chunk_id IN ($seed)", ids)
            db.execute("DELETE FROM chunk_embeddings WHERE chunk_id IN ($seed)", ids)
            db.execute(seed.replace("SELECT chunk_id FROM", "DELETE FROM"), ids)
        }
        changed()
    }

    /** Deletes seed-corpus chunks whose id starts with [prefix] (GLOB: case-sensitive, "_" literal); returns how many. */
    fun deleteSeedChunksWithPrefix(prefix: String): Long {
        val pattern = prefix.replace(Regex("[*?\\[\\]]"), "") + "*"
        val seed = "SELECT chunk_id FROM chunks WHERE collection_id IS NULL AND chunk_id GLOB ?"
        return db.transaction {
            db.execute("DELETE FROM chunks_fts WHERE chunk_id IN ($seed)", listOf(pattern))
            db.execute("DELETE FROM chunk_embeddings WHERE chunk_id IN ($seed)", listOf(pattern))
            db.execute(seed.replace("SELECT chunk_id FROM", "DELETE FROM"), listOf(pattern))
        }.also { changed() }
    }

    fun collections(): List<Collection> = db.query(
        """SELECT cc.*, (SELECT COUNT(*) FROM chunks c WHERE c.collection_id = cc.id AND c.chunk_id NOT LIKE '%${OwnFiles.CARD_SUFFIX}') AS passages
           FROM custom_collections cc ORDER BY cc.created_at DESC""") {
        Collection(it.string("id")!!, it.string("name")!!, it.string("source_filename"), it.long("doc_count"), it.long("chunk_count"),
            it.long("size_bytes"), it.long("active") == 1L, it.long("created_at"), it.long("passages"))
    }

    fun createCollection(id: String, name: String, sourceFilename: String?, docCount: Long, chunkCount: Long, sizeBytes: Long, now: Long = System.currentTimeMillis()) {
        db.execute(
            "INSERT INTO custom_collections (id, name, source_filename, doc_count, chunk_count, size_bytes, active, created_at) VALUES (?, ?, ?, ?, ?, ?, 1, ?)",
            listOf(id, name, sourceFilename, docCount, chunkCount, sizeBytes, now),
        )
    }

    /**
     * getCollectionDocs: each distinct passage of a collection, in chunk order. Cards (OwnFiles.card) stay out: they're
     * BOAR's index of a file, and a re-imported export would turn them into the user's text.
     */
    fun collectionDocs(id: String): List<CollectionDoc> =
        db.query("SELECT DISTINCT title, body, source FROM chunks WHERE collection_id = ? AND chunk_id NOT LIKE '%${OwnFiles.CARD_SUFFIX}' ORDER BY chunk_id", listOf(id)) {
            CollectionDoc(it.string("title")!!, it.string("source") ?: "", it.string("body")!!)
        }

    /**
     * An import's text as BOAR stored it, for reading it on the phone (adam, Dec 14): every passage in the order it was
     * stored (part 10 after part 9, which [collectionDocs]' id order doesn't give), without the file's card.
     */
    fun collectionPassages(id: String): List<CollectionDoc> =
        db.query("SELECT title, body, source FROM chunks WHERE collection_id = ? AND chunk_id NOT LIKE '%${OwnFiles.CARD_SUFFIX}' ORDER BY rowid", listOf(id)) {
            CollectionDoc(it.string("title") ?: "", it.string("source") ?: "", it.string("body") ?: "")
        }

    /**
     * Up to [limit] of the built-in library's articles (title, body), a different handful for each [seed]: the Daily
     * Quiz's pool. The user's own files never come in.
     */
    fun seedArticles(seed: Long, limit: Int): List<Pair<String, String>> = db.query(
        // Only the opening: the quiz shows an article's first sentence, and a few thousand bodies would be megabytes.
        "SELECT title, substr(body, 1, 600) AS head FROM chunks WHERE collection_id IS NULL AND title IS NOT NULL$NOT_BOAR ORDER BY chunk_id",
    ) { (it.string("title") ?: "") to (it.string("head") ?: "") }.filter { it.first.isNotBlank() }.shuffled(kotlin.random.Random(seed)).take(limit)
    /** One document's parts (the built-in library's, or a file in Personal Files), for reading it whole (SourceArticle). */
    fun docParts(docId: String): List<Chunk> =
        // Not the file's card (OwnFiles.card): it describes the file, it isn't part of its text.
        db.query("SELECT chunk_id, doc_id, title, body, source, collection_id FROM chunks WHERE doc_id = ? AND chunk_id NOT LIKE '%${OwnFiles.CARD_SUFFIX}'", listOf(docId)) {
            Chunk(it.string("chunk_id")!!, it.string("doc_id")!!, it.string("title") ?: "", it.string("body") ?: "", it.string("source"), it.string("collection_id"))
        }

    /** A document's part with its embedding (null when it has none), for MoreOfArticle; never the file's card (as [docParts]). */
    class DocPart(val chunkId: String, val body: String, val source: String?, val embedding: FloatArray?)

    /** Every part of [docId] in the order they were stored (the opening first), each with its embedding (MoreOfArticle, Read more sources). */
    fun docPartsWithEmbeddings(docId: String): List<DocPart> = db.query(
        """SELECT c.chunk_id, c.body, c.source, e.embedding FROM chunks c LEFT JOIN chunk_embeddings e ON e.chunk_id = c.chunk_id
           WHERE c.doc_id = ? AND c.chunk_id NOT LIKE '%${OwnFiles.CARD_SUFFIX}' ORDER BY c.rowid""",
        listOf(docId),
    ) { DocPart(it.string(0)!!, it.string(1)!!, it.string(2), it.blob(3)?.let(::fromBlob)) }

    fun setCollectionActive(id: String, active: Boolean) {
        db.execute("UPDATE custom_collections SET active = ? WHERE id = ?", listOf(if (active) 1 else 0, id))
    }

    /**
     * Every Personal Files collection erased so its text can't be read back from the database file (Forgot PIN; t9's
     * review): pages freed are overwritten (secure_delete), the search index is merged so the deleted words leave its
     * segments, and the write-ahead log is emptied.
     */
    fun eraseAllCollections() {
        db.exec("PRAGMA secure_delete = ON")
        try {
            collections().forEach { deleteCollection(it.id) }
            db.exec("INSERT INTO chunks_fts(chunks_fts) VALUES('optimize')")
        } finally {
            db.exec("PRAGMA secure_delete = OFF")
        }
        // The log must really be emptied: a checkpoint blocked by a reader reports busy (its first column) instead of
        // failing (CodeRabbit). Retried for a moment; still busy, the erase fails, and Forgot PIN keeps the PIN.
        repeat(30) {
            val busy = db.query("PRAGMA wal_checkpoint(TRUNCATE)") { it.long(0) }.firstOrNull() ?: 0L
            if (busy == 0L) return
            Thread.sleep(100)
        }
        error("the write-ahead log couldn't be emptied: a reader holds it")
    }

    fun deleteCollection(id: String) {
        val rows = "SELECT chunk_id FROM chunks WHERE collection_id = ?"
        db.transaction {
            db.execute("DELETE FROM chunk_embeddings WHERE chunk_id IN ($rows)", listOf(id))
            db.execute("DELETE FROM chunks_fts WHERE chunk_id IN ($rows)", listOf(id))
            db.execute("DELETE FROM chunks WHERE collection_id = ?", listOf(id))
            db.execute("DELETE FROM custom_collections WHERE id = ?", listOf(id))
        }
        changed()
    }

    /**
     * BM25 keyword search over the question's content words, gated by term coverage (no numeric bm25 floor:
     * its scale depends on the corpus). Hits carry their real similarity when they have an embedding. [ownOnly]: the
     * user's collections only.
     */
    fun lexicalSearch(query: String, queryVec: FloatArray, limit: Int, ownOnly: Boolean = false, minSimilarity: Double? = null): List<Chunk> {
        val lq = RagPure.buildLexicalQuery(query) ?: return emptyList()
        val rows = db.query(
            """SELECT f.chunk_id, f.doc_id, f.title, f.body, bm25(chunks_fts) AS rank, e.embedding, c.collection_id
               FROM chunks_fts f
               JOIN chunks c ON c.chunk_id = f.chunk_id
               LEFT JOIN chunk_embeddings e ON e.chunk_id = f.chunk_id
               LEFT JOIN custom_collections cc ON cc.id = c.collection_id
               WHERE chunks_fts MATCH ? AND (c.collection_id IS NULL OR cc.active = 1)${if (ownOnly) OWN_ONLY else ""}$NOT_BOAR_C
               ORDER BY rank LIMIT ?""",
            listOf(lq.match, limit * LEXICAL_CANDIDATE_MULTIPLIER),
        ) {
            val emb = it.blob("embedding")
            Chunk(
                chunkId = it.string("chunk_id")!!, docId = it.string("doc_id")!!, title = it.string("title") ?: "", body = it.string("body") ?: "",
                collectionId = it.string("collection_id"), score = -it.double("rank"), matchType = MatchType.LEXICAL,
                similarity = emb?.let { b -> RagPure.cosine(queryVec, fromBlob(b)) },
            )
        }
        // [minSimilarity]: only hits at least this close count toward [limit] (the place an answer keeps for a file, Retriever).
        return RagPure.filterByTermCoverage(rows, lq.terms).let { r -> if (minSimilarity == null) r else r.filter { (it.similarity ?: 0.0) >= minSimilarity } }.take(limit)
    }

    /**
     * Brute-force cosine search over the stored embeddings, with a similarity floor (MIN_SEMANTIC_SIMILARITY by default).
     * [ownOnly]: the user's collections only. The embeddings are held in memory ([warmUp], or the first search), as a pack's
     * lead vectors are: reading them from the database on every search was most of this scan's time (F3: 122 ms an
     * English question, 210 ms a Portuguese one). Any change to the passages reads them again; whether a collection is
     * switched on is read on each search.
     */
    fun semanticSearch(queryVec: FloatArray, limit: Int, minSimilarity: Double = RagPure.MIN_SEMANTIC_SIMILARITY, ownOnly: Boolean = false): List<Chunk> {
        val v = vectors() ?: return semanticSearchSql(queryVec, limit, minSimilarity, ownOnly)
        val active = db.query("SELECT id FROM custom_collections WHERE active = 1") { it.string(0)!! }.toHashSet()
        val scored = ArrayList<Pair<String, Double>>()
        for (i in v.ids.indices) {
            val c = v.collections[i]
            if (if (c == null) ownOnly else c !in active) continue
            scored += v.ids[i] to RagPure.cosine(queryVec, v.vecs[i])
        }
        return keptPassages(scored, limit, minSimilarity)
    }

    /** [semanticSearch] on the database: a knowledge base too large to hold in memory. */
    private fun semanticSearchSql(queryVec: FloatArray, limit: Int, minSimilarity: Double, ownOnly: Boolean): List<Chunk> {
        // Ranked on the ids and embeddings alone; only the passages kept are read whole. Reading every passage's title and
        // body on each search (thousands of rows, a few MB of text) was a large part of this scan's time.
        val scored = db.query(
            """SELECT c.chunk_id, e.embedding
               FROM chunk_embeddings e
               JOIN chunks c ON c.chunk_id = e.chunk_id
               LEFT JOIN custom_collections cc ON cc.id = c.collection_id
               WHERE (c.collection_id IS NULL OR cc.active = 1)${if (ownOnly) OWN_ONLY else ""}$NOT_BOAR_C""",
        ) { it.string(0)!! to RagPure.cosine(queryVec, fromBlob(it.blob(1)!!)) }
        return keptPassages(scored, limit, minSimilarity)
    }

    private fun keptPassages(scored: List<Pair<String, Double>>, limit: Int, minSimilarity: Double): List<Chunk> {
        val kept = scored.sortedByDescending { it.second }.filter { it.second >= minSimilarity }.take(limit)
        if (kept.isEmpty()) return emptyList()
        val rows = db.query(
            "SELECT chunk_id, doc_id, title, body, collection_id FROM chunks WHERE chunk_id IN (${kept.joinToString(",") { "?" }})", kept.map { it.first },
        ) { it.string(0)!! to Chunk(it.string(0)!!, it.string(1)!!, it.string(2) ?: "", it.string(3) ?: "", collectionId = it.string(4)) }.toMap()
        // A part of the user's files says its collection, as a keyword hit does (OwnFiles, Compress.forAnswer, the eval's fileSources).
        return kept.mapNotNull { (id, sim) -> rows[id]?.copy(score = sim, similarity = sim, matchType = MatchType.SEMANTIC) }
    }

    /** Every passage's embedding (BOAR's own left out, as the search leaves them out), in the order the search reads them. */
    private class Vectors(val writes: Long, val dataVersion: Long, val ids: Array<String>, val collections: Array<String?>, val vecs: Array<FloatArray>)

    @Volatile private var held: Vectors? = null
    private val heldLock = Any()
    /** Bumped after every change to the passages through this object. */
    private val writes = java.util.concurrent.atomic.AtomicLong()
    /** How many times the embeddings were read into memory (tests: a change reads them again, a search alone doesn't). */
    @Volatile var vectorLoads = 0
        private set

    /** SQLite's count of changes made by other connections to the file (an evaluation runner's own connection, say). */
    private fun dataVersion(): Long = runCatching { db.query("PRAGMA data_version") { it.long(0) }.firstOrNull() ?: 0L }.getOrDefault(0L)

    private fun changed() { writes.incrementAndGet() }

    /** The embeddings in memory, read again after a change; null when there are too many to hold (the search reads the database). */
    private fun vectors(): Vectors? {
        val w = writes.get()
        val dv = dataVersion()
        held?.takeIf { it.writes == w && it.dataVersion == dv }?.let { return it }
        // A search that arrives while the warm-up reads them waits for the same read.
        synchronized(heldLock) {
            held?.takeIf { it.writes == w && it.dataVersion == dv }?.let { return it }
            val n = db.query("SELECT COUNT(*) FROM chunk_embeddings") { it.long(0) }.first()
            if (n > MAX_HELD_VECTORS) { held = null; return null }
            val ids = ArrayList<String>(n.toInt())
            val collections = ArrayList<String?>(n.toInt())
            val vecs = ArrayList<FloatArray>(n.toInt())
            // The same join as the search's, without its filters, in the same order (a scan of chunk_embeddings): equal
            // similarities keep the order they had.
            db.query(
                """SELECT c.chunk_id, c.collection_id, e.embedding
                   FROM chunk_embeddings e
                   JOIN chunks c ON c.chunk_id = e.chunk_id
                   WHERE 1$NOT_BOAR_C ORDER BY e.rowid""",
            ) { ids += it.string(0)!!; collections += it.string(1); vecs += fromBlob(it.blob(2)!!) }
            vectorLoads++
            // Tagged with the counts read before the read: a change during it reads them again on the next search.
            return Vectors(w, dv, ids.toTypedArray(), collections.toTypedArray(), vecs.toTypedArray()).also { held = it }
        }
    }

    /** Reads the embeddings into memory now (when the app opens), not on the first search; idempotent. */
    fun warmUp() { vectors() }

    /**
     * The documents of the switched-on collections, oldest collection first, with their file's name (the part's source)
     * and their part count, cards left out (OwnFiles).
     */
    fun ownFiles(active: Boolean = true): List<OwnFiles.File> = db.query(
        """SELECT c.doc_id, MIN(c.source) AS name, SUM(CASE WHEN c.chunk_id LIKE '%${OwnFiles.CARD_SUFFIX}' THEN 0 ELSE 1 END) AS parts
           FROM chunks c JOIN custom_collections cc ON cc.id = c.collection_id
           WHERE cc.active = ${if (active) 1 else 0}
           GROUP BY c.doc_id ORDER BY MIN(cc.created_at), c.doc_id""",
    ) { OwnFiles.File(it.string("doc_id")!!, it.string("name") ?: it.string("doc_id")!!, it.long("parts").toInt()) }

    /** The card made of a file when it was imported (OwnFiles.card), of the first of [docIds] that has one. */
    fun card(docIds: List<String>): String? = docIds.firstNotNullOfOrNull { id ->
        db.query("SELECT body FROM chunks WHERE chunk_id = ?", listOf(id + OwnFiles.CARD_SUFFIX)) { it.string("body") }.firstOrNull()
    }

    /** Each document's opening part ("<doc>-c0"), in [docIds]' order. */
    fun openingParts(docIds: List<String>): List<Chunk> {
        if (docIds.isEmpty()) return emptyList()
        val ids = docIds.map { "$it-c0" }
        val byId = db.query(
            "SELECT chunk_id, doc_id, title, body, source, collection_id FROM chunks WHERE chunk_id IN (${ids.joinToString(", ") { "?" }})", ids,
        ) { Chunk(it.string("chunk_id")!!, it.string("doc_id")!!, it.string("title") ?: "", it.string("body") ?: "", it.string("source"), it.string("collection_id")) }
            .associateBy { it.chunkId }
        return ids.mapNotNull(byId::get)
    }

    /** The stored embeddings of these passages, for those that have one (the passage rerank, PassageRerank). */
    fun embeddings(chunkIds: List<String>): Map<String, FloatArray> {
        val ids = chunkIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        return db.query("SELECT chunk_id, embedding FROM chunk_embeddings WHERE chunk_id IN (${ids.joinToString(",") { "?" }})", ids) {
            it.string(0)!! to fromBlob(it.blob(1)!!)
        }.toMap()
    }

    /** The parts of [docIds] (one file's documents), closest to [queryVec] first, with no similarity floor: the question named the file. */
    fun rankWithin(docIds: List<String>, queryVec: FloatArray, limit: Int): List<Chunk> = if (docIds.isEmpty()) emptyList() else db.query(
        """SELECT c.chunk_id, c.doc_id, c.title, c.body, c.source, c.collection_id, e.embedding
           FROM chunks c JOIN chunk_embeddings e ON e.chunk_id = c.chunk_id
           WHERE c.doc_id IN (${docIds.joinToString(", ") { "?" }}) AND c.chunk_id NOT LIKE '%${OwnFiles.CARD_SUFFIX}'""",
        docIds,
    ) {
        val sim = RagPure.cosine(queryVec, fromBlob(it.blob("embedding")!!))
        Chunk(it.string("chunk_id")!!, it.string("doc_id")!!, it.string("title") ?: "", it.string("body") ?: "", it.string("source"), it.string("collection_id"),
            score = sim, similarity = sim, matchType = MatchType.SEMANTIC)
    }.sortedByDescending { it.score }.take(limit)

    /**
     * BOAR's own passages (BoarPack) closest to the question, by meaning and by keyword, each with its similarity and its
     * source ("BOAR Guide", "BOAR FAQ, written by Amandita"). No floor here: BoarPack.rank applies its own.
     */
    fun boarSearch(query: String, queryVec: FloatArray, limit: Int): List<Chunk> {
        val semantic = db.query(
            """SELECT c.chunk_id, c.doc_id, c.title, c.body, c.source, e.embedding FROM chunks c
               JOIN chunk_embeddings e ON e.chunk_id = c.chunk_id WHERE c.collection_id IS NULL AND c.chunk_id GLOB '${BoarPack.PREFIX}*'""",
        ) {
            val sim = RagPure.cosine(queryVec, fromBlob(it.blob("embedding")!!))
            Chunk(it.string("chunk_id")!!, it.string("doc_id")!!, it.string("title") ?: "", it.string("body") ?: "", it.string("source"), null,
                score = sim, similarity = sim, matchType = MatchType.SEMANTIC)
        }
        val lexical = RagPure.buildLexicalQuery(query)?.let { lq ->
            db.query(
                """SELECT f.chunk_id FROM chunks_fts f JOIN chunks c ON c.chunk_id = f.chunk_id
                   WHERE chunks_fts MATCH ? AND c.collection_id IS NULL AND c.chunk_id GLOB '${BoarPack.PREFIX}*' LIMIT ?""",
                listOf(lq.match, limit * LEXICAL_CANDIDATE_MULTIPLIER),
            ) { it.string(0)!! }.toSet()
        }.orEmpty()
        // A keyword hit counts as a hybrid hit: the question names what the passage is about.
        return semantic.map { c -> if (c.chunkId in lexical) c.copy(matchType = MatchType.HYBRID) else c }
            .sortedByDescending { (it.similarity ?: 0.0) + if (it.matchType == MatchType.HYBRID) 0.05 else 0.0 }.take(limit)
    }

    /**
     * Makes BOAR's passages in the index exactly [passages]: removes the ones the app no longer ships (an older text),
     * embeds the missing ones. Returns how many it embedded.
     */
    suspend fun syncBoar(passages: List<BoarPack.Passage>, embed: suspend (String) -> FloatArray): Int {
        val want = passages.associateBy { it.id }
        val have = db.query("SELECT chunk_id FROM chunks WHERE collection_id IS NULL AND chunk_id GLOB '${BoarPack.PREFIX}*'") { it.string(0)!! }.toSet()
        (have - want.keys).takeIf { it.isNotEmpty() }?.let { deleteSeedChunks(it.toList()) }
        var n = 0
        for (p in passages) if (p.id !in have) {
            val v = embed("${p.title}\n${p.body}")
            if (v.isEmpty()) return n
            insertChunk(Chunk(p.id, p.id, p.title, p.body, source = p.source), v); n++
        }
        return n
    }

    companion object {
        /** BOAR's own passages stay out of everything but [boarSearch]: the search, the seed count, the Daily Quiz. */
        private const val NOT_BOAR = " AND chunk_id NOT GLOB 'boar-*'"
        private const val NOT_BOAR_C = " AND c.chunk_id NOT GLOB 'boar-*'"
        /** Extra BM25 candidates so the coverage gate has something to choose from. */
        const val LEXICAL_CANDIDATE_MULTIPLIER = 4
        /** Embeddings held in memory at most (384 floats each: 50 K is about 77 MB); a larger knowledge base is searched on disk. */
        const val MAX_HELD_VECTORS = 50_000L
        const val FILE = "SQLite/aoair_knowledge.db"
        /** Keeps a search to the user's own collections (the active ones, as the rest of the WHERE says). */
        private const val OWN_ONLY = " AND c.collection_id IS NOT NULL"

        fun toBlob(v: FloatArray): ByteArray = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { asFloatBuffer().put(v) }.array()
        fun fromBlob(b: ByteArray): FloatArray = FloatArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

        private val SCHEMA = """
            PRAGMA journal_mode = WAL;
            CREATE VIRTUAL TABLE IF NOT EXISTS chunks_fts USING fts5(chunk_id UNINDEXED, doc_id UNINDEXED, title, body);
            CREATE TABLE IF NOT EXISTS chunks (chunk_id TEXT PRIMARY KEY, doc_id TEXT NOT NULL, title TEXT, body TEXT NOT NULL, source TEXT);
            CREATE TABLE IF NOT EXISTS chunk_embeddings (chunk_id TEXT PRIMARY KEY REFERENCES chunks(chunk_id), embedding BLOB NOT NULL, dim INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS chat_sessions (id TEXT PRIMARY KEY, title TEXT NOT NULL, summary TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS chat_messages (id TEXT PRIMARY KEY, session_id TEXT NOT NULL REFERENCES chat_sessions(id), role TEXT NOT NULL, text TEXT NOT NULL, created_at INTEGER NOT NULL);
            CREATE INDEX IF NOT EXISTS idx_chat_messages_session ON chat_messages(session_id, created_at);
            CREATE TABLE IF NOT EXISTS answer_feedback (message_id TEXT PRIMARY KEY REFERENCES chat_messages(id), rating TEXT NOT NULL, created_at INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS execution_telemetry (
              id TEXT PRIMARY KEY, created_at INTEGER NOT NULL, model_id TEXT, task_type TEXT,
              adaptive_routing_used INTEGER NOT NULL DEFAULT 0, reason_codes TEXT, retrieval_used INTEGER, model_switches INTEGER,
              cross_message_model_switch INTEGER, model_residency TEXT, model_load_ms REAL, ttft_ms REAL, generation_latency_ms REAL,
              total_latency_ms REAL, tokens_generated INTEGER, tok_per_sec REAL, peak_rss_bytes INTEGER, outcome TEXT, error_message TEXT);
            CREATE INDEX IF NOT EXISTS idx_execution_telemetry_created ON execution_telemetry(created_at DESC);
            CREATE TABLE IF NOT EXISTS custom_collections (
              id TEXT PRIMARY KEY, name TEXT NOT NULL, source_filename TEXT, doc_count INTEGER NOT NULL DEFAULT 0,
              chunk_count INTEGER NOT NULL DEFAULT 0, size_bytes INTEGER NOT NULL DEFAULT 0, active INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL);
        """.trimIndent()
    }
}
