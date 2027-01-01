package team.sopa.boar.engine.rag

import java.text.Normalizer

/**
 * What BOAR knows about the user's files as files (Oct 23), for the Personal Files style: which files are switched on,
 * a question that asks about them as a whole ("summarize my files") or names one ("what's in my blood test?"), and a
 * card per long file that a search can match by its outline. All of it comes from the files themselves: names,
 * headings and opening lines, never text a model wrote.
 */
object OwnFiles {
    /** One imported document of a switched-on collection: its file's [name] and how many parts it was cut into. */
    data class File(val docId: String, val name: String, val parts: Int)

    /** A card's chunk id ends with this; its document's own parts end with "-c<n>". */
    const val CARD_SUFFIX = "-card"

    /** The files the prompt lists by name; past it, "and N more". */
    const val NOTE_MAX_FILES = 20

    /** Files whose opening part a question about all of them brings (WholePassages then fits them to the context). */
    const val OVERVIEW_MAX_FILES = 12

    fun isCard(c: Chunk) = c.chunkId.endsWith(CARD_SUFFIX)

    private val MARKS = Regex("\\p{M}+")
    private val WORD = Regex("[a-z0-9]+")

    /** Lower case without accents ("Resumo dos meus Arquivos" → "resumo dos meus arquivos"). */
    private fun fold(s: String) = MARKS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "")

    private const val FILE_NOUNS = "files?|documents?|docs?|notes?|pdfs?|uploads?|arquivos?|documentos?|notas?|anotacoes|anotacao|documentacao"

    /** The user's files as a thing ("my files", "meus arquivos", "the documents I imported"). */
    private val FILES = Regex("\\b($FILE_NOUNS)\\b")

    /** Asking about them as a whole: a summary, an overview, a list, whether one exists, how many. */
    private val WHOLE = Regex(
        "\\b(summari[sz]e|summary|overview|main points|key points|main ideas|what('s| is| are)? in|what do|which|list|" +
            "do i have|how many|tell me about|resum[aoei]\\w*|visao geral|pontos principais|principais pontos|ideias principais|" +
            "o que (tem|ha|esta|dizem|diz)|quais|liste|listar|tenho (algum|alguma|um|uma)|quantos|quantas|fale sobre)\\b",
    )

    /**
     * A question about the user's files as a whole, which no single passage is close to: "What are the main points of my
     * files?", "Do I have a medical file?", "Resuma meus arquivos". Its passages are then each file's opening part.
     */
    fun aboutTheFiles(question: String): Boolean {
        val q = fold(question)
        return FILES.containsMatchIn(q) && WHOLE.containsMatchIn(q)
    }

    /** Words a file name shares with any question: they never name a file by themselves. */
    private val GENERIC = setOf(
        "the", "and", "for", "file", "files", "note", "notes", "doc", "docs", "document", "documents", "my", "new", "copy", "final", "draft",
        "txt", "pdf", "csv", "json", "md", "markdown", "arquivo", "arquivos", "nota", "notas", "documento", "documentos", "meu", "minha",
    )

    private fun stem(w: String) = if (w.length > 3 && w.endsWith("s")) w.dropLast(1) else w

    /** A file name's words that can name it: letters, three or more, not [GENERIC]. */
    private fun nameWords(name: String): Set<String> =
        WORD.findAll(fold(name.substringBeforeLast('.'))).map { it.value }.filter { it.length >= 3 && it.any(Char::isLetter) && it !in GENERIC }.map(::stem).toSet()

    /**
     * The one file the question names: every naming word of a file name with one or two of them ("blood-test-2026.txt"
     * by "blood test"), at least two of a longer name's. None when no file or two different files do ("compare my car
     * insurance with the trip plan"); then the search runs on all the files as before. A file that is a list of documents (JSON) is several [File]s with one name: the caller
     * searches all of them ([docsOf]).
     */
    fun named(question: String, files: List<File>): File? {
        val words = WORD.findAll(fold(question)).map { stem(it.value) }.toSet()
        val scored = files.distinctBy { it.name }.mapNotNull { f ->
            val name = nameWords(f.name)
            val hit = name.count { it in words }
            val enough = if (name.size <= 2) name.isNotEmpty() && hit == name.size else hit >= 2
            if (enough) f to hit else null
        }
        return scored.singleOrNull()?.first
    }

    /**
     * The one file [phrase] names, when the question already says it is about a file ("my housing file"): the file with the
     * most of its name's words, one being enough ("housing-summary-plain-text.txt"). None on a tie.
     */
    fun namedBy(phrase: String, files: List<File>): File? {
        val words = WORD.findAll(fold(phrase)).map { stem(it.value) }.toSet()
        val hits = files.distinctBy { it.name }.map { f -> f to nameWords(f.name).count { it in words } }.filter { it.second > 0 }
        val most = hits.maxOfOrNull { it.second } ?: return null
        return hits.filter { it.second == most }.singleOrNull()?.first
    }

    /** Every document of [file]'s file: one, or each of a JSON list's. */
    fun docsOf(file: File, files: List<File>): List<String> = files.filter { it.name == file.name }.map { it.docId }

    /** The prompt's line naming the switched-on files, or null without any. */
    fun note(files: List<File>): String? {
        val names = files.map { it.name }.distinct()
        if (names.isEmpty()) return null
        val shown = names.take(NOTE_MAX_FILES).joinToString("; ")
        val more = if (names.size > NOTE_MAX_FILES) "; and ${names.size - NOTE_MAX_FILES} more" else ""
        return "The user's imported files (${names.size}): $shown$more."
    }

    /** Section titles in the prompt's note: this many characters at most. */
    private const val NOTE_SECTION_CHARS = 500
    private val SECTIONS = Regex("^Sections: (.+)\\.$", RegexOption.MULTILINE)

    /** The prompt's line for a question on one [file]: its name, and its section titles from its [card] when it has them. */
    fun noteOn(file: File, card: String?): String {
        val titles = card?.let { SECTIONS.find(it)?.groupValues?.get(1) }?.split("; ").orEmpty()
        var used = 0
        val shown = titles.takeWhile { used += it.length + 2; used <= NOTE_SECTION_CHARS }
        val sections = if (shown.isEmpty()) "" else " Its sections: ${shown.joinToString("; ")}."
        return "The question is about the user's imported file ${file.name}.$sections"
    }

    private val HEADING = Regex("^#{1,3} +(.+)$")
    private val SPACE = Regex("\\s+")

    /** How the card says the file's kind. */
    private fun kind(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "Markdown"
        "pdf" -> "PDF"
        "csv" -> "spreadsheet (CSV)"
        "json" -> "JSON"
        else -> "text"
    }

    /**
     * A card for one long document (cut into more than one part): its file, kind, size and part count, its Markdown
     * headings as an outline, and how it starts. A search matches the file as a whole by it, where one part each is
     * only a slice. A one-part document has no card: its part already is the whole file. [size] is formatted by the caller.
     */
    fun card(docId: String, collectionId: String, title: String, fileName: String, body: String, parts: Int, size: String): Chunk? {
        if (parts <= 1) return null
        val headings = body.lineSequence().mapNotNull { HEADING.find(it.trim())?.groupValues?.get(1)?.trim() }.distinct().take(15).toList()
        val start = SPACE.replace(body.trim(), " ").take(300)
        val text = buildString {
            append("File: ").append(fileName).append(" (").append(kind(fileName)).append(", ").append(size).append(", ").append(parts).append(" parts).")
            if (headings.isNotEmpty()) append("\nSections: ").append(headings.joinToString("; ")).append('.')
            append("\nStarts: ").append(start).append(if (body.trim().length > 300) "…" else "")
        }
        return Chunk("$docId$CARD_SUFFIX", docId, "$title (about this file)", text, source = fileName, collectionId = collectionId)
    }

    /**
     * An overview's passages: up to [hits] of what the search found (cards left out: the file's own opening says more),
     * then [openings] (each file's opening part) for every file those hits don't cover, up to [limit] in all. Each file
     * gets its opening before a second hit from any file does.
     */
    fun withOpenings(found: List<Chunk>, openings: List<Chunk>, hits: Int, limit: Int): List<Chunk> {
        val first = found.filter { !isCard(it) }.take(hits)
        val docs = first.map { it.docId }.toHashSet()
        return (first + openings.filter { it.docId !in docs }).distinctBy { it.chunkId }.take(limit)
    }

    /** A card is there to find its file: once a part of the same file is among the passages, it only repeats it. */
    /**
     * [found] with [part] in the last of its [topK] places (after them all when there are fewer). What the search keeps past
     * [topK] (an action question's lay sources) stays.
     */
    fun withPlace(found: List<Chunk>, part: Chunk, topK: Int): List<Chunk> =
        if (found.size < topK) found + part else found.take(topK - 1) + part + found.drop(topK)

    /**
     * [found] with [best], a part of the user's files, in it: in its own file's card's place (the part covers the card,
     * dropCoveredCards), else a weaker part of the same import's place (part 1 of a trip came in by the usual search and
     * kept part 2, the flight number, out: OwnFilesProbe, 12 Dec), else the last of the [topK] places ([withPlace]).
     * Each takes a place where it is, so what the search keeps past [topK] stays. Another import's part stays.
     */
    fun place(found: List<Chunk>, best: Chunk, topK: Int): List<Chunk> {
        if (found.take(topK).any { it.chunkId == best.chunkId }) return found
        // Past the [topK] places (a caller that keeps the first half of a longer list): it moves into them.
        val rest = found.filter { it.chunkId != best.chunkId }
        val card = rest.indexOfFirst { isCard(it) && it.docId == best.docId }
        if (card in 0 until topK) return rest.toMutableList().also { it[card] = best }
        val weaker = rest.take(topK).indexOfLast { it.collectionId == best.collectionId && !isCard(it) }
        if (weaker >= 0) return rest.toMutableList().also { it[weaker] = best }
        return withPlace(rest, best, topK)
    }

    /** A fact about the user, which no library has: "What am I allergic to?", "When was I born?", "Qual é o meu tipo sanguíneo?". */
    private val OWN_FACT = Regex(
        "^\\W*(?:(?:what|which|who|when|where|how much|how many)(?:'s|s)?\\b.{0,40}?\\b(?:my|am i|was i|were we|do i have|did i)\\b|" +
            "(?:a |de |em |com )?(?:que|qual|quais|quem|quando|onde|quanto|quantos|quantas)\\b.{0,40}?\\b(?:meus?|minhas?|eu (?:sou|tenho|tomo|nasci|fiz|paguei|pago)|nasci)\\b)",
    )
    /** Asks what to do, not what is. */
    private val ADVICE = Regex("\\b(?:should|can|could|would|do about|devo|posso|deveria|o que (?:eu )?faco|fazer)\\b")

    fun asksOwnFact(question: String): Boolean = fold(question).let { OWN_FACT.containsMatchIn(it) && !ADVICE.containsMatchIn(it) }

    /** [found] with [second], a part of another file than the one [place] put in, in the last library passage's place. */
    fun placeSecond(found: List<Chunk>, second: Chunk, topK: Int): List<Chunk> {
        if (found.take(topK).any { fileOf(it) == fileOf(second) && !isCard(it) }) return found
        val rest = found.filter { it.chunkId != second.chunkId }
        // Its own file's card says only which file it is: the part takes its place, as in [place].
        val card = rest.take(topK).indexOfFirst { isCard(it) && it.docId == second.docId }
        if (card >= 0) return rest.toMutableList().also { it[card] = second }
        if (rest.size < topK) return rest + second
        val at = rest.take(topK).indexOfLast { it.collectionId == null }
        return if (at < 0) found else rest.toMutableList().also { it[at] = second }
    }

    private val PART = Regex(" \\((?:part \\d+/\\d+|about this file)\\)$")
    /** The file a part is from: its import and its title without the part's number. */
    fun fileOf(c: Chunk): Pair<String?, String> = c.collectionId to c.title.replace(PART, "")

    fun dropCoveredCards(chunks: List<Chunk>): List<Chunk> {
        val withPart = chunks.filter { !isCard(it) }.map { it.docId }.toHashSet()
        return chunks.filter { !isCard(it) || it.docId !in withPart }
    }
}
