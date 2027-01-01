package team.sopa.boar.engine.answer

import team.sopa.boar.engine.rag.FileQuestion
import team.sopa.boar.engine.rag.RagPure
import team.sopa.boar.engine.rag.RetrievalParams

/**
 * A question about the user's imported files (FileQuestion), in any answer style: answered only from them. It was the My
 * imports style ("personal") until BOAR-262: now the question decides, not a switch. The one place the chat
 * (ChatViewModel) and the device runner (DeviceEvalRunner) decide what such a question changes, so a benchmark run answers
 * as the chat does. The owner's choices (Oct 21): nothing found means the fixed line, never an answer from memory; Labs
 * tools step aside except the safety cards; no Deep Research, adaptive routing or answer check.
 */
object PersonalFiles {
    /** The retired My imports style's id, on answers saved before BOAR-262. */
    const val STYLE = "personal"

    /** Receipt.path of an answer from the files alone. */
    const val PATH = "files"
    /** The receipt's tool on the list of files, which no model writes. */
    const val LIST_TOOL = "my-imports"

    /** The answer when nothing in the user's files matched (the chat shows its own language's line). */
    const val NOT_FOUND = "I couldn't find this in your imports."

    /** The same line in Portuguese (t9 0420), as the chat's own native.personal.notFound says it. */
    const val NOT_FOUND_PT = "Não encontrei isso nas suas importações."

    /** The answer came from the files alone: a question about them, or the retired style. */
    fun answered(style: String?, path: String?): Boolean = path == PATH || style == STYLE

    /** Detailed's line that lets an answer go on from general knowledge: it contradicts the files-only instruction. */
    const val GENERAL_KNOWLEDGE_LINE = "- If the sources don't cover the question, say what is missing first, then answer briefly from general knowledge without citations.\n"
    fun stylePrompt(systemPrompt: String): String = systemPrompt.replace(GENERAL_KNOWLEDGE_LINE, "")

    /** The question asks for a summary (t9 2330 a): "summarize", "summary", "overview", "resuma", "resumo", "em resumo". */
    private val SUMMARY = Regex("""(?<![\p{L}])(?:summari[sz]e|summary|overview|sum up|resum[aeo]|resumir|em resumo|sintetize|panorama)(?![\p{L}])""", RegexOption.IGNORE_CASE)
    fun asksSummary(question: String): Boolean = SUMMARY.containsMatchIn(question)

    /**
     * What a summary of the user's file asks of the model (t9 2330 a): its own words, never the file copied (the F3:
     * "summarize" pasted the blood test, table and all) and the file's numbers as written. What to do with a result's mark
     * is said with the marks (LabRanges.note): said here, a health plan's summary came out tagged "[DENTRO] [ACIMA]" (F3, 31 Dec).
     */
    const val SUMMARY_EN = "This is a request for a summary: write 3 to 5 sentences in your own words; never copy the file or its table. " +
        "Give the file's numbers as it writes them."
    const val SUMMARY_PT = "Isto é um pedido de resumo: escreva de 3 a 5 frases com suas palavras; nunca copie o arquivo ou a tabela. " +
        "Dê os números como o arquivo escreve."

    /** "What's in my files": the files as a whole, not something in them. */
    private val WHATS_IN = Regex("""\b(?:what(?:'s|’s| is| are) in|o que (?:tem|há|ha|está|esta)(?: em| nos?| nas?)?)(?![\p{L}])""", RegexOption.IGNORE_CASE)
    /** The summary looks for something: "what my file says about rent", "a summary of car theft in my housing file", "the exclusions in car.pdf". */
    private val LOOKS_FOR = Regex("""(?<![\p{L}])(?:about|regarding|on|what|says?|said|mentions?|covers?|(?:in|from) (?:my|our|the)|sobre|que|diz|dizem|falam?|mencionam?|(?:em|nos?|nas?) (?:meus?|minhas?)|(?:in|from|em|nos?|nas?) [^\s?]+\.[a-z]{2,8})(?![\p{L}])""", RegexOption.IGNORE_CASE)

    /** A part of the file is named: "my files' flood exclusions", "summarize the exclusions of my insurance file". */
    private val PART_OF = Regex("""\b(?:files?|documents?|docs?|notes?|pdfs?)(?:['’]s|['’])\s+\p{L}|\b(?:summari[sz]e|summary|overview|resum[aeo]|resumir)\s+(?!(?:all|each|both|every)\b)[\p{L}]+\s+(?:.*\s)?(?:of|d[oae]s?) (?:my|our|the|meus?|minhas?)\b""", RegexOption.IGNORE_CASE)

    /**
     * A plain summary of the user's files, with nothing to look for ("Summarize my files"). Offered [NOT_FOUND], the 1.7B
     * models said it with all nine files in the prompt (F3, 31 Dec; 23 of 48 on the desktop). In doubt it is false: the
     * line then stays, which is what keeps a missing fact from being made up.
     */
    fun summaryOfWhole(question: String): Boolean = asksSummary(question) && !PART_OF.containsMatchIn(question) && !LOOKS_FOR.containsMatchIn(WHATS_IN.replace(question, " "))

    /** [prompt] without the line that offers [NOT_FOUND], in either language. */
    fun withoutNotFound(prompt: String): String =
        prompt.replace(RagPure.FILES_ONLY_NOT_FOUND, "").replace(AnswerLanguage.PT_FILES_ONLY_NOT_FOUND, "")

    /** A Labs tool's answer is kept only from a safety card (`safety-*`), as under Deep Research. */
    fun keepsTool(toolId: String): Boolean = toolId.startsWith("safety-")

    /** [base] (the user's or the run's ranking) kept to the user's own files, or to the one [about] names. */
    fun retrieval(base: RetrievalParams = RetrievalParams.DEFAULT, about: FileQuestion = FileQuestion.Files, question: String = ""): RetrievalParams =
        base.copy(ownOnly = true, ownFile = (about as? FileQuestion.Named)?.file, opening = asksSummary(question))

    /**
     * [base] as such a question is sent: whole parts within [contextSize] (the context the model was opened with), the
     * files-only instruction, [notFound] written without the model when nothing is found, and [filesNote], the list of
     * the user's switched-on files (OwnFiles.note).
     */
    fun request(base: AnswerRequest, contextSize: Int, notFound: String = NOT_FOUND, filesNote: String? = null): AnswerRequest =
        base.copy(filesOnly = true, contextSize = contextSize, notFoundText = notFound, filesNote = filesNote)

    /** An answer this long after the not-found line is a real answer, not a sign-off. */
    const val ANSWER_AFTER_HEDGE_CHARS = 40
    private val LEAD = Regex("^(however|but|that said|still|nevertheless|por[ée]m|mas|no entanto|ainda assim|contudo|entretanto)[,:]?\\s+", RegexOption.IGNORE_CASE)
    private val CITATION = Regex("\\[\\d+]")

    /**
     * A small model sometimes opens with [NOT_FOUND] "to be safe" and then answers from the files anyway ("I couldn't find
     * this in your Personal Files. According to your blood test…", F3, Oct 22): one or the other, never both. The line goes
     * only when what follows cites the user's files ([1], [2]…). Without a citation the rest may come from memory, so the
     * line stays as the honest signal; so does a line on its own or with a short sign-off.
     */
    fun dropHedge(answer: String): String {
        val t = answer.trimStart()
        val hedge = listOf(NOT_FOUND, NOT_FOUND_PT).firstOrNull { t.startsWith(it) } ?: return answer
        val rest = t.removePrefix(hedge).trimStart()
        if (rest.length < ANSWER_AFTER_HEDGE_CHARS || !CITATION.containsMatchIn(rest)) return answer
        val body = rest.replaceFirst(LEAD, "")
        return body.replaceFirstChar { it.uppercaseChar() }
    }
}
