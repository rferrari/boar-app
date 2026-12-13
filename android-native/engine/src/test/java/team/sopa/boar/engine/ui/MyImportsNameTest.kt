package team.sopa.boar.engine.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.answer.PersonalFiles
import team.sopa.boar.engine.rag.BoarPack
import java.io.File

/**
 * adam, Dec 12: the files style is "My imports" ("Minhas importações"), never "files" in its name. The id stays
 * "personal" (stored settings, evaluation rows); every name a user sees changes, the line BOAR says when nothing is found too.
 */
class MyImportsNameTest {
    private val main = "../app/src/main"
    private fun read(path: String) = File("$main/$path").readText()
    private val old = listOf("Local Files", "Arquivos locais", "Personal Files", "Arquivos pessoais")

    @Test fun `no screen, guide or FAQ says the old names`() {
        for (path in listOf("res/values/strings.xml", "res/values-pt/strings.xml", "res/values/strings_native.xml", "res/values-pt/strings_native.xml",
            "assets/boar-guide/en.md", "assets/boar-guide/pt.md", "assets/boar-faq/faq.json", "assets/boar-data/personalities.json")) {
            val text = read(path)
            for (o in old) assertFalse("$path still says $o", text.contains(o, ignoreCase = true))
        }
        assertFalse(File("../../docs/USING.md").readText().contains("Local Files"))
    }

    @Test fun `the style is My imports, its note says only what you imported`() {
        assertTrue(read("res/values/strings.xml").contains("name=\"personalities_personal_label\" formatted=\"false\">My imports<"))
        assertTrue(read("res/values-pt/strings.xml").contains("name=\"personalities_personal_label\" formatted=\"false\">Minhas importações<"))
        assertTrue(read("res/values/strings.xml").contains("Answers only from what you imported"))
        assertTrue(read("res/values-pt/strings.xml").contains("Responde só com o que você importou"))
        val styles = read("assets/boar-data/personalities.json")
        assertTrue(styles.contains("\"id\": \"personal\",\n      \"label\": \"My imports\","))
    }

    @Test fun `the not-found line is one sentence, the same in the prompt, the hedge check and the screen`() {
        assertEquals("I couldn't find this in your imports.", PersonalFiles.NOT_FOUND)
        assertEquals("Não encontrei isso nas suas importações.", PersonalFiles.NOT_FOUND_PT)
        assertTrue(read("res/values/strings_native.xml").contains("name=\"native_personal_notFound\" formatted=\"false\">I couldn\\'t find this in your imports.<"))
        assertTrue(read("res/values-pt/strings_native.xml").contains("name=\"native_personal_notFound\" formatted=\"false\">Não encontrei isso nas suas importações.<"))
    }

    @Test fun `a question about My imports is a question about BOAR`() {
        for (q in listOf("What is My imports?", "Como funciona Minhas importações?")) assertTrue(q, BoarPack.aboutBoar(q))
    }
}
