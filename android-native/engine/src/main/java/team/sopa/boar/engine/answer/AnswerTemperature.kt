package team.sopa.boar.engine.answer

/**
 * Settings › Chats › Creativity (adam, Dec 8): how freely the model writes its answers. Low by default, so a small
 * model invents less; the user can turn it up for more varied, creative answers.
 *
 * Balanced 0.3 is the default: measured on the desktop (Dec 2, Qwen3 1.7B and Ling, 0.7 vs 0.3) it had no looping
 * answers (3 at 0.7 on the 20 hardest questions) and fewer unsupported numbers, with no loss on anything measured.
 * Temperature doesn't stop invention when the search finds nothing: that is the search's job. Below 0.2 a small model
 * tends to repeat itself, so Precise stops there. Creative is 0.7, BOAR's answers before 2.2.
 *
 * Read by the answer paths (AnswerPipeline, StagedAnswer, PlanExecutor); Deep Research keeps its own stage
 * temperatures and the plugins theirs.
 */
object AnswerTemperature {
    enum class Level(val id: String, val temperature: Float) {
        PRECISE("precise", 0.2f), BALANCED("balanced", 0.3f), CREATIVE("creative", 0.7f);

        companion object {
            /** The level stored as [id]; the default when unset or unknown. */
            fun of(id: String?): Level = entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }

    val DEFAULT = Level.BALANCED

    @Volatile private var level: Level = DEFAULT

    /** The level the next answer uses (an evaluation's manifest records it). */
    val levelInUse: Level get() = level

    /** The temperature the next answer samples at. */
    val current: Float get() = level.temperature

    /** Sets the level for the answers that follow: the chat's setting before each answer, the default for an evaluation. */
    fun use(id: String?) { level = Level.of(id) }
}
