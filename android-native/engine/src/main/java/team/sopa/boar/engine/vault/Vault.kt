package team.sopa.boar.engine.vault

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * Boar Avatars' rules (the code still says vault and truffle; the app says avatars since Oct 24): which boar avatar
 * unlocks when, from facts the app counts on the phone. Nothing here reads the phone or the clock; the app
 * (appearance/TruffleVault) feeds the facts and stores [State].
 */
object Vault {
    /** What the vault knows about how BOAR has been used, all counted on the phone and never sent anywhere. */
    @Serializable
    data class Facts(
        val answers: Int = 0,
        /** Answers that cited at least one source. */
        val sourcedAnswers: Int = 0,
        /** Answers given with no network at all. */
        val offlineAnswers: Int = 0,
        /** Answers asked between 02:00 and 04:00 local time. */
        val nightAnswers: Int = 0,
        val deepResearch: Int = 0,
        val evalRuns: Int = 0,
        val evalShares: Int = 0,
        val chats: Int = 0,
        val documents: Int = 0,
        val exports: Int = 0,
        val packs: Int = 0,
        /** Models added from Hugging Face (not in BOAR's catalog). */
        val hfModels: Int = 0,
        val bestTokPerSec: Double = 0.0,
        val voice: Boolean = false,
        val portuguese: Boolean = false,
        val pinOn: Boolean = false,
        val themeChanged: Boolean = false,
        val tweaksChanged: Boolean = false,
        /** Not signed with BOAR's release key: someone built it from source. */
        val sourceBuild: Boolean = false,
        /** GrapheneOS, or no Google Play services at all. */
        val degoogled: Boolean = false,
        /** Daily Quiz answers right (Boar Labs, classified unless a builder declassifies it; knight needs one). */
        val quizRight: Int = 0,
        /** ISO dates the Daily Quiz was played, newest last. */
        val quizDays: List<String> = emptyList(),
        /** ISO dates (yyyy-MM-dd) the app was opened, newest last. */
        val usedDays: List<String> = emptyList(),
        /** ISO dates the app was opened in airplane mode, newest last. */
        val airplaneDays: List<String> = emptyList(),
        /** Knowledge packs downloaded after setup (Knowledge or the Model Catalog), not setup's own and not updates. */
        val addedPacks: Int = 0,
        /** Answers a plugin gave or helped with (its tool answered or fed the model). */
        val pluginAnswers: Int = 0,
        /** The plugins that answered, each once, by id. */
        val plugins: List<String> = emptyList(),
        /** Pictures Designer finished, in the chat or on its page. */
        val drawings: Int = 0,
    )

    /** Unlock rules. Each truffle has one; the app shows the rule's clue while the truffle is locked. */
    enum class Rule(val test: (Facts, LocalDate) -> Boolean) {
        ALWAYS({ _, _ -> true }),
        FIRST_ANSWER({ f, _ -> f.answers >= 1 }),
        ANSWERS_5({ f, _ -> f.answers >= 5 }),
        FIRST_SOURCED({ f, _ -> f.sourcedAnswers >= 1 }),
        SOURCED_10({ f, _ -> f.sourcedAnswers >= 10 }),
        ANSWERS_10({ f, _ -> f.answers >= 10 }),
        ANSWERS_15({ f, _ -> f.answers >= 15 }),
        ANSWERS_30({ f, _ -> f.answers >= 30 }),
        ANSWERS_50({ f, _ -> f.answers >= 50 }),
        ANSWERS_100({ f, _ -> f.answers >= 100 }),
        ANSWERS_500({ f, _ -> f.answers >= 500 }),
        ANSWERS_1000({ f, _ -> f.answers >= 1000 }),
        FIRST_OFFLINE({ f, _ -> f.offlineAnswers >= 1 }),
        OFFLINE_10({ f, _ -> f.offlineAnswers >= 10 }),
        NIGHT({ f, _ -> f.nightAnswers >= 1 }),
        NIGHT_5({ f, _ -> f.nightAnswers >= 5 }),
        DEEP_RESEARCH({ f, _ -> f.deepResearch >= 1 }),
        DEEP_RESEARCH_10({ f, _ -> f.deepResearch >= 10 }),
        EVAL_RUN({ f, _ -> f.evalRuns >= 1 }),
        EVAL_RUNS_5({ f, _ -> f.evalRuns >= 5 }),
        EVAL_SHARED({ f, _ -> f.evalShares >= 1 }),
        CHATS_10({ f, _ -> f.chats >= 10 }),
        CHATS_100({ f, _ -> f.chats >= 100 }),
        DOCUMENT({ f, _ -> f.documents >= 1 }),
        EXPORT({ f, _ -> f.exports >= 1 }),
        // Packs added after setup: setup downloads at least two, which unlocked these on the first open (adam, Dec 7).
        PACK({ f, _ -> f.addedPacks >= 1 }),
        PACKS_2({ f, _ -> f.addedPacks >= 2 }),
        PLUGIN_FIRST({ f, _ -> f.pluginAnswers >= 1 }),
        PLUGINS_3({ f, _ -> f.plugins.size >= 3 }),
        DRAWING({ f, _ -> f.drawings >= 1 }),
        HF_MODEL({ f, _ -> f.hfModels >= 1 }),
        FAST_8({ f, _ -> f.bestTokPerSec >= 8.0 }),
        FAST_15({ f, _ -> f.bestTokPerSec > 15.0 }),
        VOICE({ f, _ -> f.voice }),
        PORTUGUESE({ f, _ -> f.portuguese }),
        PIN({ f, _ -> f.pinOn }),
        PIN_DARK({ f, d -> f.pinOn && Days.streak(f.airplaneDays, d) >= 1 }),
        THEME({ f, _ -> f.themeChanged }),
        TWEAKS({ f, _ -> f.tweaksChanged }),
        SOURCE_BUILD({ f, _ -> f.sourceBuild }),
        DEGOOGLED({ f, _ -> f.degoogled }),
        DAYS_3({ f, _ -> f.usedDays.size >= 3 }),
        DAYS_7({ f, _ -> f.usedDays.size >= 7 }),
        DAYS_30({ f, _ -> f.usedDays.size >= 30 }),
        AIRPLANE_STREAK_3({ f, d -> Days.streak(f.airplaneDays, d) >= 3 }),
        AIRPLANE_STREAK_7({ f, d -> Days.streak(f.airplaneDays, d) >= 7 }),
        AIRPLANE_DAYS_14({ f, _ -> f.airplaneDays.size >= 14 }),
        QUIZ_FIRST({ f, _ -> f.quizRight >= 1 }),
        QUIZ_DAYS_7({ f, _ -> f.quizDays.size >= 7 }),
        /** The legendary truffle: every other one unearthed. Decided in [apply], which sees what's unlocked. */
        ALL_OTHERS({ _, _ -> false }),
    }

    /** Each truffle's rule, in the vault's order (art/icons/truffles.json has the same ids). */
    val RULES: Map<String, Rule> = linkedMapOf(
        // BOAR's own mascot (brand_pfp, the About and PIN face) is the first one earned (adam, Dec 3); cosmo, the first
        // until then, comes at five answers.
        "mascot" to Rule.FIRST_ANSWER,
        "cosmo" to Rule.ANSWERS_5,
        "quantum" to Rule.FAST_15,
        // Nothing comes free since Dec 8 (adam): Tactical was ALWAYS, now a plugin's first answer.
        "tactical" to Rule.PLUGIN_FIRST,
        "hacker" to Rule.SOURCE_BUILD,
        "solarpunk" to Rule.ANSWERS_15,
        "nomad" to Rule.AIRPLANE_STREAK_7,
        "synthetic" to Rule.HF_MODEL,
        "senior" to Rule.DEEP_RESEARCH,
        "mecha" to Rule.EVAL_RUN,
        "plasma" to Rule.VOICE,
        "steampunk" to Rule.DAYS_3,
        // Was PORTUGUESE: a Portuguese setup gave it on the first answer with four others (adam on the X6, Dec 8).
        "retrowave" to Rule.ANSWERS_10,
        "ice" to Rule.AIRPLANE_STREAK_3,
        "volcanic" to Rule.FAST_8,
        "astronaut" to Rule.DAYS_7,
        "stealth" to Rule.DEGOOGLED,
        "biolum" to Rule.NIGHT_5,
        // The Daily Quiz lab's (Oct 24); labs can unlock avatars of their own the same way.
        "knight" to Rule.QUIZ_FIRST,
        "void" to Rule.CHATS_10,
        "atomic" to Rule.DRAWING,
        "lunar" to Rule.NIGHT,
        "digital_nomad" to Rule.DOCUMENT,
        "chrono" to Rule.DAYS_30,
        "ethereal" to Rule.ANSWERS_100,
        "sovereign" to Rule.ANSWERS_500,
        // Was FIRST_SOURCED, the same first answer as the mascot (adam, Dec 8).
        "guardian" to Rule.SOURCED_10,
        "tactical_city" to Rule.PIN,
        "pixel_hacker" to Rule.THEME,
        "moe" to Rule.PACKS_2,
        "explorer" to Rule.FIRST_OFFLINE,
        "spirit" to Rule.DEEP_RESEARCH_10,
        "planter" to Rule.ANSWERS_30,
        "cloud" to Rule.OFFLINE_10,
        "elder" to Rule.QUIZ_DAYS_7,
        "fomo_unicorn" to Rule.ALL_OTHERS,
        "tactical_ii" to Rule.PIN_DARK,
        "totem" to Rule.PACK,
        "hammock" to Rule.ANSWERS_50,
        "snow" to Rule.PLUGINS_3,
        "hacker_ii" to Rule.TWEAKS,
    )

    /** Everything the vault stores: the facts, when each truffle was unearthed (epoch ms), and themes plugins granted. */
    @Serializable
    data class State(
        val facts: Facts = Facts(),
        val unlocked: Map<String, Long> = emptyMap(),
        val themes: Map<String, Long> = emptyMap(),
        /** Earned but not shown yet: one boar comes out per event, oldest first. */
        val pending: List<String> = emptyList(),
    )

    /** A boar whose rule holds still waits for another to be unlocked first: Quantum (15 tok/s) comes after Magma (8). */
    val AFTER: Map<String, String> = mapOf("quantum" to "volcanic")

    /**
     * [state] with [facts]: boars whose rules now hold join [State.pending], and the oldest pending one is unlocked,
     * stamped [now]. Returns it as the new id (at most one: a fast first answer in Portuguese used to unlock five in one
     * message, adam on the X6, Dec 8). A pending boar comes out even if its rule stopped holding (a streak day passed).
     */
    fun apply(state: State, facts: Facts, today: LocalDate, now: Long): Pair<State, List<String>> {
        val earned = state.unlocked.keys + state.pending
        val found = RULES.filter { (id, rule) ->
            id !in earned && rule.test(facts, today) && AFTER[id].let { it == null || it in state.unlocked }
        }.keys
        val queue = state.pending + found
        val legends = RULES.filter { (id, rule) ->
            rule == Rule.ALL_OTHERS && id !in earned && RULES.keys.all { it == id || it in state.unlocked || it in queue }
        }.keys
        val waiting = queue + legends
        val next = waiting.firstOrNull()
        val fresh = listOfNotNull(next)
        return state.copy(facts = facts, unlocked = state.unlocked + fresh.associateWith { now }, pending = waiting.drop(1)) to fresh
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    fun toJson(state: State): String = json.encodeToString(State.serializer(), state)
    fun fromJson(text: String?): State = text?.let { runCatching { json.decodeFromString(State.serializer(), it) }.getOrNull() } ?: State()

    /** Day lists: distinct ISO dates, oldest first, at most [KEEP]. */
    object Days {
        const val KEEP = 64

        fun add(days: List<String>, day: LocalDate): List<String> =
            (days + day.toString()).distinct().sorted().takeLast(KEEP)

        /** Days in a row that end today (or yesterday, so a streak isn't lost before the first open of the day). */
        fun streak(days: List<String>, today: LocalDate): Int {
            val set = days.toHashSet()
            var d = if (today.toString() in set) today else today.minusDays(1)
            var n = 0
            while (d.toString() in set) { n++; d = d.minusDays(1) }
            return n
        }
    }

    /** [f] after an answer from plugin [id] (null: no plugin answered). */
    fun pluginAnswered(f: Facts, id: String?): Facts =
        if (id == null) f else f.copy(pluginAnswers = f.pluginAnswers + 1, plugins = (f.plugins + id).distinct())

    /** True when the tool id is a plugin's answer; Designer's lines about not drawing don't count. */
    fun countsAsPlugin(tool: String): Boolean =
        !tool.startsWith("designer-") || tool == team.sopa.boar.engine.labs.DrawRequest.TOOL

    /** 02:00 to 04:00 local time. */
    fun isNight(hour: Int): Boolean = hour in 2..3
}
