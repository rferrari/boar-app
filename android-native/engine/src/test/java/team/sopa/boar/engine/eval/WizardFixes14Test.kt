package team.sopa.boar.engine.eval

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.sets
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.small
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.topics
import team.sopa.boar.engine.ui.ToastQueue
import java.io.File

/** t9 0405, the wizard's fixes 1 to 4 (after the item 5 screenshots). */
class WizardFixes14Test {
    private val ordered = listOf(topics.getValue("core")) + topics.values.filter { it.id != "core" }

    private fun planOf(depth: BenchDepth, vararg ids: String): BenchPlan =
        (BenchPresets.wizardPlan(listOf(small), depth, ids.toList(), topics, sets) as BenchPresets.Planned.Ok).plan

    // 1. The running header named the first topic that has the question (core), not the one picked.
    @Test fun `the running header names the topic the run picked, not the first one that has the question`() {
        val quick = topics.getValue("quick")
        val shared = quick.questions.map { it.id }.firstOrNull { id -> ordered.first { it.question(id) != null }.id != "quick" }
        assertTrue("a quick question is also in an earlier topic", shared != null)
        val plan = planOf(BenchDepth.QUICK, "quick")
        assertEquals("quick", BenchPresets.topicFor(shared!!, plan, ordered)?.id)
        // Without a plan (a run by hand), the first topic that has it, as before.
        assertEquals(ordered.first { it.question(shared) != null }.id, BenchPresets.topicFor(shared, null, ordered)?.id)
        assertNull(BenchPresets.topicFor("not-a-question", plan, ordered))
    }

    @Test fun `the running header uses topicFor`() {
        val src = File("../app/src/main/java/team/sopa/boar/ui/eval/EvalRun.kt").readText()
        assertTrue(src.contains("BenchPresets.topicFor(p.query.id, state.plan, state.topics)"))
        assertTrue(!src.contains("state.topics.firstOrNull { tp -> tp.question(p.query.id) != null }"))
    }

    // 2. Complete looked the same as Medium: its Deep Research answers had no time.
    private fun deepRow(model: String, ms: Double) = JsonObject(mapOf("modelId" to JsonPrimitive(model), "path" to JsonPrimitive("deep"),
        "outcome" to JsonPrimitive("success"), "totalLatencyMs" to JsonPrimitive(ms)))

    @Test fun `Complete times its Deep Research answers from any saved run that has them`() {
        val plan = planOf(BenchDepth.COMPLETE, "research")
        val deep = plan.passQueries.getValue("deep").size
        assertTrue(deep > 0)
        val without = BenchPresets.estimate(plan, null)
        assertEquals(deep, without.untimed)
        val with = BenchPresets.estimate(plan, null, deepRows = listOf(deepRow(small.id, 90_000.0), deepRow(small.id, 110_000.0)))
        assertEquals(0, with.untimed)
        assertEquals(without.seconds + deep * 100.0, with.seconds, 0.001)
        // Another model's Deep Research rows don't time this one.
        assertEquals(deep, BenchPresets.estimate(plan, null, deepRows = listOf(deepRow("other-model", 50_000.0))).untimed)
    }

    @Test fun `a depth card with untimed Deep Research says so next to its time`() {
        val src = File("../app/src/main/java/team/sopa/boar/ui/eval/EvalWizard.kt").readText()
        val marker = "private fun HowStep("
        assertTrue(src.contains(marker))
        val how = src.substringAfter(marker).substringBefore("\n}\n")
        assertTrue(how.contains("native.eval.wizard.plusDeep"))
        for (f in listOf("values/strings_native.xml", "values-pt/strings_native.xml"))
            assertTrue(f, File("../app/src/main/res/$f").readText().contains("name=\"native_eval_wizard_plusDeep\""))
        val vm = File("../app/src/main/java/team/sopa/boar/eval/EvaluationViewModel.kt").readText()
        assertTrue(vm.contains("deepRows = "))
    }

    // 3. "New avatar unlocked" covered "The chat now uses this setup."
    @Test fun `a second toast waits for the first instead of replacing it`() {
        val q = ToastQueue<String>()
        q.show("setup"); q.show("avatar")
        assertEquals("setup", q.current)
        q.hide("avatar") // not the one showing: nothing changes
        assertEquals("setup", q.current)
        q.hide("setup")
        assertEquals("avatar", q.current)
        q.hide("avatar")
        assertNull(q.current)
    }

    @Test fun `Use this setup in chat says so before the setup change can unlock an avatar`() {
        val src = File("../app/src/main/java/team/sopa/boar/ui/eval/EvalRun.kt").readText()
        val marker = "Action(t(\"native.eval.run.useSetup\"))"
        assertTrue(src.contains(marker))
        val action = src.substringAfter(marker).substringBefore("}\n")
        assertTrue(action.indexOf("native.eval.run.useSetupDone") in 0 until action.indexOf("vm.useSetupInChat()"))
        assertTrue(File("../app/src/main/java/team/sopa/boar/ui/Toasts.kt").readText().contains("ToastQueue"))
    }

    // 4. Saved-run cards showed topic ids ("quick+health").
    @Test fun `a saved run names its topics by title`() {
        assertEquals("Quick questions + Health and safety", BenchPresets.topicTitles(listOf("core", "quick", "health"), topics, pt = false))
        assertEquals("gone-topic", BenchPresets.topicTitles(listOf("gone-topic"), topics, pt = false))
        assertNull(BenchPresets.topicTitles(listOf("core"), topics, pt = false))
        val src = File("../app/src/main/java/team/sopa/boar/ui/eval/EvaluationScreen.kt").readText()
        assertTrue(src.contains("BenchPresets.topicTitles(run.topics"))
    }
}
