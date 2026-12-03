package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A comparison gets both sides (adam, X6, Dec 3): "Brasil e Rússia comparados: população, área e economia" read only
 * Russia, both quotes from it. The Portuguese names pass dropped "Brasil" (a short word opening the question isn't
 * "specific"), and compression cut the Brazil article, whose English sentences share no word with the question.
 */
class ComparisonTest {
    private val lexicon get() = RagTextGoldenTest.lexicon

    @Test fun `finds both sides of English comparisons`() {
        assertEquals("Privacy Pools" to "Tornado Cash", Comparison.sides("What is the difference between Privacy Pools and Tornado Cash?"))
        assertEquals("Brazil" to "Russia", Comparison.sides("Does Brazil have more people than Russia?"))
        assertEquals("Brazil" to "Russia", Comparison.sides("Compare Brazil and Russia: population, area and economy"))
        assertEquals("polar bear" to "grizzly bear", Comparison.sides("Is a polar bear bigger than a grizzly bear?"))
        assertEquals("Canada" to "China", Comparison.sides("Which is bigger, Canada or China?"))
        assertEquals("Bitcoin" to "Ethereum", Comparison.sides("Bitcoin vs Ethereum"))
    }

    @Test fun `finds both sides of Portuguese comparisons`() {
        assertEquals("Brasil" to "Rússia", Comparison.sides("Brasil e Rússia comparados: população, área e economia"))
        assertEquals("Brasil" to "Rússia", Comparison.sides("Compare o Brasil e a Rússia"))
        assertEquals("leão" to "tigre", Comparison.sides("Qual a diferença entre o leão e o tigre?"))
        assertEquals("Canadá" to "China", Comparison.sides("Qual é maior, Canadá ou China?"))
        assertEquals("Brasil" to "Rússia", Comparison.sides("O Brasil tem mais habitantes que a Rússia?"))
        assertEquals("Japão" to "Alemanha", Comparison.sides("Japão vs Alemanha"))
    }

    @Test fun `leaves other questions alone`() {
        assertNull(Comparison.sides("Which countries are bigger than India by area?"))
        assertNull(Comparison.sides("How far is it to walk from Paris to Rome and back?"))
        assertNull(Comparison.sides("O que é a fotossíntese?"))
        assertNull(Comparison.sides("Quais países são maiores que a Índia?"))
        assertNull(Comparison.sides("Compare"))
    }

    @Test fun `each Portuguese side gets its English name, the short opening word too`() {
        assertEquals(listOf("Brazil", "Russia"), Comparison.englishSideNames("Brasil e Rússia comparados: população, área e economia", lexicon))
        assertEquals(listOf("Lion", "Tiger"), Comparison.englishSideNames("Qual a diferença entre o leão e o tigre?", lexicon))
        assertEquals(emptyList<String>(), Comparison.englishSideNames("O que é a fotossíntese?", lexicon))
    }

    private fun chunk(id: String, title: String, body: String) = Chunk(id, "doc:$title", title, body)

    @Test fun `compression keeps both sides of a comparison, the one sharing no word with the question too`() {
        val q = "Brasil e Rússia comparados: população, área e economia"
        val found = listOf(
            chunk("r1", "Russia", "Russia is the largest country in the world by area. Its population is about 146 million. The economy of Russia is a mixed economy."),
            chunk("b1", "Brazil", "Brazil is the largest country in South America. It is the fifth-largest country by area and the seventh-largest by population."),
            chunk("r2", "Russia", "Russia has a high-income economy. Its area is 17 million square kilometres."),
        )
        val kept = Compress.forAnswer(q, found, "compare").chunks.map { it.title }
        assertTrue("both sides kept: $kept", "Brazil" in kept && "Russia" in kept)
    }

    @Test fun `compression of other questions is unchanged`() {
        val q = "Qual a população da Rússia?"
        val found = listOf(
            chunk("r1", "Russia", "Russia has a population of about 146 million."),
            chunk("b1", "Brazil", "Brazil is the largest country in South America."),
        )
        assertEquals(Compress.compress(q, found, tokenBudget = Compress.FAST_LOOKUP_TOKENS), Compress.forAnswer(q, found, "lookup"))
    }
}
