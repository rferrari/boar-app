package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Search arm S1 on the phone (MoreOfArticle): after D's compressed sources, whole passages of the top 3 articles until
 * the sources reach the budget, each article's lead first, then its passages closest to the question, article by
 * article in turn. Same rules as the desktop runner's SearchArms.s1Context.
 */
class MoreOfArticleTest {
    /** A passage that costs exactly [tokens] (title "A" plus a newline plus the body, 4 characters a token). */
    private fun p(article: Int, order: Long, sim: Double, tokens: Int = 10) = MoreOfArticle.Passage(
        Chunk("c$article-$order", "d$article", "A", "x".repeat(tokens * 4 - 2)), order, sim,
    )

    /** D's compressed sources: one passage of [tokens]. */
    private fun base(tokens: Int) = Compress.Result(listOf(Chunk("d", "dD", "D", "y".repeat(tokens * 4 - 2))), listOf(0), tokens, tokens)

    private fun MoreOfArticle.Filled.added() = result.chunks.drop(1).map { it.chunkId }

    @Test fun `each article's lead first, then by similarity, one article at a time in turn`() {
        val a0 = listOf(p(0, 0, 0.1), p(0, 1, 0.9), p(0, 2, 0.5))
        val a1 = listOf(p(1, 0, 0.2), p(1, 1, 0.3), p(1, 2, 0.8))
        val a2 = listOf(p(2, 0, 0.0), p(2, 1, 0.7))
        // 100 used by D's sources; room for 5 passages of 10: round one takes the 3 leads, round two a0's and a1's best.
        val out = MoreOfArticle.fill(base(100), emptySet(), listOf(a0, a1, a2), 150)
        assertEquals(listOf("c0-0", "c0-1", "c1-0", "c1-2", "c2-0"), out.added())
        assertEquals(150, out.result.tokensAfter)
        assertEquals(listOf(2, 2, 1), out.addedPerArticle)
        assertEquals(3, out.leadsAdded)
    }

    @Test fun `a passage marked as the lead goes first, not the article's first passage (a Key facts box)`() {
        // A Wikipedia article that opens with its infobox: chunk 0 is "Key facts", chunk 1 the prose lead the pack marks.
        val facts = p(0, 0, 0.9)
        val prose = MoreOfArticle.Passage(Chunk("c0-1", "d0", "A", "x".repeat(38)), 1, 0.1, lead = true)
        val out = MoreOfArticle.fill(base(100), emptySet(), listOf(listOf(facts, prose)), 110)
        assertEquals(listOf("c0-1"), out.added())
        assertEquals(1, out.leadsAdded)
    }

    @Test fun `a passage that doesn't fit is skipped, a smaller one after it still goes in, never over the budget`() {
        val a0 = listOf(p(0, 0, 0.1, tokens = 30), p(0, 1, 0.9, tokens = 5))
        val out = MoreOfArticle.fill(base(80), emptySet(), listOf(a0), 100)
        assertEquals(listOf("c0-1"), out.added())
        assertEquals(85, out.result.tokensAfter)
        assertEquals(0, out.leadsAdded)
    }

    @Test fun `passages D already sends are not added again, and a lead D sent counts as already in`() {
        val a0 = listOf(p(0, 0, 0.1), p(0, 1, 0.9))
        val out = MoreOfArticle.fill(base(10), setOf("c0-0"), listOf(a0), 1000)
        assertEquals(listOf("c0-1"), out.added())
        assertEquals(1, out.leadsAlreadyInD)
    }

    @Test fun `sources already over the budget get nothing more`() {
        val out = MoreOfArticle.fill(base(1200), emptySet(), listOf(listOf(p(0, 0, 0.5))), 1000)
        assertTrue(out.added().isEmpty())
        assertEquals(1200, out.result.tokensAfter)
        assertEquals(0, out.addedPerArticle.sum())
    }

    @Test fun `the top 3 articles are the first 3 different documents in the order search found them`() {
        val found = listOf("d1", "d1", "d2", "d3", "d2", "d4").mapIndexed { i, d -> Chunk("f$i", d, d, "b") }
        assertEquals(listOf("f0", "f2", "f3"), MoreOfArticle.topArticles(found).map { it.chunkId })
    }
}
