package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberFactsTest {
    @Test
    fun `figures are years, counts, units and percentages, not a lone digit`() {
        assertTrue(NumberFacts.hasFigure("Its height was measured in 2020 as 8,848.86 m."))
        assertTrue(NumberFacts.hasFigure("adult males weighing 300 – 800 kg"))
        assertTrue(NumberFacts.hasFigure("Land use, arable land 6% of the total"))
        assertTrue(NumberFacts.hasFigure("with over 214 million people"))
        assertFalse(NumberFacts.hasFigure("It has 3 kinds of leaves."))
        assertFalse(NumberFacts.hasFigure("The polar bear is white."))
    }

    @Test
    fun `a Factbook field run is cut into its fields`() {
        val run = "Location - Eastern South America, bordering the Atlantic Ocean Geographic coordinates: 10 00 S, 55 00 W " +
            "Map references: South America Area — total: 8,515,770 sq km Area — land: 8,358,140 sq km Area — water: 157,630 sq km " +
            "Area - comparative: slightly smaller than the US Land boundaries — total: 16,145 km"
        val parts = NumberFacts.splitFields(run)
        assertTrue(parts.toString(), parts.contains("Area — total: 8,515,770 sq km"))
        assertTrue(parts.toString(), parts.contains("Land boundaries — total: 16,145 km"))
        assertEquals(listOf("A short sentence with 1990 in it."), NumberFacts.splitFields("A short sentence with 1990 in it."))
    }

    @Test
    fun `the question's measure picks its hints`() {
        assertEquals(listOf("height"), NumberFacts.hintNames("How tall is Mount Everest?"))
        assertTrue("population" in NumberFacts.hintNames("What is the population of Brazil?"))
        assertTrue("date" in NumberFacts.hintNames("When was the Eiffel Tower built?"))
        assertEquals(emptyList<String>(), NumberFacts.hintNames("Explain Mozi's views on universal love."))
        assertTrue("population" in NumberFacts.hintNames("Does Brazil have more people than Russia?"))
        assertEquals(listOf("population"), NumberFacts.hintNames("Which is more densely populated, Japan or Germany, and by how much?"))
        val height = NumberFacts.hints("How tall is Mount Everest?")
        assertTrue(height.any { it.containsMatchIn("measured as 8,848.86 m") })
    }

    @Test
    fun `an infobox passage and table rows are fact lists, prose is not`() {
        assertTrue(NumberFacts.isFactList("name: Lake Baikal\nlocation: Siberia, Russia\nlength: 636 km (395 mi)\nmax depth: 1642 m (5,387 ft)"))
        assertTrue(NumberFacts.isFactList("Year: 1961; Event: built\nYear: 1989; Event: opened\nYear: 1990; Event: demolished"))
        assertFalse(NumberFacts.isFactList("Lake Baikal is a rift lake in Siberia.\nIt is 1642 m deep.\nIt holds 23% of fresh surface water."))
        assertFalse(NumberFacts.isFactList("capital: Tokyo\nlargest city: capital"))
    }

    @Test
    fun `figures compare without commas and a wide scan leaves dates and counts out`() {
        assertEquals(listOf("1642", "5387"), NumberFacts.figures("max depth: 1642 m (5,387 ft), 3 parts"))
        assertEquals(1, NumberFacts.hints("When was it built and how tall is it?", wide = true).size)
        assertEquals(3, NumberFacts.hints("When was it built and how tall is it, and how many floors?").size)
    }
}
