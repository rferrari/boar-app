package team.sopa.boar.engine.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/**
 * adam, Dec 7-8: the first open after setup unlocked several avatars with nothing done (setup's own packs gave Totem and
 * Tensor) and Tactical came free to everyone. Now nothing is free, packs count only once added after setup, answers
 * unlock in smaller steps, and plugins unlock three avatars of their own.
 */
class AvatarRulesTest {
    private val day = LocalDate.of(2026, 12, 8)

    private fun fresh(facts: Vault.Facts, state: Vault.State = Vault.State()) = drainApply(state, facts, day, 1L).second

    @Test fun `a fresh install unlocks no avatar`() {
        assertEquals(emptyList<String>(), fresh(Vault.Facts()))
        assertTrue(Vault.RULES.values.none { it == Vault.Rule.ALWAYS })
    }

    @Test fun `the packs setup downloads unlock nothing, packs added later unlock Totem then Tensor`() {
        assertEquals(emptyList<String>(), fresh(Vault.Facts(packs = 4)))
        assertEquals(listOf("totem"), fresh(Vault.Facts(addedPacks = 1)))
        assertEquals(setOf("moe", "totem"), fresh(Vault.Facts(addedPacks = 2)).toSet())
    }

    @Test fun `answers unlock at 1, 5, 10, 15, 30, 50, 100 and 500`() {
        val ladder = listOf(1 to "mascot", 5 to "cosmo", 10 to "retrowave", 15 to "solarpunk", 30 to "planter", 50 to "hammock", 100 to "ethereal", 500 to "sovereign")
        for ((n, id) in ladder) {
            assertTrue("$id at $n", id in fresh(Vault.Facts(answers = n)))
            assertFalse("$id before $n", id in fresh(Vault.Facts(answers = n - 1)))
        }
        assertEquals(setOf("mascot", "cosmo", "retrowave", "solarpunk", "planter", "hammock", "ethereal", "sovereign"),
            fresh(Vault.Facts(answers = 500)).toSet())
    }

    @Test fun `a first plugin answer unlocks Tactical, three different plugins Snow, a drawing Atomic`() {
        assertEquals(listOf("tactical"), fresh(Vault.Facts(pluginAnswers = 1, plugins = listOf("calc"))))
        assertFalse("snow" in fresh(Vault.Facts(pluginAnswers = 5, plugins = listOf("calc", "lunar"))))
        assertTrue("snow" in fresh(Vault.Facts(pluginAnswers = 3, plugins = listOf("calc", "lunar", "pulse"))))
        assertEquals(listOf("atomic"), fresh(Vault.Facts(drawings = 1)))
    }

    @Test fun `a plugin answer counts once per plugin`() {
        var f = Vault.Facts()
        for (id in listOf("calc", "calc", "lunar", null)) f = Vault.pluginAnswered(f, id)
        assertEquals(3, f.pluginAnswers)
        assertEquals(listOf("calc", "lunar"), f.plugins)
    }

    @Test fun `only Designer's drawing counts as a plugin answer, not its off or refused lines`() {
        assertTrue(Vault.countsAsPlugin("designer-draw"))
        assertTrue(Vault.countsAsPlugin("calculator-battery"))
        for (t in listOf("designer-off", "designer-no-model", "designer-no-engine", "designer-refused")) assertFalse(t, Vault.countsAsPlugin(t))
    }

    @Test fun `the app records plugin answers, drawings and packs added after setup`() {
        val chat = File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(chat.contains("Vault.countsAsPlugin("))
        assertTrue(chat.contains("plugin = "))
        val vault = File("../app/src/main/java/team/sopa/boar/appearance/TruffleVault.kt").readText()
        assertTrue(vault.contains("Vault.pluginAnswered("))
        val sd = File("../app/src/labs/plugins/designer/java/team/sopa/boar/labs/designer/SdRunner.kt").readText()
        assertTrue(sd.contains("drawings = f.drawings + 1"))
        val models = File("../app/src/main/java/team/sopa/boar/models/ModelsViewModel.kt").readText()
        assertTrue(models.contains("addedPacks = f.addedPacks + 1"))
        // An update replaces a pack already counted: only a new one counts.
        assertTrue(models.contains("!wasOutdated"))
    }

    @Test fun `a plugin's context Deep Research never reads earns no credit`() {
        // CodeRabbit, PR 166 - in Deep Research and a recap the model gets systemPrompt, not toolPrompt: a safety plugin's
        // context kept there isn't read, so it isn't the plugin's answer. A shown instant answer still counts.
        val chat = File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(chat.contains("var toolRead = true"))
        assertTrue(chat.contains("val research = way == team.sopa.boar.engine.routing.AnswerPath.RESEARCH"))
        val deep = chat.substringAfter("val research = way == team.sopa.boar.engine.routing.AnswerPath.RESEARCH").substringBefore("DeepResearch(")
        assertTrue(deep.contains("toolRead = instant != null"))
        assertTrue(chat.contains("plugin = tool?.takeIf { it !== bypass && toolRead }"))
    }

    @Test fun `every rule an avatar uses has its clue in English and Portuguese`() {
        for (d in listOf("values", "values-pt")) {
            val x = File("../app/src/main/res/$d/strings_native.xml").readText()
            for (r in Vault.RULES.values.toSet()) assertTrue("$d ${r.name}", x.contains("name=\"native_rule_${r.name}\""))
        }
    }
}
