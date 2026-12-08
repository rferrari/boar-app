package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Dec 8: 2.2 comes out with the Brazilian Portuguese model and the Portuguese packs. LFM3-1.7B-BR (Fabricio
 * Carraro's fine-tune of LFM3-1.7B) is setup's pick for a Portuguese user on every phone: 0.477 against Qwen3 1.7B's
 * 0.472 and Qwen3 4B's 0.496 with the PT core pack (Dec 4, Opus judge, 29 questions), about 28 tok/s against the 4B's
 * 11 on the desktop. English setup keeps its RAM rule. It needs the llama.cpp bump of Dec 8 (architecture lfm3).
 */
class PortugueseModelTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())
    private val gib = 1024.0 * 1024 * 1024
    private fun ram(g: Double) = (g * gib).toLong()
    private val lfm3 get() = catalog.byId(ID)!!

    @Test fun `LFM3-1_7B-BR is in the catalog, pinned to bartowski's Q4_K_M, Portuguese and compact`() {
        val m = lfm3
        assertEquals(AssetKind.LLM, m.kind)
        assertEquals("pt", m.language)
        assertEquals(AnswerTier.COMPACT, m.answerTier)
        assertEquals(1_115_637_248L, m.sizeBytes)
        assertEquals("2e86af586d6b5a93eb243bcab697db062d586084c08d9cff2181eeef51b5f9a6", m.sha256)
        assertEquals("https://huggingface.co/bartowski/fabriciocarraro_LFM3-1.7B-BR-GGUF/resolve/e2a494a9adc4e91c90327f7004e8946dc8e0ed2c/fabriciocarraro_LFM3-1.7B-BR-Q4_K_M.gguf", m.sourceUrl)
        assertEquals("LFM Open License v1.0", m.license)
    }

    @Test fun `Portuguese setup recommends LFM3-BR on 8 GB and 12 GB phones`() {
        for (r in listOf(7.3, 10.7, 3.8)) assertEquals("ram $r", ID, SetupModel.recommended(catalog.setupModels, ram(r), "pt")?.id)
        assertEquals(ID, SetupModel.recommended(catalog.setupModels, ram(7.3), "pt-BR")?.id)
    }

    @Test fun `English setup keeps Qwen3 by RAM`() {
        assertEquals("qwen3-1.7b-q4km", SetupModel.recommended(catalog.setupModels, ram(7.3), "en")?.id)
        assertEquals("qwen3-4b-instruct-2507-q4km", SetupModel.recommended(catalog.setupModels, ram(10.7), "en")?.id)
        assertEquals("qwen3-1.7b-q4km", SetupModel.recommended(catalog.setupModels, ram(7.3))?.id)
        // The compact tier's own model stays Qwen3 1.7B.
        assertEquals("qwen3-1.7b-q4km", catalog.compactAnswerModel.id)
    }

    @Test fun `LFM3-BR is never heavy or too big, as a compact model`() {
        assertFalse(SetupModel.heavyForPhone(lfm3, ram(7.3)))
        assertFalse(SetupModel.tooBigForPhone(lfm3, ram(3.8)))
        assertTrue(lfm3 in SetupModel.forSetup(catalog.setupModels, ram(7.3), emptySet()))
    }

    @Test fun `setup recommends by the setup language and follows a language change until the user picks`() {
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        assertTrue(vm.contains("SetupModel.recommended(services.catalog.setupModels, ram, setupLanguage())"))
        assertTrue(vm.contains("fun refreshPlans()"))
        val refresh = vm.substringAfter("fun refreshPlans()").substringBefore("\n    }\n")
        assertTrue(refresh.contains("SetupModel.recommended(services.catalog.setupModels, s.totalRamBytes, setupLanguage())"))
        assertTrue(refresh.contains("if (answerChosen) s.chosenId"))
    }

    @Test fun `the Knowledge page's language filter starts on the app's language`() {
        assertEquals(PackLanguage.Filter.PT, PackLanguage.defaultFor("pt"))
        assertEquals(PackLanguage.Filter.PT, PackLanguage.defaultFor("pt-BR"))
        assertEquals(PackLanguage.Filter.EN, PackLanguage.defaultFor("en"))
        assertEquals(PackLanguage.Filter.EN, PackLanguage.defaultFor("de"))
        assertEquals(PackLanguage.Filter.EN, PackLanguage.defaultFor(null))
        val screen = File("../app/src/main/java/team/sopa/boar/ui/models/ModelsScreen.kt").readText()
        assertTrue(screen.contains("mutableStateOf(PackLanguage.defaultFor("))
        assertFalse(screen.contains("mutableStateOf(PackLanguage.Filter.ALL)"))
    }

    private companion object { const val ID = "lfm3-1.7b-br-q4km" }
}
