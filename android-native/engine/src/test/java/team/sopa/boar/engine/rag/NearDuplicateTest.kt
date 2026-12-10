package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BOAR-159: on the F3 the near-duplicate check was 1.1 s of a 2 s search with the 1M pack, because every candidate
 * rebuilt every kept passage's 5-grams. A search now builds each text's once ([WikiPackText.shingles]) and compares the
 * sets: the same answer as comparing the texts.
 */
class NearDuplicateTest {
    private val texts = listOf(
        "Rio de Janeiro é a capital do estado do Rio de Janeiro, no Brasil, e a segunda maior cidade do país.",
        "Rio de Janeiro é a capital do estado do Rio de Janeiro, no Brasil, e uma das cidades mais visitadas.",
        "O Rio de Janeiro é a capital do estado do Rio de Janeiro, no Brasil, e a segunda maior cidade do país.",
        "Santos Dumont was a Brazilian inventor and aviation pioneer, one of the very few people to fly.",
        "Santos Dumont was a Brazilian inventor and aviation pioneer.",
        "curto demais",
        "",
    )

    @Test fun `comparing 5-gram sets gives the same answer as comparing the texts`() {
        var dup = 0
        for (a in texts) for (b in texts) for (t in listOf(0.3, 0.5, 0.8)) {
            val byText = WikiPackText.nearDuplicate(a, b, t)
            assertEquals("'$a' vs '$b' at $t", byText, WikiPackText.nearDuplicate(WikiPackText.shingles(a), WikiPackText.shingles(b), t))
            if (byText) dup++
        }
        assertTrue("some pairs are near duplicates", dup > texts.size)
    }

    @Test fun `a text's 5-grams are its lowercased runs of five words`() {
        assertEquals(setOf("um dois três quatro cinco", "dois três quatro cinco seis"), WikiPackText.shingles("Um dois, três quatro CINCO seis."))
    }
}
