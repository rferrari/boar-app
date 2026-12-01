package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.EngineTweaks
import java.io.File

/** The Evaluation wizard's state (2.2.0, BOAR-97, spec step 3): driven here without the UI. */
class EvalWizardTest {
    private val small = ModelRef("qwen3-1.7b", "Qwen3 1.7B")
    private val big = ModelRef("qwen3-4b", "Qwen3 4B")
    private val llama = ModelRef("llama-3.2-3b", "Llama 3.2 3B")
    private val models = listOf(small, big, llama)
    private val dir = File("../app/src/main/assets/boar-data/topics")
    private val sets = EvalSets.parse(File("../app/src/main/assets/boar-data/eval-set.json").readText())
    private val topics = BenchTopic.newest(dir.list()!!.toList()).map { BenchTopic.parse(File(dir, it).readText()) }.associateBy { it.id }

    @Test fun `it starts on Models with the phone's recommended model ticked`() {
        val w = EvalWizard.start(models, recommended = big.id)
        assertEquals(EvalWizard.Step.MODELS, w.step)
        assertEquals(setOf(big.id), w.models)
        assertEquals(BenchDepth.QUICK, w.depth)
        assertTrue(w.topics.isEmpty())
        assertFalse(w.customSetup)
        // A recommended model that isn't in the list ticks nothing.
        assertTrue(EvalWizard.start(models, recommended = "gone").models.isEmpty())
    }

    @Test fun `Next needs a model, and walks Models, How, Phone setup, Ready`() {
        val none = EvalWizard.start(models, null)
        assertFalse(none.canNext)
        assertEquals(none, none.next())
        var w = none.toggleModel(small.id)
        assertTrue(w.canNext)
        w = w.next(); assertEquals(EvalWizard.Step.HOW, w.step)
        w = w.next(); assertEquals(EvalWizard.Step.SETUP, w.step)
        w = w.next(); assertEquals(EvalWizard.Step.READY, w.step)
        assertEquals(w, w.next())
    }

    @Test fun `Back steps back, and from Models leaves the wizard`() {
        val w = EvalWizard.start(models, small.id).next().next()
        assertEquals(EvalWizard.Step.HOW, w.back()!!.step)
        assertEquals(EvalWizard.Step.MODELS, w.back()!!.back()!!.step)
        assertNull(w.back()!!.back()!!.back())
    }

    @Test fun `a tap ticks and unticks a model, an unknown id does nothing`() {
        val w = EvalWizard.start(models, small.id).toggleModel(llama.id)
        assertEquals(setOf(small.id, llama.id), w.models)
        assertEquals(setOf(llama.id), w.toggleModel(small.id).models)
        assertEquals(w, w.toggleModel("nope"))
    }

    @Test fun `topics - none is All, a tap adds or removes one, All clears them`() {
        val w = EvalWizard.start(models, small.id).toggleTopic("quick").toggleTopic("health")
        assertEquals(setOf("quick", "health"), w.topics)
        assertEquals(setOf("health"), w.toggleTopic("quick").topics)
        assertTrue(w.allTopics().topics.isEmpty())
    }

    @Test fun `Custom setup starts from the chat's setup as a draft, Auto drops it`() {
        val chat = EngineTweaks(threads = 4)
        val c = EvalWizard.start(models, small.id).custom(chat)
        assertTrue(c.customSetup)
        assertEquals(chat, c.draft)
        val edited = c.editDraft { it.copy(contextTokens = 2048) }
        assertEquals(EngineTweaks(threads = 4, contextTokens = 2048), edited.draft)
        // Back to Auto and Custom again: the edited draft is kept for this wizard.
        val auto = edited.auto()
        assertFalse(auto.customSetup)
        assertNull(auto.setup)
        assertEquals(edited.draft, auto.custom(chat).draft)
        assertEquals(edited.draft, edited.setup)
        // Editing on Auto changes nothing.
        assertEquals(auto, auto.editDraft { it.copy(threads = 1) })
    }

    @Test fun `the plan runs the ticked models in the list's order at the depth over the topics`() {
        val w = EvalWizard.start(models, llama.id).toggleModel(small.id).setDepth(BenchDepth.MEDIUM).toggleTopic("quick")
        val p = (w.plan(models, topics, sets) as BenchPresets.Planned.Ok).plan
        assertEquals(listOf(small, llama), p.models)
        assertEquals(listOf("succinct", "detailed"), p.passes.map { it.key })
        assertEquals(setOf("quick"), p.topicOf.values.toSet())
        // All topics: core first, as wizardPlan does.
        val all = (w.allTopics().plan(models, topics, sets) as BenchPresets.Planned.Ok).plan
        assertEquals(BenchPresets.CORE, all.topicOf.values.first())
    }

    @Test fun `answers is models times questions times passes`() {
        val w = EvalWizard.start(models, small.id).toggleModel(big.id).setDepth(BenchDepth.MEDIUM).toggleTopic("quick")
        val p = (w.plan(models, topics, sets) as BenchPresets.Planned.Ok).plan
        assertEquals(2 * p.queries.size * 2, p.answers)
    }

    // CodeRabbit: a selection change kept the old plan until replanWizard() finished, and run() takes any plan, so model
    // A's plan could run while B was ticked. A change to what runs drops the plan; Start waits for the new one.
    @Test fun `a plan stands only for the same models, depth and topics`() {
        val w = EvalWizard.start(listOf(ModelRef("a", "A"), ModelRef("b", "B")), "a")
        assertTrue(w.plansSameAs(w.next()))
        assertTrue(w.plansSameAs(w.custom(EngineTweaks())))
        assertFalse(w.plansSameAs(w.toggleModel("b")))
        assertFalse(w.plansSameAs(w.setDepth(BenchDepth.entries.last { it != w.depth })))
        assertFalse(w.plansSameAs(w.toggleTopic("quick")))
        assertFalse(w.plansSameAs(null))
    }

    @Test fun `a change to what runs drops the plan, so Start waits for the new one`() {
        val vm = File("../app/src/main/java/team/sopa/boar/eval/EvaluationViewModel.kt").readText()
        val marker = "fun wizard(change: (team.sopa.boar.engine.eval.EvalWizard) -> team.sopa.boar.engine.eval.EvalWizard?) {"
        assertTrue(vm.contains(marker))
        val body = vm.substringAfter(marker).substringBefore("\n    }\n")
        assertTrue(body.contains("plan = if (same) it.plan else null"))
        assertTrue(vm.contains("level = null, plan = null, estimate = null, opened = null"))
        val wizard = File("../app/src/main/java/team/sopa/boar/ui/eval/EvalWizard.kt").readText()
        assertTrue(wizard.contains("enabled = !chatBusy && state.plan != null) { vm.run() }"))
    }

    // CodeRabbit: in Portuguese the How step showed a topic's titlePt and Ready its English title.
    @Test fun `a topic's title follows the app's language, on How and on Ready`() {
        val t = BenchTopic("research", 2, title = "Research", titlePt = "Pesquisa", questions = emptyList())
        assertEquals("Pesquisa", t.titleFor(pt = true))
        assertEquals("Research", t.titleFor(pt = false))
        assertEquals("Cards", t.copy(title = "Cards", titlePt = null).titleFor(pt = true))
        val ui = File("../app/src/main/java/team/sopa/boar/ui/eval/EvalWizard.kt").readText()
        val marker = "private fun ReadyStep("
        assertTrue(ui.contains(marker))
        val ready = ui.substringAfter(marker)
        assertTrue(ready.contains("joinToString(\", \") { it.titleFor(pt) }") && !ready.contains("{ it.title }"))
        assertTrue(ui.substringBefore(marker).contains("Chip(tp.titleFor(pt)"))
    }
}
