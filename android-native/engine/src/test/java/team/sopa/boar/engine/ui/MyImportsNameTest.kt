package team.sopa.boar.engine.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.answer.PersonalFiles
import team.sopa.boar.engine.rag.BoarPack
import java.io.File

/**
 * adam, Dec 12: the user's files are "My imports" ("Minhas importações") everywhere a user sees them, the line BOAR says
 * when nothing is found too. The answer style of that name went with BOAR-262: every style reads the imports.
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

    @Test fun `My imports is no longer a style, and old answers still say it on their receipt`() {
        assertFalse(read("assets/boar-data/personalities.json").contains("\"personal\""))
        for (path in listOf("java/team/sopa/boar/ui/setup/SetupGuide.kt", "java/team/sopa/boar/MainActivity.kt")) assertFalse(path, Regex("focus[^\\n]*\"personal\"").replace(read(path), "").contains("\"personal\""))
        assertTrue(read("res/values/strings_native.xml").contains("name=\"native_receipt_style_personal\" formatted=\"false\">My imports<"))
        assertTrue(read("res/values-pt/strings_native.xml").contains("name=\"native_receipt_style_personal\" formatted=\"false\">Minhas importações<"))
        for (g in listOf("en", "pt")) assertFalse(g, Regex("(?m)^- (My imports|Minhas importações):").containsMatchIn(read("assets/boar-guide/$g.md")))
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

    @Test fun `no text in the app sends the user to the retired style`() {
        for (v in listOf("values", "values-pt")) for (f in listOf("strings.xml", "strings_native.xml")) {
            val bad = java.io.File("../app/src/main/res/$v/$f").readLines().filter { Regex("My imports|Minhas importações").containsMatchIn(it) && Regex(">.*\\b(?:style|estilo)\\b").containsMatchIn(it) }
            assertEquals("$v/$f", emptyList<String>(), bad)
        }
    }

    @Test fun `the length picked in Settings is kept for answers from the files`() {
        val vm = java.io.File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(vm.contains("personal && limit == null && settings.maxTokensChoice == null"))
    }
}
