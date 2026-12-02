package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite

/** The bench's meaning-only brute force (embedding test, t9 0436 item 5): every chunk's int8 vector, the top 4. */
class MeaningScanTest {
    private fun pack(id: String, rows: List<Triple<String, String, ByteArray>>): OpenPack.Format1 {
        val db = JdbcSqlite(":memory:")
        db.exec("CREATE TABLE chunks (id INTEGER PRIMARY KEY, title TEXT, body TEXT, vec BLOB, source TEXT)")
        rows.forEach { (title, body, vec) -> db.execute("INSERT INTO chunks (title, body, vec, source) VALUES (?, ?, ?, ?)", listOf(title, body, vec, "Wikipedia — $title")) }
        return OpenPack.Format1(id, db)
    }

    private fun v(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    @Test fun `the four closest chunks across packs, best first, whatever their words`() {
        val a = pack("a", listOf(
            Triple("East", "no shared words at all", v(127, 0, 0)),
            Triple("North-east", "x", v(90, 90, 0)),
            Triple("West", "y", v(-127, 0, 0)),
        ))
        val b = pack("b", listOf(
            Triple("East by north", "z", v(120, 20, 0)),
            Triple("Up", "w", v(0, 0, 127)),
            Triple("Mostly east", "q", v(100, 0, 40)),
        ))
        val top = MeaningScan.top(listOf(a, b), floatArrayOf(1f, 0f, 0f))
        assertEquals(listOf("East", "East by north", "Mostly east", "North-east"), top.map { it.title })
        assertEquals(1.0, top[0].similarity!!, 1e-9)
        assertTrue(top.zipWithNext().all { (x, y) -> x.score >= y.score })
        assertEquals("pack:a:1", top[0].chunkId)
        assertEquals("pack:b:1", top[1].chunkId)
        assertEquals("no shared words at all", top[0].body)
        assertEquals("Wikipedia — East", top[0].source)
        assertTrue(top.all { it.matchType == MatchType.SEMANTIC })
        assertEquals(6L, MeaningScan.chunkCount(listOf(a, b)))
    }

    @Test fun `no vector or no pack gives nothing, k limits the list`() {
        val a = pack("a", listOf(Triple("East", "x", v(127, 0, 0)), Triple("West", "y", v(-127, 0, 0))))
        assertEquals(emptyList<Chunk>(), MeaningScan.top(listOf(a), FloatArray(0)))
        assertEquals(emptyList<Chunk>(), MeaningScan.top(emptyList(), floatArrayOf(1f, 0f, 0f)))
        assertEquals(listOf("East"), MeaningScan.top(listOf(a), floatArrayOf(1f, 0f, 0f), k = 1).map { it.title })
        // A vector of another size (a pack built with another model) is skipped, not compared.
        val other = pack("o", listOf(Triple("Wrong size", "x", v(127, 0))))
        assertEquals(listOf("East", "West"), MeaningScan.top(listOf(a, other), floatArrayOf(1f, 0f, 0f)).map { it.title })
    }
}
