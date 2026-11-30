package team.sopa.boar.engine.eval

/**
 * The run page's answer cards (adam's approved mock-up, 30 Nov: files/settings-mockup/eval-answer-cards.html): the
 * model and style once, as a header over its answers, and each answer's sources as chips, each once. Pure.
 */
object AnswerCards {
    /** Sources as chips: each title once (case and spaces aside), in the order retrieved. */
    fun chips(titles: List<String>): List<String> =
        titles.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    /** One model and style (its pass: succinct, detailed, deep) with its counts and its rows' places in the run. */
    data class Group(val modelId: String?, val pass: String, val passed: Int, val failed: Int, val known: Int, val places: List<Int>)

    /** The answers by model and style, in the order the run reached them; inside, by topic in the scorecard's order. */
    fun groups(card: Scorecard.Card): List<Group> {
        val topicOrder = card.topics.withIndex().associate { (i, t) -> t.topic to i }
        return card.rows.indices.groupBy { card.rows[it].modelId to card.rows[it].pass }.map { (k, places) ->
            val rs = places.map { card.rows[it] }
            Group(k.first, k.second,
                passed = rs.count { it.verdict == Scorecard.Verdict.PASS },
                failed = rs.count { it.verdict == Scorecard.Verdict.FAIL },
                known = rs.count { it.verdict == Scorecard.Verdict.KNOWN },
                places = places.sortedBy { topicOrder[card.rows[it].topic] ?: Int.MAX_VALUE })
        }
    }
}
