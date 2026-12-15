package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pack descriptions v2 (adam, Dec 7): no title or article count repeated, no ":" and no "(…)", short enough to show
 * mostly whole. Checked in the English and Portuguese strings and the catalog.
 */
class PackDescriptionsTest {
    private val pattern = Regex("""<string name="packs_([a-z0-9_]+__r2)_description" formatted="false">(.*?)</string>""")

    private fun descriptions(folder: String): Map<String, String> {
        val src = File("../app/src/main/res/$folder/strings.xml").readText()
        return pattern.findAll(src).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }
    }

    private fun checkRules(where: String, id: String, text: String) {
        assertTrue("$where $id has a colon - $text", !text.contains(':'))
        assertTrue("$where $id has a bracket - $text", !text.contains('(') && !text.contains(')'))
        assertTrue("$where $id is over 150 characters - $text", text.length <= 150)
        assertTrue("$where $id repeats an article count - $text", !Regex("""\d[\d.,]*\s*(Vital )?(articles|artigos|Artigos)""").containsMatchIn(text))
    }

    @Test
    fun `every pack has a v2 description in English and Portuguese`() {
        for (folder in listOf("values", "values-pt")) {
            val all = descriptions(folder)
            // 29 since the Wikipedia tiers added 500k and 2M (adam, Dec 12).
            assertEquals(folder, 29, all.size)
            all.forEach { (id, text) -> checkRules(folder, id, text) }
        }
    }

    @Test
    fun `the catalog's pack descriptions follow the same rules`() {
        val src = File("../app/src/main/assets/boar-data/catalog.json").readText()
        val found = Regex(""""id": "([a-z0-9-]+-r2)",.*?"description": "((?:[^"\\]|\\.)*)"""", RegexOption.DOT_MATCHES_ALL).findAll(src).toList()
        assertEquals(29, found.size)
        found.forEach { checkRules("catalog", it.groupValues[1], it.groupValues[2]) }
    }

    @Test
    fun `the safety notes stay`() {
        val en = descriptions("values")
        val pt = descriptions("values-pt")
        assertTrue(en.getValue("law__lusophone__pt__topic__r2").contains("Not legal advice"))
        assertTrue(pt.getValue("law__lusophone__pt__topic__r2").contains("Não é aconselhamento jurídico"))
        assertTrue(en.getValue("mixed__survival__en__topic__r2").contains("call for help first"))
        assertTrue(pt.getValue("mixed__survival__en__topic__r2").contains("peça socorro primeiro"))
    }
}
