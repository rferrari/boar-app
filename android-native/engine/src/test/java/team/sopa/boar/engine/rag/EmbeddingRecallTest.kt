package team.sopa.boar.engine.rag

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import java.io.File
import java.nio.file.Files

/**
 * The embedding test (t9 0436, computer side): recall at 4 of the 40 EN and 40 PT questions in
 * resources/embedding-test/questions.v1.json, for each model's build of the same small pack.
 *
 * Inputs live outside git, in BOAR_EMBED_TEST_DIR (default: the repo's build/embedding-test): packs/et-l4-<model>.sqlite
 * and vectors/<model>.jsonl ({"text", "vec"}: every text the retrieval embeds, made with the app's llama.cpp). Without
 * them the test is skipped, so CI never runs it. A text without a vector is written to missing-<model>.txt and the
 * test stops; embed those and run again.
 *
 * Modes, per model and question language:
 *  - app: today's search, Retriever.retrieve(q, 4) exactly as the app calls it (keyword candidates first, the
 *    English-names search for Portuguese), with the pack as the only library (an empty knowledge base: the built-in
 *    one is embedded with bge-small and would be rebuilt for another model).
 *  - app-nofloor: the same with the similarity floors at 0 (diagnostic: the floors 0.55/0.7 were set for bge-small).
 *  - meaning: brute force, the question's vector against every chunk of the pack, the 4 best chunks.
 *  - candidates: whether the right article is among the pack's keyword candidates at all (the 400 FTS rows).
 */
class EmbeddingRecallTest {
    private val root = File(System.getenv("BOAR_EMBED_TEST_DIR") ?: "../../build/embedding-test")
    private val models = (System.getenv("BOAR_EMBED_TEST_MODELS") ?: "bge,granite").split(",")

    private data class Q(val id: String, val title: String, val en: String, val pt: String)

    private fun questions(): List<Q> =
        Json.parseToJsonElement(File("src/test/resources/embedding-test/questions.v1.json").readText()).jsonObject["questions"]!!.jsonArray.map {
            val o = it.jsonObject
            Q(o["id"]!!.jsonPrimitive.content, o["title"]!!.jsonPrimitive.content, o["en"]!!.jsonPrimitive.content, o["pt"]!!.jsonPrimitive.content)
        }

    private fun vectors(model: String): Map<String, FloatArray> {
        val f = File(root, "vectors/$model.jsonl")
        if (!f.isFile) return emptyMap()
        return f.readLines().filter { it.isNotBlank() }.associate { line ->
            val o = Json.parseToJsonElement(line).jsonObject
            o["text"]!!.jsonPrimitive.content to o["vec"]!!.jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
        }
    }

    @Test fun `recall at 4 per model, language and mode`() {
        val packFiles = models.associateWith { File(root, "packs/et-l4-$it.sqlite") }
        assumeTrue("embedding-test inputs not built (see the class doc)", packFiles.values.all { it.isFile })
        val qs = questions()
        val lexicon = RagTextGoldenTest.lexicon
        val out = File(root, "results").apply { mkdirs() }
        val summary = StringBuilder()
        for (model in models) {
            val vecs = vectors(model)
            val missing = LinkedHashSet<String>()
            // A missing text gets a zero vector as wide as this model's (384 for bge and granite r2).
            val dims = vecs.values.firstOrNull()?.size ?: 384
            fun embed(t: String): FloatArray = vecs[t] ?: run { missing += t; FloatArray(dims) }
            val tmp = Files.createTempDirectory("boar-embed-test").toFile()
            val kbDb = JdbcSqlite(File(tmp, "kb.sqlite").path)
            val kb = KnowledgeBase(kbDb)
            val pack = JdbcSqlite(packFiles[model]!!.path)
            val rows: JsonArray
            try {
            val meta = pack.query("SELECT key, value FROM meta") { it.string(0)!! to (it.string(1) ?: "") }.toMap()
            check(Packs.packFormat(meta, meta["embeddingModelSha256"]!!) == 1)
            val packs = listOf(OpenPack.Format1("et-l4-$model", pack))
            val r = Retriever(kb, { packs }, ::embed, { lexicon })
            data class Row(val id: Long, val title: String, val vec: ByteArray)
            val all = pack.query("SELECT id, title, vec FROM chunks") { Row(it.long(0), it.string(1)!!, it.blob(2)!!) }
            val noFloor = RetrievalParams.DEFAULT.copy(minSemanticSimilarity = 0.0, answerMinSimilarity = 0.0)

            rows = JsonArray(qs.flatMap { q ->
                listOf("en" to q.en, "pt" to q.pt).map { (lang, text) ->
                    val v = embed(text)
                    val app = r.retrieve(text, RagPure.ANSWER_CONTEXT_CHUNKS, v).map { it.title }
                    val appNoFloor = r.retrieve(text, RagPure.ANSWER_CONTEXT_CHUNKS, v, params = noFloor).map { it.title }
                    val meaning = all.map { it.title to RagPure.cosineInt8(v, it.vec) }.sortedByDescending { it.second }.take(4)
                    val lq = RagPure.buildLexicalQuery(text)
                    val cand = if (lq == null) emptyList() else pack.query(
                        "SELECT c.title FROM chunks_fts f JOIN chunks c ON c.id = f.rowid WHERE chunks_fts MATCH ? ORDER BY bm25(chunks_fts) LIMIT ?",
                        listOf(lq.match, Packs.PACK_CANDIDATES),
                    ) { it.string(0)!! }
                    JsonObject(mapOf(
                        "id" to JsonPrimitive(q.id), "lang" to JsonPrimitive(lang), "title" to JsonPrimitive(q.title),
                        "app" to JsonArray(app.map(::JsonPrimitive)), "appHit" to JsonPrimitive(q.title in app),
                        "appNoFloor" to JsonArray(appNoFloor.map(::JsonPrimitive)), "appNoFloorHit" to JsonPrimitive(q.title in appNoFloor),
                        "meaning" to JsonArray(meaning.map { JsonPrimitive("${it.first} (${"%.3f".format(it.second)})") }),
                        "meaningHit" to JsonPrimitive(meaning.any { it.first == q.title }),
                        "candidates" to JsonPrimitive(cand.size), "inCandidates" to JsonPrimitive(q.title in cand),
                    ))
                }
            })
            } finally {
                // Both connections closed and the temp folder gone, whether scoring passed or threw (CodeRabbit).
                runCatching { pack.close() }
                runCatching { kbDb.close() }
                tmp.deleteRecursively()
                if (missing.isNotEmpty()) File(root, "missing-$model.txt").writeText(missing.joinToString("\n") + "\n")
            }
            if (missing.isNotEmpty()) {
                error("$model: ${missing.size} texts have no vector; written to ${File(root, "missing-$model.txt")}")
            }
            File(out, "$model.json").writeText(rows.toString())
            for (lang in listOf("en", "pt")) {
                val mine = rows.map { it.jsonObject }.filter { it["lang"]!!.jsonPrimitive.content == lang }
                fun n(k: String) = mine.count { it[k]!!.jsonPrimitive.content == "true" }
                summary.append("$model $lang app=${n("appHit")} appNoFloor=${n("appNoFloorHit")} meaning=${n("meaningHit")} inCandidates=${n("inCandidates")} of ${mine.size}\n")
            }
        }
        File(out, "summary.txt").writeText(summary.toString())
        println(summary)
    }
}
