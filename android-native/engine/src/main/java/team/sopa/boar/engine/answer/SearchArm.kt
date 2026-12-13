package team.sopa.boar.engine.answer

import team.sopa.boar.engine.models.SetupModel

/**
 * Which sources an answer reads (adam, 1 Dec): "D", today's compressed sources (Compress.forAnswer, or Deep Research's
 * own per sub-question), or "S1-1000", those and then more of the top 3 articles up to about 1,000 source tokens
 * (MoreOfArticle). S1 only on a phone that qualifies (12 GB, [qualifies]): in the chat's Detailed style (no switch since
 * 12 Dec, adam: "transparent, only on detailed"), and always in Deep Research. Everywhere else D, byte for byte as before. The receipt and the bench's rows say
 * which ran ("searchArm").
 */
object SearchArm {
    const val D = "D"
    const val S1_1000 = "S1-1000"
    val ALL = listOf(D, S1_1000)

    /** A 12 GB phone (Android reports about 10.7 GB): the same rule as Ling's "fine from" RAM (SetupModel.twelveGbPhone). */
    fun qualifies(totalRamBytes: Long): Boolean = SetupModel.twelveGbPhone(totalRamBytes)

    /** The answer style that reads more (Personalities' id). */
    const val READS_MORE_STYLE = "detailed"

    /**
     * The chat's answer (Staged, or the plain pipeline): S1 in the Detailed style ([style], the style the answer runs in) when
     * the phone qualifies and the model's context ([contextTokens], the opened one; null: unknown) has room for it.
     */
    fun forChat(style: String?, totalRamBytes: Long, contextTokens: Int? = null): String =
        if (style == READS_MORE_STYLE && qualifies(totalRamBytes) && fits(contextTokens)) S1_1000 else D

    /** Deep Research: S1 on a phone that qualifies, whatever the switch. */
    fun forDeepResearch(totalRamBytes: Long, contextTokens: Int? = null): String =
        if (qualifies(totalRamBytes) && fits(contextTokens)) S1_1000 else D

    /**
     * About 1,300 prompt tokens with S1 plus a 1,024-token answer need the 4,096-token context a 12 GB phone opens by
     * default; a smaller custom context stays D (CodeRabbit).
     */
    const val S1_MIN_CONTEXT = 4096
    private fun fits(contextTokens: Int?): Boolean = contextTokens == null || contextTokens >= S1_MIN_CONTEXT

    /** The sources' token budget of an arm that reads more; null for D. */
    fun budget(arm: String?): Int? = if (arm == S1_1000) S1_BUDGET else null

    /** S1-1000's sources budget, in tokens (4 characters a token, as Compress counts them). */
    const val S1_BUDGET = 1000
}
