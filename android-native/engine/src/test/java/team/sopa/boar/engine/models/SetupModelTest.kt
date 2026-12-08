package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of src/ui-android/setupModel.test.ts. */
class SetupModelTest {
    private val gb = 1024.0 * 1024 * 1024
    private fun asset(id: String, tier: AnswerTier) = CatalogAsset(id, AssetKind.LLM, id, null, "models/$id.gguf", 1, "", "", "", "", false, tier)
    private val big = asset("qwen3-4b", AnswerTier.DEFAULT)
    private val small = asset("qwen2.5-1.5b", AnswerTier.COMPACT)
    private val models = listOf(big, small)
    private fun ram(g: Double) = (g * gb).toLong()

    @Test fun `recommends the 4B on a 12 GB phone (reads 10_7 GB)`() = assertEquals(big, SetupModel.recommended(models, ram(10.7)))

    @Test fun `recommends the 1_5B on an 8 GB phone and smaller`() {
        assertEquals(small, SetupModel.recommended(models, ram(7.3)))
        assertEquals(small, SetupModel.recommended(models, ram(3.8)))
    }

    @Test fun `recommends the 1_5B when the RAM couldn't be read`() = assertEquals(small, SetupModel.recommended(models, 0))

    @Test fun `flags the 4B under 12 GB, never the 1_5B`() {
        assertTrue(SetupModel.heavyForPhone(big, ram(7.3)))
        assertFalse(SetupModel.heavyForPhone(big, ram(10.7)))
        assertFalse(SetupModel.heavyForPhone(small, ram(3.8)))
    }

    @Test fun `doesn't warn when the RAM couldn't be read`() = assertFalse(SetupModel.heavyForPhone(big, 0))

    @Test fun `flags a 5 GB catalog model even on a 12 GB phone, a 1 GB one nowhere above 4 GB`() {
        fun other(bytes: Double) = CatalogAsset("other", AssetKind.LLM, "other", null, "models/other.gguf", (bytes * gb).toLong(), "", "", "", "", false)
        assertTrue(SetupModel.heavyForPhone(other(5.2), ram(10.7)))
        assertFalse(SetupModel.heavyForPhone(other(1.0), ram(7.3)))
    }

    @Test fun `the fast pick is suggested and fine from 12 GB, heavy under`() {
        val lfm = CatalogAsset("lfm", AssetKind.LLM, "lfm", null, "models/lfm.gguf", (5.2 * gb).toLong(), "", "", "", "", false, pick = "fast")
        assertTrue(SetupModel.picked(lfm, ram(10.7)))
        assertFalse(SetupModel.heavyForPhone(lfm, ram(10.7)))
        assertFalse(SetupModel.picked(lfm, ram(7.3)))
        assertTrue(SetupModel.heavyForPhone(lfm, ram(7.3)))
    }

    @Test fun `takes the user's pick over everything`() =
        assertEquals(big, SetupModel.toInstall(models, setOf(small.id), ram(10.7), big.id))

    @Test fun `keeps a model already on the phone instead of downloading another`() =
        assertEquals(small, SetupModel.toInstall(models, setOf(small.id), ram(10.7)))

    @Test fun `falls back to the recommended one`() {
        assertEquals(big, SetupModel.toInstall(models, emptySet(), ram(10.7)))
        assertEquals(small, SetupModel.toInstall(models, emptySet(), ram(7.3)))
    }

    @Test fun `a model measured fine from 12 GB is not flagged there, but is under`() {
        // Ling-3.0-tiny (4.6 GB) on the X6, 1 Dec: 11 to 17 tok/s, 4.5 GB peak, faster than the recommended 4B.
        val ling = CatalogAsset("ling", AssetKind.LLM, "ling", null, "models/ling.gguf", (4.3 * gb).toLong(), "", "", "", "", false, fineFromRamGiB = 10)
        assertFalse(SetupModel.heavyForPhone(ling, ram(10.7)))
        assertTrue(SetupModel.heavyForPhone(ling, ram(7.3)))
    }

    // adam, Dec 3 (F3, 8 GB): LFM2.5 8B took 2 min 20 s for two sentences: "hide those models high memory so user even dont
    // try". A model over half the RAM folds away in the Model Catalog and isn't offered in setup.
    @Test fun `a model over half the RAM is too big, the 4B on an 8 GB phone is not`() {
        val catalog = Catalog.parse(java.io.File("../app/src/main/assets/boar-data/catalog.json").readText())
        fun tooBig(id: String, g: Double) = SetupModel.tooBigForPhone(catalog.models.single { it.id == id }, ram(g))
        assertTrue(tooBig("lfm2.5-8b-a1b-q4km", 7.3))
        assertTrue(tooBig("qwen2.5-7b-instruct-q4km", 7.3))
        assertTrue(tooBig("gemma-4-e4b-it-q4_0", 7.3))
        assertFalse(tooBig("qwen3-4b-instruct-2507-q4km", 7.3))
        assertFalse(tooBig("qwen3-1.7b-q4km", 3.8))
        // The 12 GB X6 (reads 10.7 GB): LFM2.5 8B is its fast pick there, never folded.
        assertFalse(tooBig("lfm2.5-8b-a1b-q4km", 10.7))
        // RAM unknown: nothing is folded.
        assertFalse(tooBig("lfm2.5-8b-a1b-q4km", 0.0))
    }

    @Test fun `setup leaves out the models too big for the phone, except one already on it`() {
        val lfm = CatalogAsset("lfm", AssetKind.LLM, "lfm", null, "models/lfm.gguf", (4.8 * gb).toLong(), "", "", "", "", false, pick = "fast")
        val list = listOf(big, small, lfm)
        assertEquals(listOf(big, small), SetupModel.forSetup(list, ram(7.3), present = emptySet()))
        assertEquals(list, SetupModel.forSetup(list, ram(7.3), present = setOf("lfm")))
        assertEquals(list, SetupModel.forSetup(list, ram(10.7), present = emptySet()))
    }

    @Test fun `the light model's memory note shows only when memory picked it, not the setup language`() {
        assertTrue(SetupModel.compactForMemory(small))
        assertFalse(SetupModel.compactForMemory(small.copy(language = "pt")))
        assertFalse(SetupModel.compactForMemory(big))
        assertFalse(SetupModel.compactForMemory(null))
    }

    @Test fun `setup's Start refreshes the recommendation, so a language picked on the welcome page reaches the model page`() {
        val vm = java.io.File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        val marker = "fun next() "
        assertTrue(vm.contains(marker))
        assertTrue(vm.substringAfter(marker).substringBefore("\n    fun ").contains("refreshPlans()"))
        val screen = java.io.File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        assertTrue(screen.contains("SetupModel.compactForMemory(rec)"))
    }

    @Test fun `a language's own model is badged and described by its language, the others by their tier`() {
        assertEquals("pt", SetupModel.setupKey(small.copy(language = "pt")))
        assertEquals("compact", SetupModel.setupKey(small))
        assertEquals("default", SetupModel.setupKey(big))
    }

    @Test fun `every language model in the catalog has its setup badge and line in English and Portuguese`() {
        val catalog = Catalog.parse(java.io.File("../app/src/main/assets/boar-data/catalog.json").readText())
        val langs = catalog.models.filter { it.kind == AssetKind.LLM && it.answerTier != null }.mapNotNull { it.language }.toSet()
        assertTrue(langs.contains("pt"))
        for (dir in listOf("values", "values-pt")) {
            val xml = java.io.File("../app/src/main/res/$dir/strings.xml").readText()
            for (l in langs) for (k in listOf("recommended", "tierLine"))
                assertTrue("$dir $k $l", xml.contains("<string name=\"flows_onboarding_${k}_$l\""))
        }
        val screen = java.io.File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        assertTrue(screen.contains("SetupModel.setupKey(m)"))
    }

    @Test fun `the light model's card says what it is, not the phone it fits`() {
        val en = java.io.File("../app/src/main/res/values/strings.xml").readText()
        val pt = java.io.File("../app/src/main/res/values-pt/strings.xml").readText()
        assertTrue(en.contains("name=\"flows_onboarding_tierLine_compact\" formatted=\"false\">Light, general purpose, answers in many languages.<"))
        assertTrue(pt.contains("name=\"flows_onboarding_tierLine_compact\" formatted=\"false\">Leve, de uso geral, responde em vários idiomas.<"))
    }
}
