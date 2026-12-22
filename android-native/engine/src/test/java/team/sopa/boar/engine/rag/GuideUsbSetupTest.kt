package team.sopa.boar.engine.rag

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** BOAR answers "can I set it up without internet?" from its guide: USB setup (2.3.1) is in both languages. */
class GuideUsbSetupTest {
    private fun section(lang: String, heading: String): String {
        val guide = File("../app/src/main/assets/boar-guide/$lang.md").readText()
        assertTrue("$lang guide has the section $heading", guide.contains("## $heading\n"))
        return guide.substringAfter("## $heading\n").substringBefore("\n## ")
    }

    @Test fun `the English guide explains setting up over USB from a computer`() {
        val s = section("en", "Setting up from a computer over USB")
        listOf("make start", "Android 11", "USB debugging", "Adding files from your computer", "Not now", "airplane mode")
            .forEach { assertTrue("en: $it", s.contains(it)) }
    }

    @Test fun `the Portuguese guide explains setting up over USB from a computer`() {
        val s = section("pt", "Configurando pelo computador, via USB")
        listOf("make start", "Android 11", "Depuração USB", "Adicionando arquivos do computador", "Agora não", "modo avião")
            .forEach { assertTrue("pt: $it", s.contains(it)) }
    }
}
