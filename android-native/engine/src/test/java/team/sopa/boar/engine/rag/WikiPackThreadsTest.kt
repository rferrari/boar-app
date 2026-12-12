package team.sopa.boar.engine.rag

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One open pack searched from several threads at once gives every thread what a lone search gives: the chat, the
 * startup warm-up and the eval runner share the app's open packs (the F3's heap, Dec 11), and a pack's caches and its
 * tokenizing table are one per pack.
 */
class WikiPackThreadsTest {
    private val dir = File("src/test/resources/golden/packs")

    companion object {
        private val tmp = Files.createTempDirectory("boar-thread-packs").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
    }

    private fun open(name: String, copy: String): WikiPack {
        val f = File(tmp, "$copy.sqlite")
        File(dir, "$name.sqlite").copyTo(f, overwrite = true)
        return WikiPack.open(JdbcSqlite(f.path), jvmZstd)
    }

    private fun answer(p: WikiPack, q: String): String {
        p.forgetQueries()
        val r = p.searchDetailed(q)
        return r.stems.joinToString(",") { it.stem } + " | " + r.hits.joinToString(" / ") { "${it.chunkId}:${it.score}" } +
            " | " + p.unknownTerms(q).joinToString(",")
    }

    @Test fun `eight threads searching one pack get what one search gets`() {
        val cases = Json.parseToJsonElement(File(dir, "packs.json").readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
        val byPack = cases.groupBy({ it["pack"]!!.jsonPrimitive.content }, { it["query"]!!.jsonPrimitive.content })
        val (name, queries) = byPack.maxByOrNull { it.value.distinct().size }!!.let { it.key to it.value.distinct() }
        assertTrue(queries.size >= 3)
        val alone = open(name, "alone").let { p -> queries.associateWith { answer(p, it) } }
        val shared = open(name, "shared")
        val pool = Executors.newFixedThreadPool(8)
        try {
            val jobs = (0 until 8).map { t ->
                pool.submit(Callable { (0 until 25).flatMap { r -> queries.indices.map { i -> queries[(i + t + r) % queries.size] } }.map { it to runCatching { answer(shared, it) } } })
            }
            for (job in jobs) for ((q, got) in job.get(120, TimeUnit.SECONDS)) {
                assertEquals(q, alone[q], got.getOrElse { "failed: $it" })
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
