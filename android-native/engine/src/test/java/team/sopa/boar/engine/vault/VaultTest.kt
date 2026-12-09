package team.sopa.boar.engine.vault

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class VaultTest {
    private val today = LocalDate.of(2026, 10, 13)

    @Test fun `every icon in the art roster has a rule, and every rule an icon`() {
        val roster = Json.parseToJsonElement(File("../art/icons/truffles.json").readText()).jsonObject["icons"]!!.jsonArray
            .map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertEquals(roster, Vault.RULES.keys.toList())
    }

    // adam, Dec 8: nothing comes free; Tactical is a plugin's first answer now (AvatarRulesTest).
    @Test fun `a fresh install has no avatar unlocked`() {
        val (state, fresh) = Vault.apply(Vault.State(), Vault.Facts(), today, 1L)
        assertTrue(fresh.isEmpty())
        assertTrue(state.unlocked.isEmpty())
    }

    @Test fun `thresholds unlock once and keep their first date`() {
        var (state, _) = drainApply(Vault.State(), Vault.Facts(), today, 1L)
        val first = drainApply(state, Vault.Facts(answers = 15), today, 2L)
        assertEquals(listOf("mascot", "cosmo", "solarpunk", "retrowave"), first.second)
        state = first.first
        val again = drainApply(state, Vault.Facts(answers = 16), today, 3L)
        assertTrue(again.second.isEmpty())
        assertEquals(2L, again.first.unlocked["cosmo"])
        assertFalse("planter" in again.first.unlocked)
    }

    @Test fun `the unicorn is legendary, the last one, once every other truffle is out`() {
        val allButUnicorn = Vault.RULES.keys.filter { it != "fomo_unicorn" }.associateWith { 1L }
        val almost = Vault.State(unlocked = allButUnicorn - "mascot")
        val (s1, f1) = drainApply(almost, Vault.Facts(), today, 2L)
        assertTrue(f1.isEmpty())
        assertFalse("fomo_unicorn" in s1.unlocked)
        val (s2, f2) = drainApply(almost, Vault.Facts(answers = 1), today, 3L)
        assertEquals(listOf("mascot", "fomo_unicorn"), f2)
        assertEquals(3L, s2.unlocked["fomo_unicorn"])
    }

    // adam, Dec 3: BOAR's mascot (brand_pfp, the About and PIN face) is a vault avatar, the first one earned by usage.
    @Test fun `the mascot is the first avatar, earned with the first answer, and cosmo comes at five`() {
        assertEquals("mascot", Vault.RULES.keys.first())
        assertEquals(Vault.Rule.FIRST_ANSWER, Vault.RULES["mascot"])
        assertEquals(listOf("mascot"), Vault.RULES.filterValues { it == Vault.Rule.FIRST_ANSWER }.keys.toList())
        assertEquals(Vault.Rule.ANSWERS_5, Vault.RULES["cosmo"])
        var (state, _) = Vault.apply(Vault.State(), Vault.Facts(), today, 1L)
        val first = Vault.apply(state, Vault.Facts(answers = 1), today, 2L)
        assertEquals(listOf("mascot"), first.second)
        state = first.first
        assertEquals(listOf("cosmo"), Vault.apply(state, Vault.Facts(answers = 5), today, 3L).second)
        // Someone who earned cosmo with a first answer before keeps it, and gets the mascot at the next count.
        val old = Vault.State(Vault.Facts(answers = 2), mapOf("tactical" to 1L, "cosmo" to 1L))
        val (after, fresh) = Vault.apply(old, Vault.Facts(answers = 3), today, 4L)
        assertEquals(listOf("mascot"), fresh)
        assertEquals(1L, after.unlocked["cosmo"])
    }

    @Test fun `the mascot's art is BOAR's own brand_pfp, not a new drawing`() {
        val roster = Json.parseToJsonElement(File("../art/icons/truffles.json").readText()).jsonObject["icons"]!!.jsonArray
        val mascot = roster.first().jsonObject
        assertEquals("mascot", mascot["id"]!!.jsonPrimitive.content)
        assertEquals("../../app/src/main/res/drawable-nodpi/brand_pfp.jpg", mascot["file"]!!.jsonPrimitive.content)
        assertTrue(File("../art/icons", mascot["file"]!!.jsonPrimitive.content).exists())
        for (d in listOf("values", "values-pt")) {
            val x = File("../app/src/main/res/$d/strings_native.xml").readText()
            for (k in listOf("native_truffle_mascot", "native_rule_ANSWERS_5")) assertTrue("$d $k", x.contains("name=\"$k\""))
        }
    }

    @Test fun `quantum needs more than 15 tok per s, volcanic 8`() {
        assertFalse(Vault.Rule.FAST_15.test(Vault.Facts(bestTokPerSec = 15.0), today))
        assertTrue(Vault.Rule.FAST_15.test(Vault.Facts(bestTokPerSec = 15.1), today))
        assertTrue(Vault.Rule.FAST_8.test(Vault.Facts(bestTokPerSec = 8.0), today))
    }

    @Test fun `an airplane streak counts days in a row ending today or yesterday`() {
        val d = { s: String -> LocalDate.parse(s) }
        var days = emptyList<String>()
        for (s in listOf("2026-10-07", "2026-10-08", "2026-10-09", "2026-10-11", "2026-10-12")) days = Vault.Days.add(days, d(s))
        assertEquals(2, Vault.Days.streak(days, today)) // 11th and 12th; today not opened yet
        assertEquals(3, Vault.Days.streak(Vault.Days.add(days, today), today))
        assertEquals(0, Vault.Days.streak(days, d("2026-10-15")))
        assertFalse(Vault.Rule.AIRPLANE_STREAK_3.test(Vault.Facts(airplaneDays = days), today))
        assertTrue(Vault.Rule.AIRPLANE_STREAK_3.test(Vault.Facts(airplaneDays = Vault.Days.add(days, today)), today))
    }

    @Test fun `day lists stay distinct, sorted and bounded`() {
        var days = emptyList<String>()
        repeat(3) { days = Vault.Days.add(days, today) }
        assertEquals(listOf("2026-10-13"), days)
        for (i in 1..100) days = Vault.Days.add(days, today.minusDays(i.toLong()))
        assertEquals(Vault.Days.KEEP, days.size)
        assertEquals("2026-10-13", days.last())
    }

    @Test fun `night is 02 00 to 03 59`() {
        assertEquals(listOf(2, 3), (0..23).filter(Vault::isNight))
    }

    @Test fun `state round-trips through JSON and survives junk`() {
        val s = Vault.State(Vault.Facts(answers = 3, usedDays = listOf("2026-10-13")), mapOf("cosmo" to 5L), mapOf("hacker_green" to 7L))
        assertEquals(s, Vault.fromJson(Vault.toJson(s)))
        assertEquals(Vault.State(), Vault.fromJson("not json"))
        assertEquals(Vault.State(), Vault.fromJson(null))
    }

    // The Daily Quiz lab unlocks knight and elder (Oct 24).
    @Test fun `a first right quiz answer unlocks knight, seven quiz days elder`() {
        val d = LocalDate.of(2026, 10, 24)
        val (one, fresh) = drainApply(Vault.State(), Vault.Facts(quizRight = 1), d, 1L)
        assertTrue(fresh.toString(), "knight" in fresh)
        assertFalse("elder" in one.unlocked)
        val days = (0L until 7).map { d.minusDays(it).toString() }
        val (_, later) = drainApply(one, Vault.Facts(quizRight = 1, quizDays = days), d, 2L)
        assertTrue(later.toString(), "elder" in later)
    }

    @Test fun `a vault stored before the quiz still loads, and keeps what it had`() {
        val old = """{"facts":{"answers":12,"evalShares":1},"unlocked":{"knight":5,"cosmo":3}}"""
        val s = Vault.fromJson(old)
        assertEquals(12, s.facts.answers)
        assertEquals(0, s.facts.quizRight)
        assertEquals(5L, s.unlocked["knight"])
    }

    @Test fun `knight and elder belong to the Daily Quiz`() {
        assertEquals(Vault.Rule.QUIZ_FIRST, Vault.RULES["knight"])
        assertEquals(Vault.Rule.QUIZ_DAYS_7, Vault.RULES["elder"])
        assertTrue(Vault.RULES.values.none { it == Vault.Rule.EVAL_SHARED || it == Vault.Rule.EXPORT })
    }
}
