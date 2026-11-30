package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.large
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.phi
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.sets
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.small
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.topics

/** Wizard spec step 1 (2.2.0, BOAR-97): a plan from the chosen models, a depth and topics; a level no longer picks models. */
class BenchWizardPlanTest {
    private fun ok(p: BenchPresets.Planned) = (p as BenchPresets.Planned.Ok).plan

    @Test fun `the depth sets the passes - quick short, medium short and detailed, complete plus Deep Research where a topic has it`() {
        assertEquals(listOf("succinct"), BenchDepth.QUICK.passes(deepTopic = true).map { it.key })
        assertEquals(listOf("succinct", "detailed"), BenchDepth.MEDIUM.passes(deepTopic = true).map { it.key })
        assertEquals(listOf("succinct", "detailed", "deep"), BenchDepth.COMPLETE.passes(deepTopic = true).map { it.key })
        assertEquals(listOf("succinct", "detailed"), BenchDepth.COMPLETE.passes(deepTopic = false).map { it.key })
    }

    @Test fun `the plan runs exactly the chosen models, in the order given`() {
        val plan = ok(BenchPresets.wizardPlan(listOf(phi, small), BenchDepth.QUICK, listOf("quick"), topics, sets))
        assertEquals(listOf(phi, small), plan.models)
        assertEquals(listOf("succinct"), plan.passes.map { it.key })
        assertEquals(topics.getValue("quick").queries(sets).map { it.id }, plan.queries.map { it.id })
        assertEquals(BenchDepth.QUICK, plan.preset.depth)
        assertEquals("quick-quick", plan.preset.name)
    }

    @Test fun `no topic chosen runs every topic, core first, each question once`() {
        val plan = ok(BenchPresets.wizardPlan(listOf(large), BenchDepth.MEDIUM, emptyList(), topics, sets))
        assertEquals(BenchPresets.CORE, plan.topicOf.getValue(plan.queries.first().id))
        assertEquals(plan.queries.size, plan.queries.map { it.id }.toSet().size)
        assertEquals(topics.keys, plan.topicOf.values.toSet())
        assertEquals(plan.queries.size * 2, plan.answers)
    }

    @Test fun `no model chosen is an error, and adb presets keep their level's models`() {
        assertTrue(BenchPresets.wizardPlan(emptyList(), BenchDepth.QUICK, listOf("quick"), topics, sets) is BenchPresets.Planned.Err)
        val adb = ok(BenchPresets.plan(BenchPresets.parse("fast-plugins")!!, listOf(large, small), topics, sets))
        assertEquals(listOf(small), adb.models)
        assertEquals(null, adb.preset.depth)
        assertEquals("fast-plugins", adb.preset.name)
    }
}
