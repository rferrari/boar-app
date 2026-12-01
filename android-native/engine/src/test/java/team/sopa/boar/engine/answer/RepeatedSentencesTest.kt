package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Test

/** adam, 1 Dec ("dedupe go"): the 1.7B's details copy its short answer word for word (Kenya, Greenland in check7). */
class RepeatedSentencesTest {
    private val intro = "Kenya is located in East Africa, with its capital in Nairobi. The official languages are Swahili and English, and the country gained independence in 1963. [1]"

    @Test fun `details that open by copying the short answer keep only what is new`() {
        val details = "Kenya is located in East Africa, with its capital in Nairobi. The official languages are Swahili and English, and the country gained independence in 1963. [1] The capital, Nairobi, was founded in 1898 as a rail depot. [4]"
        assertEquals("The capital, Nairobi, was founded in 1898 as a rail depot. [4]", RepeatedSentences.drop(intro, details))
    }

    @Test fun `a sentence that only shares words with the short answer stays`() {
        val details = "Nairobi became the capital in 1907, replacing Mombasa. [4] Swahili is a Bantu language native to East Africa. [2]"
        assertEquals(details, RepeatedSentences.drop(intro, details))
    }

    @Test fun `details that are all repeated come back empty, and no intro changes nothing`() {
        assertEquals("", RepeatedSentences.drop(intro, intro))
        assertEquals("Anything. [1]", RepeatedSentences.drop("", "Anything. [1]"))
    }

    // The mosquito answer in check7 (v2.1 + dedupe): one details sentence merges the short answer's two, in other words.
    @Test fun `a details sentence that says the short answer again in other words is dropped too`() {
        val intro = "Mosquitoes spread several diseases, including malaria, dengue fever, yellow fever, chikungunya, and Japanese encephalitis, through bites or feces. They do not transmit HIV, as HIV is not spread by mosquitoes. [1]"
        val details = "Mosquitoes spread diseases such as malaria, dengue fever, yellow fever, chikungunya, and Japanese encephalitis, transmitted through bites or feces, and do not transmit HIV. [1] Additionally, mosquitoes are vectors for Trypanosoma species causing African trypanosomiasis. [1]"
        assertEquals("Additionally, mosquitoes are vectors for Trypanosoma species causing African trypanosomiasis. [1]", RepeatedSentences.drop(intro, details))
    }
}
