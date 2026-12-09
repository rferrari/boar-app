package team.sopa.boar.engine.models

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam on the X6 (Dec 8): in a Portuguese setup the Qwen2.5 1.5B and Llama 3.2 cards were in English, the catalog's own
 * text. Every catalog model has packs.<id>.description in English and Portuguese (ui/I18n.assetDescription reads it).
 */
class ModelDescriptionsTest {
    private val catalog = File("../app/src/main/assets/boar-data/catalog.json").readText()
    private val modelIds = Regex(""""models"\s*:\s*\[(.*?)\]\s*,\s*"tiers"""", RegexOption.DOT_MATCHES_ALL).find(catalog)!!
        .groupValues[1].let { block -> Regex(""""id": "([^"]+)"""").findAll(block).map { it.groupValues[1] }.filterNot { it.endsWith("-r2") }.toList() }

    private fun resName(id: String) = "packs_" + id.replace('.', '_').replace("-", "__") + "_description"

    @Test fun `every catalog model has a description in English and Portuguese`() {
        assertTrue(modelIds.size >= 10)
        for (folder in listOf("values", "values-pt")) {
            val xml = File("../app/src/main/res/$folder/strings.xml").readText()
            for (id in modelIds) assertTrue("$folder $id", xml.contains("<string name=\"${resName(id)}\""))
        }
    }

    @Test fun `the Portuguese Llama line keeps Meta's Built with Llama notice`() {
        val xml = File("../app/src/main/res/values-pt/strings.xml").readText()
        val id = modelIds.single { it.contains("llama-3-2-3b") }
        val line = xml.lines().single { it.contains("name=\"${resName(id)}\"") }
        assertTrue(line.contains("Built with Llama") && line.contains("Llama 3.2 Community License"))
    }

    @Test fun `model descriptions speak to people, not engineers`() {
        for (folder in listOf("values", "values-pt")) {
            val xml = File("../app/src/main/res/$folder/strings.xml").readText()
            for (id in modelIds) {
                val text = Regex("""<string name="${resName(id)}" formatted="false">(.*?)</string>""").find(xml)!!.groupValues[1]
                assertTrue("$folder $id names llama.cpp - $text", !text.contains("llama.cpp"))
                assertTrue("$folder $id names a quantization - $text", !Regex("""Q\d_""").containsMatchIn(text))
                assertTrue("$folder $id starts with a size - $text", !Regex("""^\d""").containsMatchIn(text))
            }
        }
    }

    @Test fun `the Portuguese LFM3 line starts with what it is for`() {
        val xml = File("../app/src/main/res/values-pt/strings.xml").readText()
        assertTrue(xml.contains("<string name=\"${resName("lfm3-1.7b-br-q4km")}\" formatted=\"false\">Ajustado para o português do Brasil"))
    }
}
