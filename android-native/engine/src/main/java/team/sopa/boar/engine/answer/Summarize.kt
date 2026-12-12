package team.sopa.boar.engine.answer

import team.sopa.boar.engine.rag.ConversationTurn
import team.sopa.boar.engine.rag.Js

/** Chat titles and running summaries (port of src/services/summarize.ts), with the same prompts and settings. */
object Summarize {
    private const val TITLE_INSTRUCTION =
        "Generate a short 3-5 word title (no punctuation, no quotes) for a chat that starts with the user's message. Reply with the title only."
    private const val SUMMARY_INSTRUCTION =
        "Summarize the key facts, constraints, and user preferences from this conversation into 2-3 bullet points."
    private val EDGE_QUOTE = Regex("^[\"']|[\"']\\z")

    /** generateSessionTitle's clean-up: first line, edge quotes removed, at most 60 characters; "New chat" when empty. */
    fun cleanTitle(text: String): String = unglued(unmarked(Js.trim(text).replace(EDGE_QUOTE, "").split("\n")[0])).take(60).ifEmpty { "New chat" }

    private val MARKS = Regex("\\*\\*|__|`|^#+\\s*")

    /** BOAR-168: LFM3 titled a chat "**Leão e tigre**". Bold, code and heading marks come off; the words stay. */
    fun unmarked(title: String): String = Js.trim(title.replace(MARKS, ""))

    private val ANSWER_START = Regex("^(?:sim|não|nao|yes|no)\\s*[,.!:]", RegexOption.IGNORE_CASE)
    private const val MAX_TITLE_WORDS = 8

    /**
     * BOAR-168: a small model answered instead of naming the chat ("Não, não é recomendado..."). A title that opens with
     * a yes or a no, or runs past a name's length, is an answer: the chat takes the start of the question instead.
     */
    fun answersInstead(title: String): Boolean =
        ANSWER_START.containsMatchIn(title) || title.split(Regex("\\s+")).count { it.isNotEmpty() } > MAX_TITLE_WORDS

    private val GLUED_WORDS = Regex("^(?:\\p{Lu}\\p{Ll}+){3,}$")
    private val WORD_START = Regex("(?<=\\p{Ll})(?=\\p{Lu})")

    /**
     * "No punctuation" read as no spaces either: the small model titled a Great Wall chat "GreatWallHistoryMoon" (BOAR-133,
     * iPhone test Dec 2). Three or more capitalized words run together get their spaces back; "iPhone" or "McDonald" stay.
     */
    fun unglued(title: String): String = if (GLUED_WORDS.matches(title)) title.replace(WORD_START, " ") else title

    /**
     * A reasoning model can spend the title's 16 tokens thinking: the title is what follows its reasoning, never the
     * reasoning itself, and the start of the user's message when nothing follows it.
     */
    suspend fun title(generator: StageGenerator, firstUserMessage: String, timeoutMs: Long? = null): String {
        val answer = AnswerText.stripThinking(generator.generate(TITLE_INSTRUCTION, titleInput(firstUserMessage), 16, 0.3f, timeoutMs, null).text)
        val title = cleanTitle(answer.ifBlank { fallbackTitle(firstUserMessage) })
        return if (answersInstead(unmarked(Js.trim(answer).replace(EDGE_QUOTE, "").split("\n")[0].replace(EDGE_QUOTE, "")))) cleanTitle(fallbackTitle(firstUserMessage)) else title
    }

    /**
     * The title's input: the quoted message, and for a Portuguese chat r4to's short line after it (t9 0420: what the user
     * reads is in the user's language; the drawer shows the title). English input is as before.
     */
    fun titleInput(firstUserMessage: String): String {
        val line = AnswerLanguage.line(AnswerLanguage.of(firstUserMessage), withSources = false)
        return "\"$firstUserMessage\"" + (line?.let { "\n\n$it" } ?: "")
    }

    /** The first six words of the message, without closing punctuation. */
    fun fallbackTitle(message: String): String =
        Js.trim(message).split(Regex("\\s+")).take(6).joinToString(" ").trimEnd('?', '.', '!', ':', ',')

    suspend fun summary(generator: StageGenerator, turns: List<ConversationTurn>, previousSummary: String?, timeoutMs: Long? = null): String {
        val transcript = turns.joinToString("\n") { "${if (it.role == "user") "User" else "Assistant"}: ${it.text}" }
        val input = (if (!previousSummary.isNullOrEmpty()) "Existing summary:\n$previousSummary\n\n" else "") + transcript
        return Js.trim(AnswerText.stripThinking(generator.generate(SUMMARY_INSTRUCTION, input, 150, 0.3f, timeoutMs, null).text))
    }
}
