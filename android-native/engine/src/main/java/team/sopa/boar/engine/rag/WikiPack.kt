package team.sopa.boar.engine.rag

import team.sopa.boar.engine.db.SqlDatabase
import team.sopa.boar.engine.db.Zstd
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10

/**
 * Search over a large knowledge pack (format 2, built by scripts/build-wiki-pack.mjs): Wikipedia, Wikivoyage and
 * other sources' text in zstd blocks, a contentless FTS5 index, redirects and per-article popularity. Port of
 * src/rag/wikiPack.ts; outputs match it (golden tests).
 *
 * The retrieval design is derived from AndroidLM's Corpus.kt / rag.py (https://github.com/Phineas1500/AndroidLM,
 * Apache-2.0; see android-native/NOTICE): rarest-first query stems with a df cut, whole-index BM25 with a title-column
 * weight and a popularity prior, titles resolved through redirects, and per-article passages (lead + best sections).
 * BOAR's additions: title candidates taken from the question itself, action/explain/travel handling, lay sources.
 */

enum class PackSource { ENWIKI, ENWIKIVOYAGE, ENWIKIBOOKS, APPROPEDIA, USGOV, EIPS, ETHSPECS, ETHEREUMORG, BIPS, PTWIKI, WIKISOURCE, LAWTEXT, REFERENCE;
    /** The id the TS uses ("enwiki", "enwikivoyage", …). */
    val key: String get() = name.lowercase()
}

data class Stem(val stem: String, val idf: Double)

/** A ranked BM25 chunk before its text is read. */
data class Candidate(val chunkId: Long, val articleId: Long, val start: Int, val end: Int, val score: Double)

data class PackArticle(
    val id: Long, val title: String, val source: PackSource, val views: Long, val text: String, val url: String? = null, val license: String? = null,
    /** article_meta.attribution: the authors to credit (Stack Exchange-style packs), when the pack has that column. */
    val attribution: String? = null,
)

data class PackHit(
    val articleId: Long,
    val chunkId: Long,
    val title: String,
    /** Heading path of the passage ("History > Early years"), "" for the lead. */
    val section: String,
    val text: String,
    val start: Int,
    val end: Int,
    val score: Double,
    /** "title": named by the question; "bm25": whole-index keyword hit; "meaning": found by its lead vector alone. */
    val via: String,
    val source: PackSource,
    val views: Long,
    val lead: Boolean,
    /** The passage tells what to do (Treatment, First aid, During an earthquake…). */
    val action: Boolean,
    val url: String? = null,
    val license: String? = null,
    val attribution: String? = null,
)

data class PackSearchOptions(
    val titles: List<String> = emptyList(),
    val k: Int = 6,
    val action: Boolean? = null,
    val explain: Boolean? = null,
    val minHits: Int = 2,
    val queryVec: FloatArray? = null,
    val expand: ((String) -> List<String>)? = null,
    /** A keyword hit is kept on its article's lead similarity alone at this cosine (the search model's). */
    val semanticKeep: Double = WikiPackText.SEMANTIC_KEEP,
    /**
     * The search model's meaning floor for this pack's lead vectors (SearchModelFloors.packMeaningFloor). Set, and with
     * [queryVec] and lead vectors in the pack: the articles whose lead is closest to the question are a candidate list of
     * their own, merged with the keyword shortlist by reciprocal rank, and a keyword hit under the floor is dropped.
     * Null: keyword candidates only, as before.
     */
    val meaningFloor: Double? = null,
)

data class PackTuning(
    /** bm25() column weights: title, section heading, body. */
    val weights: List<Double> = listOf(2.0, 1.0, 1.0),
    /** Popularity prior: + prior × log10(1 + monthly views). */
    val prior: Double = 0.5,
    /** Null: from the pack's size (WikiPackText.namedMinShare). */
    val namedMinShare: Double? = null,
    val pool: Int = 80,
    val semanticWeight: Double = 0.0,
)

/** The pure helpers of wikiPack.ts. */
object WikiPackText {
    const val NAMED_MIN_SHARE = 0.5
    /** The gate for packs this small or smaller (a 49 K-article Encyclopedia core, a topic pack). */
    const val NAMED_MIN_SHARE_SMALL = 0.15
    /** Packs up to here use [NAMED_MIN_SHARE_SMALL]; from [NAMED_SHARE_FULL_ARTICLES] up, [NAMED_MIN_SHARE]. */
    const val NAMED_SHARE_SMALL_ARTICLES = 50_000L
    const val NAMED_SHARE_FULL_ARTICLES = 1_000_000L

    /**
     * The share of the question's weight a title it names must hold to count as named, for a pack of [articles].
     * The gate keeps everyday words that happen to be titles out ("Quick", "Main" and "Overview" are all articles in a
     * whole Wikipedia), so the fixed 0.5 was set on full-Wikipedia packs (millions of titles). A 49 K-article pack has
     * few such titles, and its idf makes ordinary words weigh more, so 0.5 drops real names ("Singapore" holds 0.22 of
     * "Give me a quick overview of Singapore…"). Measured on the Encyclopedia core (2 Dec 2026): 0.10–0.15 best, 0.5
     * loses 15 of 48 named articles. Between the two sizes the gate grows with log(articles).
     */
    fun namedMinShare(articles: Long): Double = when {
        articles >= NAMED_SHARE_FULL_ARTICLES -> NAMED_MIN_SHARE
        articles <= NAMED_SHARE_SMALL_ARTICLES -> NAMED_MIN_SHARE_SMALL
        else -> NAMED_MIN_SHARE_SMALL + (NAMED_MIN_SHARE - NAMED_MIN_SHARE_SMALL) *
            ln(articles.toDouble() / NAMED_SHARE_SMALL_ARTICLES) / ln(NAMED_SHARE_FULL_ARTICLES.toDouble() / NAMED_SHARE_SMALL_ARTICLES)
    }
    const val SEMANTIC_KEEP = 0.7
    const val LONG_TAIL_VIEWS = 5000
    private const val STEPS_SHARE = 0.35

    // JavaScript /i also folds non-ASCII letters ("Água"), so these use (?iu). JS $ without /m is end of input: \z.
    private const val B0 = Js.B0
    private const val B1 = Js.B1
    private const val S = Js.WS

    val ACTION_INTENT = Regex(
        "(?iu)$B0(what (do|should|can|must) (i|we|you) do|what to do|how (do|can|should) (i|we|you) (treat|stop|help|survive|make|purify|disinfect|respond|care)|" +
            "how to (treat|stop|help|survive|make|purify|disinfect)|treat(ing|ment)?|first aid|stop (a|the)?$S*[A-Za-z0-9_]*$S*(bleed|nosebleed)|" +
            "o que (eu )?(fa[cç]o|fazer|devo fazer)|como (tratar|parar|socorrer|fa[cç]o|agir|purificar|tornar)|primeiros socorros|socorr|" +
            "$B0(stop|treat|first aid)$S*[?.!]*\\z)",
    )
    val ACTION_SECTION = Regex(
        "(?iu)$B0(treatment|treating|first aid|management|what to do|during|after|immediate|emergency (care|treatment|response)|how to|steps|response|" +
            "survival|purification|disinfection|rescue|resuscitation|tratamento|primeiros socorros|o que fazer)$B1",
    )
    val BACKGROUND_SECTION = Regex(
        "(?iu)$B0(prevent(ion|ing)?|signs?|symptoms?|epidemiology|history|causes?|pathophysiology|diagnosis|society|culture|research|etymology|statistics|" +
            "by country|quality by|in (fiction|popular culture)|terminology|classification|see also|preparation|preparedness|prepare|before|forecast[A-Za-z0-9_]*|" +
            "predict[A-Za-z0-9_]*|regulation|testing)$B1",
    )
    private val IMPERATIVE = Regex(
        "(?iu)^(?:[\"“]?)(do not|don't|never|always|stay|get|keep|move|go|drop|cover|hold|take|call|apply|remove|cool|wash|press|pinch|lean|lie|sit|stand|put|" +
            "place|use|avoid|check|turn|open|close|leave|seek|shelter|protect|stop|drink|boil|rinse|elevate|raise|loosen|wrap|clean|find|look|listen|help|give|" +
            "try|watch|wait|walk|run|crawl|follow|make|bring|carry|tie|immobili[sz]e|monitor|reassure|if [^,]{1,60}, (?:do not|don't|stay|get|keep|move|go|drop|" +
            "cover|hold|take|call|leave|use|stop))$B1",
    )
    private val SENTENCE_SPLIT = Regex("(?<=[.!?])$S+|\\n+")
    private val BULLET = Regex("^[-*•\\d.)$S]+".replace("$S", "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"))

    fun instructionShare(text: String): Double {
        val sentences = text.split(SENTENCE_SPLIT).map { Js.trim(it.replace(BULLET, "")) }.filter { it.length > 3 }
        return if (sentences.isEmpty()) 0.0 else sentences.count { IMPERATIVE.containsMatchIn(it) }.toDouble() / sentences.size
    }

    /** Sections grouped by top heading, groups by best score; a section before its own subsections. */
    fun <T> stepsFirst(items: List<T>, score: (T) -> Double, sectionOf: (T) -> String): List<T> {
        fun top(x: T) = sectionOf(x).split(" > ")[0]
        val best = HashMap<String, Double>()
        for (x in items) best[top(x)] = maxOf(best[top(x)] ?: Double.NEGATIVE_INFINITY, score(x))
        val byScore = items.sortedWith(compareByDescending<T> { best[top(it)]!! }.thenByDescending { score(it) })
        val out = ArrayList<T>()
        for (x in byScore) {
            val path = sectionOf(x).split(" > ")
            for (d in 1 until path.size) {
                val anc = byScore.firstOrNull { sectionOf(it) == path.subList(0, d).joinToString(" > ") }
                if (anc != null && anc !in out) out += anc
            }
            if (x !in out) out += x
        }
        return out
    }

    val LAY_SOURCES = setOf(PackSource.ENWIKIBOOKS, PackSource.USGOV, PackSource.ENWIKIVOYAGE)

    fun isActionPassage(section: String, text: String): Boolean {
        val kind = sectionKind(section)
        return kind.startsWith("action") || (kind == "other" && instructionShare(text) >= STEPS_SHARE)
    }

    fun sectionKind(section: String): String {
        val path = section.split(" > ")
        val leaf = path.last()
        if (BACKGROUND_SECTION.containsMatchIn(leaf)) return "background"
        if (ACTION_SECTION.containsMatchIn(leaf)) return "action"
        val parents = path.dropLast(1).joinToString(" > ")
        if (ACTION_SECTION.containsMatchIn(parents)) return "action-sub"
        return if (BACKGROUND_SECTION.containsMatchIn(parents)) "background" else "other"
    }

    val TRAVEL_INTENT = Regex(
        "(?iu)$B0(visit|visiting|things to (see|do)|what (can|should) (i|we) (see|do)|see and do|travel|trip|get (to|there|around)|getting (to|around)|stay|hotel|" +
            "hostel|eat|restaurants?|sights?|tourists?|itinerary|by (train|bus|car|ferry)|airport)$B1",
    )
    private val TRAVEL_PRACTICAL = Regex(
        "(?iu)$B0(plugs?|plug types?|voltage|what currency|currency (is )?used|atms?|pay (by|with) (a )?card|tipping|tap water|drinking water|emergency numbers?|" +
            "visas?|driving licen[cs]e|drive on the (left|right)|ride-?hailing|say .+ in|phrasebook|best time to (visit|go|travel)|tomadas?|voltagem|moeda|" +
            "pagar com cart[aã]o|gorjetas?|[aá]gua da torneira|preciso de visto|visto de turista|como (se )?diz|melhor [eé]poca para)$B1",
    )
    private val TRIP_INTENT = Regex(
        "(?iu)$B0(visit|visiting|things to (see|do)|see and do|get (to|there|around)|getting (to|around)|hotels?|hostels?|airports?|tourists?|itinerary|sightseeing)$B1",
    )

    fun isTravelQuestion(query: String) = TRIP_INTENT.containsMatchIn(query) || TRAVEL_PRACTICAL.containsMatchIn(query)

    internal val ORIGIN_CUE = Regex(
        "(?iu)$B0(from|live in|living in|lives in|resident of|citizens? of|passport holders? of|compared (to|with)|saindo de|vindo de|partindo de|morando em|" +
            "moro em|cidad[ãa]os? d[aeo]s?|comparad[oa] (a|com))$S+(the$S+|a$S+|an$S+|o$S+|os$S+|as$S+)?\\z",
    )
    internal val PLACE_CUE = Regex(
        "(?iu)$B0(in|to|for|at|around|near|into|across|visit|visiting|does|do|is|are|em|para|pra|no|na|nos|nas|[àa]|ao|aos|[àa]s|visitar|conhecer)$S+" +
            "(the$S+|a$S+|an$S+|o$S+|os$S+|as$S+)?\\z",
    )
    internal val QUESTION_WORDS = setOf(
        "what", "when", "where", "why", "how", "who", "which", "whose", "is", "are", "can", "do", "does", "did", "should", "tell",
        "como", "quando", "onde", "porque", "por", "qual", "quais", "quem", "quanto", "quantos", "o", "a", "os", "as", "é", "existe",
    )
    internal val FOREIGN_FUNCTION_WORDS = ("o os a as um uma uns umas de do da dos das em no na nos nas num numa por para com sem que como qual quais quando onde " +
        "porque se ao aos el la los las un una del al en con por para que como cual cuando donde es son y e ou").split(" ").toSet()
    internal val ACTION_WORDS = setOf("stop", "treat", "help", "first", "aid", "handl", "respond", "surviv")
    internal val STOPWORDS = ("a about above after again against all also am an and any are as at be because been before being below " +
        "between both but by can could compare comparison describe did difference differences do does doing down " +
        "during each explain few for from further give had has have having he her here hers him his how i if in " +
        "into is it its itself just know like me mean means more most much my no nor not now of off on once only " +
        "or other our out over own please same she should show so some such summarize tell than that the their " +
        "them then there these they this those through to too under until up us very versus vs was we were what " +
        "when where which while who whom whose why will with would you your").split(" ").toSet()

    private val HEADING = Regex("(?m)^(#{1,6})$S+(.*)$")

    private data class Heading(val at: Int, val level: Int, val titleAt: Int, val lineEnd: Int, val title: String)
    private var headingsText: String? = null
    private var headingsCache: List<Heading> = emptyList()

    @Synchronized private fun headingsOf(text: String): List<Heading> {
        if (text === headingsText || text == headingsText) return headingsCache
        val out = HEADING.findAll(text).map { m ->
            val lineEnd = m.range.first + m.value.length
            Heading(m.range.first, m.groupValues[1].length, lineEnd - m.groupValues[2].length, lineEnd, m.groupValues[2])
        }.toList()
        headingsText = text
        headingsCache = out
        return out
    }

    /** Heading path in force at offset [start] (chunks store offsets only). */
    fun sectionAt(text: String, start: Int): String {
        val path = ArrayList<String>()
        for (h in headingsOf(text)) {
            if (h.at >= start) break
            while (path.size > h.level - 1) path.removeAt(path.size - 1)
            while (path.size < h.level - 1) path += ""
            path += Js.trim(if (h.lineEnd > start) text.substring(h.titleAt, start) else h.title)
        }
        return path.drop(1).filter { it.isNotEmpty() }.joinToString(" > ")
    }

    /** FTS5 term for a stem; a stem ending in "i" (porter's y) matches as a prefix of the stem without it. */
    fun matchTerm(stem: String): String {
        fun q(t: String) = "\"" + t.replace("\"", "\"\"") + "\""
        return if (stem.endsWith("i") && stem.length > 4) q(stem.dropLast(1)) + "*" else q(stem)
    }

    fun prefixOf(stem: String): String = if (stem.endsWith("i") && stem.length > 3) stem.dropLast(1) else stem

    /** JavaScript /[\p{L}\p{N}]/u on one UTF-16 unit (a lone surrogate never matches). */
    internal fun isWordChar(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER, Character.OTHER_LETTER,
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

    fun countAtBoundary(prefix: String, text: String, firstOnly: Boolean = false): Int {
        var n = 0
        var i = text.indexOf(prefix)
        while (i >= 0) {
            if (!(i > 0 && isWordChar(text[i - 1]))) {
                n++
                if (firstOnly) break
            }
            i = text.indexOf(prefix, i + 1)
        }
        return n
    }

    private val WORDS = Regex("[\\p{L}\\p{N}]+")

    fun nearDuplicate(a: String, b: String, threshold: Double = 0.5): Boolean = nearDuplicate(shingles(a), shingles(b), threshold)

    /** A text's word 5-grams, the sets [nearDuplicate] compares (a search computes each passage's once). */
    fun shingles(t: String): Set<String> {
        val w = WORDS.findAll(t.lowercase()).map { it.value }.toList()
        return (0..w.size - 5).map { w.subList(it, it + 5).joinToString(" ") }.toHashSet()
    }

    /** [nearDuplicate] on 5-gram sets from [shingles]. */
    fun nearDuplicate(ga: Set<String>, gb: Set<String>, threshold: Double = 0.5): Boolean {
        if (ga.isEmpty() || gb.isEmpty()) return false
        val both = ga.count { it in gb }
        return both.toDouble() / (ga.size + gb.size - both) >= threshold
    }

    fun coverage(text: String, stems: List<Stem>): Double {
        val low = text.lowercase()
        val total = stems.sumOf { it.idf }.let { if (it == 0.0) 1.0 else it }
        return stems.filter { countAtBoundary(prefixOf(it.stem), low, true) > 0 }.sumOf { it.idf } / total
    }

    private val CAND_WORD = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}'’.-]*")
    private val TRAIL = Regex("[.'’-]+$")

    /** Word n-grams of the question that could be article titles, longest first. */
    fun titleCandidates(query: String, maxLen: Int = 5): List<String> {
        val clean = CAND_WORD.findAll(query).map { it.value.replace(TRAIL, "") }.toList()
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (len in minOf(maxLen, clean.size) downTo 1) {
            for (i in 0..clean.size - len) {
                val gram = clean.subList(i, i + len)
                if (gram[0].lowercase() in STOPWORDS || gram[len - 1].lowercase() in STOPWORDS) continue
                if (gram.all { it.lowercase() in STOPWORDS }) continue
                val title = gram.joinToString(" ")
                if (seen.add(title.lowercase())) out += title
            }
        }
        return out
    }

    private val IES = Regex("(?i)ies$")
    private val PLURAL = Regex("(?i)[^s]s$")
    internal fun singularTitle(title: String): String? = when {
        IES.containsMatchIn(title) -> title.replace(IES, "y")
        PLURAL.containsMatchIn(title) && title.length > 4 -> title.dropLast(1)
        else -> null
    }

    /** JavaScript Math.round. */
    internal fun jsRound2(x: Double) = floor(x * 100 + 0.5) / 100
}

/** A format-2 pack, opened on an SqlDatabase. Calls are synchronous; run them off the main thread. */
class WikiPack private constructor(
    private val db: SqlDatabase,
    private val zstd: Zstd,
    val meta: Map<String, String>,
    private val nIndexed: Double,
    private val hasRedirects: Boolean,
    private val hasDf: Boolean,
    private val hasMeta: Boolean,
    /** Sources besides Wikipedia and Wikivoyage in a multi-source pack: their titles count as names too. */
    private val topicSources: List<PackSource>,
    /** The pack's Wikipedia: pt.wikipedia for a Portuguese pack (meta.language "pt"), else en.wikipedia. */
    val wikiSource: PackSource = PackSource.ENWIKI,
    /** Articles in the pack: the named-title gate scales with it. */
    val articleCount: Long = 0,
    private val hasLeadVecs: Boolean = false,
    /** The pack stores a vector for every passage (chunk_vecs, the builder's --chunk-vecs). */
    private val hasChunkVecs: Boolean = false,
    private val leadCacheDir: java.io.File? = null,
    private val leadHeapMax: Long = LEAD_HEAP_MAX,
    private val leadPage: Int = LEAD_PAGE,
    /** Native int8 dot products for the lead scan (the app's); null scans in Kotlin. */
    private val leadDots: LeadScan.LeadDots? = null,
) {
    // Thread safety: every entry point below that reads the pack is @Synchronized on the pack. Its caches are plain maps
    // and its tokenizing table (temp.qtok) is one per connection, so two threads must never be inside at once: the chat
    // and the startup warm-up, or the eval runner, which searches through the app's open packs (the F3's heap, Dec 11).
    /** The lead vectors are mapped from a cache file (over [leadHeapMax]), not held in the heap. */
    val leadsMapped: Boolean get() = leadMatrix?.array == null && leadMatrix != null

    /** Cache files written by this pack (tests: a second open of the same pack writes none). */
    @Volatile var leadCacheWrites = 0
        private set

    var tuning = PackTuning()
    private val blocks = lru<Long, ByteArray>(16)
    private val articles = lru<Long, PackArticle>(16)
    private val resolved = lru<String, Long?>(512)
    private val resolvedKeys = HashSet<String>()

    data class Result(val hits: List<PackHit>, val stems: List<Stem>)

    /**
     * [stem, idf] for the content words of [text], stemmed by FTS5 itself. Remembered per text: a search asks for the same
     * words' stems again and again (the question, each title candidate twice, the English-names pass's query and its
     * titles, which are the same text), and each ask is a few statements on the pack. The pack is read-only.
     */
    @Synchronized fun stems(text: String): List<Stem> {
        synchronized(stemsMemo) { stemsMemo[text] }?.let { return it }
        return stemsOf(text).also { synchronized(stemsMemo) { stemsMemo[text] = it } }
    }

    private val stemsMemo = lru<String, List<Stem>>(256)

    private fun stemsOf(text: String): List<Stem> =
        termDocs(text).mapNotNull { (term, doc) -> if (doc != null && doc > 0) Stem(term, ln(nIndexed / doc)) else null }

    /** FTS5's terms for the content words of [text], each with its passage count (null: none). Remembered per text. */
    private fun termDocs(text: String): List<Pair<String, Long?>> {
        synchronized(termsMemo) { termsMemo[text] }?.let { return it }
        val words = Regex("[\\p{L}\\p{N}]+").findAll(text.lowercase()).map { it.value }.filter { it.length > 1 && it !in WikiPackText.STOPWORDS }.toList()
        if (words.isEmpty()) return emptyList()
        db.execute("DELETE FROM temp.qtok")
        db.execute("INSERT INTO temp.qtok (x) VALUES (?)", listOf(words.joinToString(" ")))
        val terms = db.query("SELECT term FROM temp.qtok_v") { it.string(0)!! }
        val out = terms.map { term -> term to docCount(term) }
        synchronized(termsMemo) { termsMemo[text] = out }
        return out
    }

    /** Passages holding FTS5 [term] (the df table for frequent terms, else the index), or null: none. */
    private fun docCount(term: String): Long? =
        (if (hasDf) db.query("SELECT doc FROM df WHERE term = ?", listOf(term)) { it.long(0) }.firstOrNull() else null)
            ?: db.query("SELECT doc FROM temp.fts_v WHERE term = ?", listOf(term)) { it.long(0) }.firstOrNull()

    private val termsMemo = lru<String, List<Pair<String, Long?>>>(256)

    /**
     * The words of [text] no passage of this pack has (FTS5's own terms, so stemmed and without accents; numbers alone
     * aside): "Glamsterveld", "pluronium". NothingRelevant's signal.
     */
    /** Passages holding [word] (FTS5's term for it, so stemmed): the largest count among its terms, 0 for none. */
    @Synchronized fun passageCount(word: String): Long = termDocs(word).maxOfOrNull { it.second ?: 0L } ?: 0L

    /** Passages in the keyword index (meta.indexedChunks). */
    val indexedPassages: Long get() = nIndexed.toLong()

    @Synchronized fun unknownTerms(text: String): List<String> =
        termDocs(text).filter { (term, doc) -> (doc == null || doc <= 0) && !term.all { it.isDigit() } }.map { it.first }

    /**
     * Some passage of this pack has one of [words] (FTS5's terms for them, so stemmed and without accents): RealWords'
     * check that "cozinhei" is a form of "cozinhar". Not remembered, one tokenizing statement for all, stops at the first.
     */
    @Synchronized fun hasAnyWord(words: Collection<String>): Boolean {
        val ws = words.map { it.lowercase() }.filter { it.isNotEmpty() && WORD_ONLY.matches(it) }
        if (ws.isEmpty()) return false
        db.execute("DELETE FROM temp.qtok")
        db.execute("INSERT INTO temp.qtok (x) VALUES (?)", listOf(ws.joinToString(" ")))
        val terms = db.query("SELECT term FROM temp.qtok_v") { it.string(0)!! }
        return terms.any { (docCount(it) ?: 0) > 0 }
    }

    private val WORD_ONLY = Regex("[\\p{L}\\p{N}]+")

    /** FTS5's terms for one [word] (none for an empty or non-word one), not remembered: NothingRelevant maps its unknown terms back to the question's words. */
    @Synchronized fun termsOf(word: String): List<String> {
        val w = word.lowercase()
        if (w.isEmpty() || !WORD_ONLY.matches(w)) return emptyList()
        db.execute("DELETE FROM temp.qtok")
        db.execute("INSERT INTO temp.qtok (x) VALUES (?)", listOf(w))
        return db.query("SELECT term FROM temp.qtok_v") { it.string(0)!! }
    }

    /** Rarest-first stems, dropping those in more than [maxDf] of chunks while [keepMin] rarer ones remain. */
    fun queryTerms(stems: List<Stem>, maxDf: Double = 0.02, keepMin: Int = 3): List<String> {
        val ranked = stems.sortedByDescending { it.idf }
        val kept = ranked.filter { it.idf >= ln(1 / maxDf) }.map { it.stem }
        return if (kept.size >= keepMin) kept else ranked.take(keepMin).map { it.stem }
    }

    private fun block(id: Long): ByteArray = blocks[id] ?: run {
        val z = SearchTiming.time("pack.blockRead") { db.query("SELECT zdata FROM blocks WHERE id = ?", listOf(id)) { it.blob(0)!! }.firstOrNull() }
            ?: throw IllegalStateException("pack block $id missing")
        SearchTiming.time("pack.blockUnzip") { zstd.decompress(z) }.also { blocks[id] = it }
    }

    /** article_meta has an attribution column (authors to credit, e.g. Stack Exchange Q&A packs; licence audit, Dec 5). */
    private val hasAttribution: Boolean by lazy {
        hasMeta && runCatching { db.query("SELECT name FROM pragma_table_info('article_meta')") { it.string(0) }.contains("attribution") }.getOrDefault(false)
    }

    @Synchronized fun article(id: Long): PackArticle = articles[id] ?: SearchTiming.time("pack.article") {
        data class Row(val title: String, val source: Int, val views: Long, val blockId: Long, val off: Int, val len: Int)
        val a = db.query("SELECT title, source, views, block_id, off, len FROM articles WHERE id = ?", listOf(id)) {
            Row(it.string(0)!!, it.long(1).toInt(), it.long(2), it.long(3), it.long(4).toInt(), it.long(5).toInt())
        }.firstOrNull() ?: throw IllegalStateException("pack article $id missing")
        val text = String(block(a.blockId), a.off, a.len, Charsets.UTF_8)
        val m = if (hasMeta) db.query("SELECT url, license${if (hasAttribution) ", attribution" else ""} FROM article_meta WHERE article_id = ?", listOf(id)) {
            Triple(it.string(0), it.string(1), if (hasAttribution) it.string(2) else null)
        }.firstOrNull() else null
        PackArticle(id, a.title, SOURCES.getOrElse(a.source) { PackSource.ENWIKI }, a.views, text, m?.first?.takeIf { it.isNotEmpty() }, m?.second?.takeIf { it.isNotEmpty() },
            m?.third?.trim()?.takeIf { it.isNotEmpty() })
            .also { articles[id] = it }
    }

    /** Article id for a title: exact (case-insensitive), then redirects, then (fuzzy) a title search. */
    @Synchronized fun resolveTitle(title: String, fuzzy: Boolean = true, source: PackSource = wikiSource): Long? {
        val key = "${if (fuzzy) "f" else "x"}:${source.key}:$title"
        if (key in resolvedKeys && resolved.containsKey(key)) return resolved[key]
        val src = SOURCES.indexOf(source)
        var id = db.query("SELECT id FROM articles WHERE title = ? COLLATE NOCASE AND source = ? ORDER BY views DESC LIMIT 1", listOf(title, src)) { it.long(0) }.firstOrNull()
        if (id == null && hasRedirects) {
            id = db.query(
                "SELECT r.article_id FROM redirects r JOIN articles a ON a.id = r.article_id WHERE r.title = ? AND a.source = ? ORDER BY a.views DESC LIMIT 1",
                listOf(title, src),
            ) { it.long(0) }.firstOrNull()
        }
        val words = Regex("[\\p{L}\\p{N}]+").findAll(title.lowercase()).map { it.value }.toList()
        if (id == null && fuzzy && words.size >= 2) {
            val match = "title:(${words.joinToString(" AND ") { "\"$it\"" }})"
            val rows = db.query(
                """SELECT a.id, a.title, a.views FROM (SELECT rowid FROM fts WHERE fts MATCH ? ORDER BY bm25(fts, 8.0, 0.0, 0.0) LIMIT 30) f
                   JOIN chunks c ON c.id = f.rowid JOIN articles a ON a.id = c.article_id WHERE a.source = ?""",
                listOf(match, src),
            ) { Triple(it.long(0), it.string(1)!!, it.long(2)) }
            var best = Double.NEGATIVE_INFINITY
            for ((rid, rtitle, views) in rows) {
                val extra = maxOf(0, Regex("[\\p{L}\\p{N}]+").findAll(rtitle).count() - words.size)
                if (extra > 1) continue
                val k = log10(10.0 + views) - 0.5 * extra
                if (k > best) { best = k; id = rid }
            }
        }
        resolved[key] = id
        resolvedKeys += key
        return id
    }

    /** BM25-like score of a passage, 0..1; question terms in the heading count double. */
    private fun passageScore(text: String, start: Int, end: Int, stems: List<Stem>): Double {
        val body = text.substring(start, end).lowercase()
        val heading = WikiPackText.sectionAt(text, start).lowercase()
        val total = stems.sumOf { it.idf }.let { if (it == 0.0) 1.0 else it }
        var score = 0.0
        for ((stem, idf) in stems) {
            val p = WikiPackText.prefixOf(stem)
            val tf = WikiPackText.countAtBoundary(p, body) + 2 * WikiPackText.countAtBoundary(p, heading)
            score += (idf * tf) / (tf + 1.5)
        }
        return score / total
    }

    private fun hit(articleId: Long, chunkId: Long, start: Int, end: Int, score: Double, via: String, lead: Boolean = false): PackHit {
        val a = article(articleId)
        val section = WikiPackText.sectionAt(a.text, start)
        return PackHit(
            articleId, chunkId, a.title, section, Js.trim(a.text.substring(start, end)), start, end, WikiPackText.jsRound2(score), via, a.source, a.views, lead,
            !lead && WikiPackText.isActionPassage(section, a.text.substring(start, end)), a.url, a.license, a.attribution,
        )
    }

    private data class Scored(val id: Long, val start: Int, val end: Int, val s: Double, val sec: String)

    /** The article's lead chunk plus its [nSections] chunks that best cover the question. */
    @Synchronized fun articlePassages(articleId: Long, stems: List<Stem>, nSections: Int = 2, action: Boolean = false, explain: Boolean = false): List<PackHit> {
        val a = article(articleId)
        data class Row(val id: Long, val start: Int, val end: Int)
        val rows = db.query("SELECT id, start, end FROM chunks WHERE article_id = ? ORDER BY id", listOf(articleId)) { Row(it.long(0), it.long(1).toInt(), it.long(2).toInt()) }
        if (rows.isEmpty()) return emptyList()
        val lead = if (a.text.startsWith("Key facts:", rows[0].start) && rows.size > 1) rows[1] else rows[0]
        val seenSec = HashSet<String>()
        val scored = rows.filter { it !== lead }.map { r ->
            val sec = WikiPackText.sectionAt(a.text, r.start)
            val s = passageScore(a.text, r.start, r.end, stems)
            if (!action) return@map Scored(r.id, r.start, r.end, s, sec)
            val kind = WikiPackText.sectionKind(sec)
            if (kind == "background") return@map Scored(r.id, r.start, r.end, s * 0.3, sec)
            val share = WikiPackText.instructionShare(a.text.substring(r.start, r.end))
            if (kind == "other") return@map Scored(r.id, r.start, r.end, if (share >= 0.35) s + 0.5 + 0.4 * share else s, sec)
            Scored(r.id, r.start, r.end, s + (if (kind == "action") 0.5 else 0.25) + 0.4 * share, sec)
        }.sortedWith(compareByDescending<Scored> { it.s }.thenByDescending { it.start })
            .filter { seenSec.add(it.sec) }
        val ordered = if (action) WikiPackText.stepsFirst(scored, { it.s }, { it.sec }) else scored
        val picked = ordered.take(nSections).filter { it.s > 0.15 }
        val leadHit = { hit(articleId, lead.id, lead.start, lead.end, 1.0, "title", true) }
        if (explain) {
            val beyond = stems.filter { WikiPackText.countAtBoundary(WikiPackText.prefixOf(it.stem), a.title.lowercase(), true) == 0 }
            fun cover(start: Int, end: Int) = beyond.count { WikiPackText.countAtBoundary(WikiPackText.prefixOf(it.stem), a.text.substring(start, end).lowercase(), true) > 0 }
            val best = picked.sortedByDescending { cover(it.start, it.end) }.firstOrNull()
            if (best != null && cover(best.start, best.end) > cover(lead.start, lead.end)) {
                return listOf(hit(articleId, best.id, best.start, best.end, best.s, "title"), leadHit()) +
                    picked.filter { it !== best }.map { hit(articleId, it.id, it.start, it.end, it.s, "title") }
            }
        }
        return listOf(leadHit()) + picked.map { hit(articleId, it.id, it.start, it.end, it.s, "title") }
    }

    /**
     * Every passage of the article in article order, at most [max], each with its stored vector (chunk_vecs) when it has
     * one: what "Read more sources" reads (MoreOfArticle; BOAR 2.3 item A). The lead is marked as [articlePassages] marks it.
     */
    @Synchronized fun allPassages(articleId: Long, max: Int): List<Pair<PackHit, ByteArray?>> {
        val a = article(articleId)
        data class Row(val id: Long, val start: Int, val end: Int)
        val rows = db.query("SELECT id, start, end FROM chunks WHERE article_id = ? ORDER BY id LIMIT $max", listOf(articleId)) { Row(it.long(0), it.long(1).toInt(), it.long(2).toInt()) }
        if (rows.isEmpty()) return emptyList()
        val lead = if (a.text.startsWith("Key facts:", rows[0].start) && rows.size > 1) rows[1] else rows[0]
        val vecs = chunkVectors(rows.map { it.id })
        return rows.map { r -> hit(articleId, r.id, r.start, r.end, 0.0, "more", r === lead) to vecs[r.id] }
    }

    /** bm25()'s ranking without reading article text; at most [perArticle] per article. */
    @Synchronized fun bm25Candidates(stems: List<Stem>, pool: Int = tuning.pool, prior: Double = tuning.prior, perArticle: Int = 2): List<Candidate> {
        val terms = queryTerms(stems)
        if (terms.isEmpty()) return emptyList()
        val w = tuning.weights.joinToString(", ") { jsNumber(it) }
        val rows = db.query(
            """SELECT f.rowid AS id, f.s, c.article_id, c.start, c.end, a.views
               FROM (SELECT rowid, bm25(fts, $w) AS s FROM fts WHERE fts MATCH ? ORDER BY s LIMIT ?) f
               JOIN chunks c ON c.id = f.rowid JOIN articles a ON a.id = c.article_id""",
            listOf(terms.joinToString(" OR ") { WikiPackText.matchTerm(it) }, pool),
        ) { Candidate(it.long(0), it.long(2), it.long(3).toInt(), it.long(4).toInt(), -it.double(1) + prior * log10(1.0 + it.long(5))) }
        val sorted = rows.sortedWith(compareByDescending<Candidate> { it.score }.thenByDescending { it.articleId }.thenByDescending { it.start })
        val per = HashMap<Long, Int>()
        return sorted.filter { c -> val n = per[c.articleId] ?: 0; per[c.articleId] = n + 1; n < perArticle }
    }

    @Synchronized fun bm25(stems: List<Stem>): List<PackHit> = bm25Candidates(stems).map(::materialize)

    private fun materialize(c: Candidate) = hit(c.articleId, c.chunkId, c.start, c.end, c.score, "bm25")

    private fun isDisambiguationPage(id: Long): Boolean =
        db.query("SELECT title FROM articles WHERE id = ?", listOf(id)) { it.string(0) }.firstOrNull()?.let { DISAMBIG.containsMatchIn(it) } ?: false

    private fun isRare(word: String, rare: Set<String>): Boolean = stems(word).firstOrNull()?.let { it.stem in rare } ?: false

    data class Named(val id: Long, val share: Double)

    /** Articles the question names (its longest n-grams that are titles or redirects), with their share of its weight. */
    @Synchronized fun titlesInQuestion(query: String, stems: List<Stem>, max: Int = 4): List<Named> {
        val rare = stems.filter { it.idf >= ln(1 / 0.002) }.map { it.stem }.toSet()
        val content = stems.filter { it.stem !in WikiPackText.FOREIGN_FUNCTION_WORDS && it.stem !in WikiPackText.ACTION_WORDS }
        val weight = content.associate { it.stem to it.idf }
        val total = content.sumOf { it.idf }.let { if (it == 0.0) 1.0 else it }
        val sources = (if (WikiPackText.TRAVEL_INTENT.containsMatchIn(query)) listOf(PackSource.ENWIKIVOYAGE, wikiSource) else listOf(wikiSource, PackSource.ENWIKIVOYAGE)) + topicSources
        val found = ArrayList<Named>()
        val used = ArrayList<String>()
        val travel = WikiPackText.isTravelQuestion(query)
        val opening = (Regex("[\\p{L}\\p{N}]+").find(query)?.value ?: "").lowercase()
        val unresolvedNames = ArrayList<List<String>>()
        val destination = if (travel) destinationOf(query, opening) else null
        for (cand in WikiPackText.titleCandidates(query)) {
            if (used.size >= max) break
            val lower = cand.lowercase()
            if (used.any { it.contains(lower) }) continue
            val single = !cand.contains(' ')
            if (single && lower == opening && lower in WikiPackText.QUESTION_WORDS) continue
            if (single && !UPPER_START.containsMatchIn(cand) && !isRare(lower, rare) && stems(lower).isNotEmpty()) continue
            if (single && unresolvedNames.any { lower in it }) continue
            val ids = ArrayList<Pair<Long, Boolean>>()
            for (source in sources) {
                val sing = WikiPackText.singularTitle(cand)
                val id = resolveTitle(cand, fuzzy = false, source = source) ?: (if (sing != null) resolveTitle(sing, fuzzy = false, source = source) else null)
                if (id != null && isDisambiguationPage(id)) continue
                if (id != null && found.none { it.id == id }) ids += id to (source in topicSources)
            }
            if (ids.isEmpty()) {
                val words = lower.split(Regex("${Js.WS}+"))
                if (words.size > 1 && cand.split(Regex("${Js.WS}+")).all { UPPER_START.containsMatchIn(it) }) unresolvedNames += words
                continue
            }
            val own = stems(cand)
            val words = Regex("[\\p{L}\\p{N}]+").findAll(lower).map { it.value }.filter { it.length > 1 && it !in WikiPackText.STOPWORDS }.toSet()
            val share = if (own.size < words.size) 1.0 else own.sumOf { weight[it.stem] ?: 0.0 } / total
            for ((id, primary) in ids) found += Named(id, if (primary) 1.0 else share)
            used += lower
        }
        if (destination != null) {
            val at = found.indexOfFirst { it.id == destination }
            if (at >= 0) found.removeAt(at)
            found.add(0, Named(destination, 1.0))
        }
        return found
    }

    /** The destination of a travel question: the first place, after a place cue, that is a Wikivoyage guide. */
    private fun destinationOf(query: String, opening: String): Long? {
        fun at(c: String): Int {
            val m = Regex("(^|[^\\p{L}\\p{N}])${Regex.escape(c)}(?![\\p{L}\\p{N}])").find(query) ?: return -1
            return m.range.first + m.groupValues[1].length
        }
        val cands = WikiPackText.titleCandidates(query).filter { UPPER_START.containsMatchIn(it) }.map { it to at(it) }.filter { it.second >= 0 }
            .sortedWith(compareBy<Pair<String, Int>> { it.second }.thenByDescending { it.first.length })
        val unresolved = ArrayList<Pair<Int, Int>>()
        for ((c, pos) in cands) {
            val end = pos + c.length
            if (unresolved.any { (s, e) -> pos >= s && end <= e }) continue
            val single = !c.contains(' ')
            val lower = c.lowercase()
            if (single && lower == opening && lower in WikiPackText.QUESTION_WORDS) continue
            val before = query.substring(0, pos)
            if (WikiPackText.ORIGIN_CUE.containsMatchIn(before) || !WikiPackText.PLACE_CUE.containsMatchIn(before)) continue
            if (REGION_BEFORE.containsMatchIn(before)) continue
            val region = REGION_AFTER.find(query.substring(end))?.groupValues?.get(1)
            val id = (if (region != null) resolveTitle("$c ($region)", fuzzy = false, source = PackSource.ENWIKIVOYAGE) else null)
                ?: resolveTitle(c, fuzzy = false, source = PackSource.ENWIKIVOYAGE)
            if (id == null) {
                if (!single && c.split(Regex("${Js.WS}+")).all { UPPER_START.containsMatchIn(it) }) unresolved += pos to end
                continue
            }
            if (isDisambiguationPage(id)) continue
            return id
        }
        return null
    }

    @Synchronized fun search(query: String, opts: PackSearchOptions = PackSearchOptions()): List<PackHit> = searchDetailed(query, opts).hits

    /** Named articles first (lead + best sections, round-robin), then BM25 hits covering at least half the topic. */
    @Synchronized fun searchDetailed(query: String, opts: PackSearchOptions = PackSearchOptions()): Result {
        // Each passage's 5-grams computed once for this search's near-duplicate checks (BOAR-159: rebuilding them for every
        // pair was 1.1 s of a 2 s search on the F3 with the 1M pack).
        val shingleMemo = HashMap<String, Set<String>>()
        fun shingles(t: String) = shingleMemo.getOrPut(t) { WikiPackText.shingles(t) }
        val stems = SearchTiming.time("pack.titles") { stems(query) }
        val gate = tuning.namedMinShare ?: WikiPackText.namedMinShare(articleCount)
        var named = SearchTiming.time("pack.titles") { titlesInQuestion(query, stems) }.filter { it.share >= gate }
        // A title named with less than the full-size gate's share must also be close to the question by meaning, when
        // the search model has a meaning floor: "ETH" names ETH Zurich in a question about staking ETH.
        val nameFloor = opts.meaningFloor
        if (nameFloor != null && opts.queryVec != null && hasLeadVecs) {
            val weak = named.filter { it.share < WikiPackText.NAMED_MIN_SHARE }.map { it.id }
            if (weak.isNotEmpty()) {
                val sim = SearchTiming.time("pack.titles") { leadSimilarity(weak, opts.queryVec) }
                named = named.filter { n -> n.share >= WikiPackText.NAMED_MIN_SHARE || (sim[n.id] ?: 1.0) >= nameFloor }
            }
        }
        val ids = named.map { it.id }.toMutableList()
        for (t in opts.titles) {
            val id = resolveTitle(t)
            if (id != null && id !in ids) ids += id
        }
        val action = opts.action ?: WikiPackText.ACTION_INTENT.containsMatchIn(query)
        var lay = 0
        val hits = SearchTiming.time("pack.titleHits") { titleHits(ids, stems, 5, action, opts.explain ?: Explain.EXPLAIN_INTENT.containsMatchIn(query)) }.toMutableList()
        val limit = maxOf(opts.k, ids.size * 2)
        val topic = if (opts.titles.isNotEmpty()) stems(opts.titles.joinToString(" ")) else stems
        val topicOrStems = if (topic.isNotEmpty()) topic else stems
        val seen = hits.map { it.chunkId }.toHashSet()
        var keyword: List<Candidate>? = null
        if (hits.size < limit) {
            var kw = SearchTiming.time("pack.bm25") { bm25Candidates(stems) }
            val floor = opts.meaningFloor
            // The meaning path: the articles whose lead is closest to the question, merged with the keyword shortlist.
            val meaning = if (floor != null && opts.queryVec != null && hasLeadVecs) SearchTiming.time("pack.leadScan") { nearestLeads(opts.queryVec, floor, MEANING_POOL) } else emptyList()
            val sem: Map<Long, Double>? = opts.queryVec?.let { SearchTiming.time("pack.leadSim") { leadSimilarity(kw.map { c -> c.articleId }, it) } + meaning.toMap() }
            val meaningOnly = HashSet<Long>()
            val meaningIds = meaning.map { it.first }.toHashSet()
            if (meaning.isNotEmpty()) kw = mergeByRank(kw, meaning, meaningOnly)
            val w = tuning.semanticWeight
            if (sem != null && sem.isNotEmpty() && w > 0 && kw.isNotEmpty()) {
                val known = sem.values.sorted()
                val median = known[known.size / 2]
                val max = maxOf(kw.maxOf { it.score }, 1e-9)
                fun blended(c: Candidate) = (1 - w) * (c.score / max) + w * (sem[c.articleId] ?: median)
                kw = kw.sortedByDescending { blended(it) }
            }
            keyword = kw
            SearchTiming.time("pack.passages") {
            for (c in kw) {
                if (hits.size >= limit) break
                if (c.chunkId in seen) continue
                val h = SearchTiming.time("pack.materialize") { materialize(c) }.let { if (c.chunkId in meaningOnly) it.copy(via = "meaning") else it }
                val s = sem?.get(c.articleId)
                val covered = SearchTiming.time("pack.coverage") { WikiPackText.coverage("${h.title} ${h.text}", topicOrStems) >= 0.5 }
                // With a meaning floor: an article the meaning path found (at or over the floor) is relevant; a keyword hit
                // whose article is far from the question is dropped even when its words match ("Quadratic function" for
                // quadratic funding); an article without a lead vector keeps the old test.
                val relevant = if (floor != null && s != null) c.articleId in meaningIds || s >= opts.semanticKeep || (covered && s >= floor)
                    else covered || (s ?: 0.0) >= opts.semanticKeep
                val perArticle = hits.count { it.articleId == c.articleId }
                if (action && perArticle >= 3) continue
                if (relevant && SearchTiming.time("pack.nearDup") { shingles(h.text).let { hs -> hits.none { WikiPackText.nearDuplicate(shingles(it.text), hs) } } }) {
                    if (action) {
                        val acts = SearchTiming.time("pack.actionPassages") { articlePassages(c.articleId, stems, 3, true) }.filter { it.action && it.chunkId !in seen }
                        if (acts.isNotEmpty() && acts[0].chunkId != h.chunkId) {
                            for (act in acts.take(3 - perArticle)) {
                                hits += act.copy(via = "bm25", score = h.score)
                                seen += act.chunkId
                            }
                            continue
                        }
                    }
                    hits += h
                    seen += c.chunkId
                }
            }
            }
        }
        if (action) {
            val pool = keyword ?: bm25Candidates(stems)
            if (hits.none { it.source == PackSource.USGOV }) {
                for (c in pool) {
                    if (c.chunkId in seen) continue
                    val h = materialize(c)
                    if (h.source != PackSource.USGOV || WikiPackText.coverage("${h.title} ${h.text}", topicOrStems) < 0.5) continue
                    val acts = articlePassages(c.articleId, stems, 3, true).filter { it.action && it.chunkId !in seen }.take(2)
                    if (acts.isEmpty()) continue
                    hits.addAll(minOf(1, hits.size), acts.map { it.copy(via = "bm25") })
                    acts.forEach { seen += it.chunkId }
                    lay += acts.size
                    break
                }
            }
            if (hits.none { it.source in WikiPackText.LAY_SOURCES }) {
                for (c in pool) {
                    if (lay >= 2) break
                    if (c.chunkId in seen) continue
                    val h = materialize(c)
                    if (h.source !in WikiPackText.LAY_SOURCES || WikiPackText.coverage("${h.title} ${h.text}", topicOrStems) < 0.5) continue
                    if (shingles(h.text).let { hs -> hits.any { WikiPackText.nearDuplicate(shingles(it.text), hs) } }) continue
                    hits += h
                    seen += c.chunkId
                    lay++
                }
            }
        }
        var result: List<PackHit> = hits
        if (hits.size < opts.minHits && opts.expand != null) {
            val extra = opts.expand.invoke(query).filter { Js.trim(it).isNotEmpty() }
            if (extra.isNotEmpty()) {
                val more = search("$query ${extra.joinToString(" ")}", PackSearchOptions(k = opts.k, titles = opts.titles + extra))
                val have = hits.map { it.chunkId }.toSet()
                result = hits + more.filter { it.chunkId !in have }
            }
        }
        return Result(result.take(limit + lay), stems)
    }

    private fun titleHits(ids: List<Long>, stems: List<Stem>, ranks: Int, action: Boolean, explain: Boolean): List<PackHit> {
        val perTitle = ids.map { articlePassages(it, stems, 2, action, !action && explain) }
        val hits = ArrayList<PackHit>()
        val seen = HashSet<Long>()
        fun add(h: PackHit) { if (seen.add(h.chunkId)) hits += h }
        perTitle.firstOrNull()?.take(2)?.forEach(::add)
        for (r in 0 until ranks) for (p in perTitle) p.getOrNull(r)?.let(::add)
        return hits
    }

    /**
     * Every lead vector (int8, one row per article) with its norm, read once: the meaning path's scan. A small pack's are in
     * [array]; a pack over [leadHeapMax] (the 1M packs: 380 MB, more than the app's heap) has them in [mapped], a cache
     * file mapped read-only, whose pages Android can drop and read again.
     */

    /** How many times the lead vectors were read (tests: a warm-up and the searches after it read them once). */
    @Volatile var leadMatrixLoads = 0
        private set

    /** Read once, on the warm-up or the first search, whichever comes first; the other waits for it (lazy is synchronized). */
    private val leadMatrix: LeadScan.Rows? by lazy {
        leadMatrixLoads++
        runCatching { loadLeads() }.getOrNull()
    }

    private fun loadLeads(): LeadScan.Rows? {
        val count = db.query("SELECT COUNT(*) FROM lead_vecs") { it.long(0) }.firstOrNull() ?: 0L
        if (count == 0L) return null
        val dims = db.query("SELECT vec FROM lead_vecs LIMIT 1") { it.blob(0)!!.size }.first()
        val n = count.toInt()
        if (count * dims <= leadHeapMax) {
            val ids = LongArray(n)
            val norms = FloatArray(n)
            val vecs = ByteArray(n * dims)
            val read = readLeads(dims) { i, id, v -> ids[i] = id; norms[i] = norm(v); System.arraycopy(v, 0, vecs, i * dims, dims) }
            if (read != n) return null
            return LeadScan.Rows(ids, norms, dims, vecs, null)
        }
        return mappedLeads(n, dims)
    }

    /** Each lead vector in article order, [leadPage] rows per query; returns how many were read. */
    private fun readLeads(dims: Int, row: (i: Int, id: Long, vec: ByteArray) -> Unit): Int {
        var i = 0
        var after = Long.MIN_VALUE
        while (true) {
            var last = after
            val got = db.query("SELECT article_id, vec FROM lead_vecs WHERE article_id > ? ORDER BY article_id LIMIT ?", listOf(after, leadPage)) {
                val id = it.long(0)
                val v = it.blob(1)!!
                last = id
                if (v.size == dims) row(i++, id, v)
            }.size
            if (got < leadPage) return i
            after = last
        }
    }

    private fun norm(v: ByteArray): Float {
        var n = 0.0
        for (x in v) n += x * x
        return kotlin.math.sqrt(n).toFloat()
    }

    /**
     * The cache file: a header (magic, rows, dims), the article ids, the norms, then the vectors. Named by what makes the
     * pack this pack (its build time, articles, search model, rows), so a new edition gets a new file. Written to a
     * temporary name and renamed when complete; a file of the wrong length or header is written again.
     */
    private fun mappedLeads(n: Int, dims: Int): LeadScan.Rows? {
        val dir = leadCacheDir ?: java.io.File(System.getProperty("java.io.tmpdir"), "boar-pack-leads")
        dir.mkdirs()
        val key = listOf(meta["builtAt"], meta["articles"], meta["embeddingModelSha256"], n, dims).joinToString("|")
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
        val file = java.io.File(dir, "$hash.leads")
        val header = 16L
        val size = header + n * 8L + n * 4L + n.toLong() * dims
        if (size > Int.MAX_VALUE) return null // one mapped buffer holds at most 2 GB: about 5.5 M leads of 384
        fun valid(f: java.io.File): Boolean = f.length() == size && java.io.RandomAccessFile(f, "r").use { r ->
            r.readInt() == LEADS_MAGIC && r.readInt() == n && r.readInt() == dims
        }
        if (!file.isFile || !valid(file)) {
            // Its own temporary file: the app and the eval runner can open the same pack and build this at the same time.
            val part = java.io.File.createTempFile("$hash.", ".leads.part", dir)
            val ids = LongArray(n)
            val norms = FloatArray(n)
            val complete = java.io.RandomAccessFile(part, "rw").use { raf ->
                raf.setLength(size)
                val ch = raf.channel
                // The vectors first, at their place after the header, ids and norms; those go in once all rows are read.
                ch.position(header + n * 12L)
                val out = java.io.BufferedOutputStream(java.nio.channels.Channels.newOutputStream(ch), 1 shl 20)
                val read = readLeads(dims) { i, id, v -> ids[i] = id; norms[i] = norm(v); out.write(v) }
                out.flush()
                if (read != n) return@use false
                ch.position(0)
                val head = java.io.DataOutputStream(java.io.BufferedOutputStream(java.nio.channels.Channels.newOutputStream(ch), 1 shl 20))
                head.writeInt(LEADS_MAGIC); head.writeInt(n); head.writeInt(dims); head.writeInt(0)
                for (id in ids) head.writeLong(id)
                for (x in norms) head.writeFloat(x)
                head.flush()
                true
            }
            if (!complete) { part.delete(); return null }
            // One atomic step: a reader sees the old file or the whole new one, never half of it.
            runCatching {
                java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }.onFailure { part.delete(); return null }
            leadCacheWrites++
        }
        return java.io.RandomAccessFile(file, "r").use { r ->
            val buf = r.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, size)
            val ids = LongArray(n)
            val norms = FloatArray(n)
            buf.position(header.toInt())
            buf.asLongBuffer().get(ids)
            buf.position((header + n * 8L).toInt())
            buf.asFloatBuffer().get(norms)
            buf.position((header + n * 12L).toInt())
            LeadScan.Rows(ids, norms, dims, null, buf.slice())
        }
    }

    /**
     * The [pool] articles whose lead vector is closest to [queryVec], at or above [floor], closest first. A brute-force
     * scan of every lead (49 K × 384 int8 ≈ 19 MB for the Encyclopedia core); the vectors are read on the first call.
     */
    @Synchronized fun nearestLeads(queryVec: FloatArray, floor: Double, pool: Int): List<Pair<Long, Double>> {
        val m = leadMatrix ?: return emptyList()
        // The same vector scanned again (a search's second pass with the same text, the same question asked twice): the
        // scan's result is remembered for the last few vectors.
        synchronized(scanMemo) { scanMemo.firstOrNull { it.floor == floor && it.pool == pool && it.vec.contentEquals(queryVec) } }?.let { return it.result }
        return scanLeads(m, queryVec, floor, pool).also { r ->
            meaningScans++
            synchronized(scanMemo) { scanMemo.addFirst(Scan(queryVec.copyOf(), floor, pool, r)); while (scanMemo.size > SCAN_MEMO) scanMemo.removeLast() }
        }
    }

    private class Scan(val vec: FloatArray, val floor: Double, val pool: Int, val result: List<Pair<Long, Double>>)
    private val scanMemo = ArrayDeque<Scan>()

    /** Forgets the remembered scans and stems (RetrievalProbe: each timing sample searches as a new question would). */
    @Synchronized internal fun forgetQueries() {
        synchronized(scanMemo) { scanMemo.clear() }
        synchronized(stemsMemo) { stemsMemo.clear() }
        synchronized(termsMemo) { termsMemo.clear() }
    }

    /** Meaning scans run (tests: a vector already scanned isn't scanned again). */
    @Volatile var meaningScans = 0
        private set

    /** Loads what the first search would otherwise load (the lead vectors), so it can run when the app opens; idempotent. */
    @Synchronized fun warmUp() { if (hasLeadVecs) leadMatrix }

    /** The native two-stage scan when the app gave one ([LeadScan.twoStage]), else (or when it can't run) the exact Kotlin scan. */
    private fun scanLeads(m: LeadScan.Rows, queryVec: FloatArray, floor: Double, pool: Int): List<Pair<Long, Double>> =
        leadDots?.let { LeadScan.twoStage(m, queryVec, floor, pool, it) } ?: LeadScan.exact(m, queryVec, floor, pool)

    /**
     * The keyword shortlist and the meaning list merged by reciprocal rank (k = 60) per article. An article keeps its
     * keyword passages; one only the meaning path found brings its lead passage.
     */
    private fun mergeByRank(keyword: List<Candidate>, meaning: List<Pair<Long, Double>>, meaningOnly: MutableSet<Long>): List<Candidate> {
        val byArticle = LinkedHashMap<Long, MutableList<Candidate>>()
        for (c in keyword) byArticle.getOrPut(c.articleId) { ArrayList() } += c
        val score = HashMap<Long, Double>()
        byArticle.keys.forEachIndexed { r, id -> score[id] = 1.0 / (RRF_K + r + 1) }
        meaning.forEachIndexed { r, (id, _) -> score[id] = (score[id] ?: 0.0) + 1.0 / (RRF_K + r + 1) }
        val out = ArrayList<Candidate>()
        for (id in score.keys.sortedWith(compareByDescending<Long> { score[it]!! }.thenByDescending { it })) {
            val own = byArticle[id]
            if (own != null) out += own
            else leadCandidate(id, meaning.first { it.first == id }.second)?.let { out += it; meaningOnly += it.chunkId }
        }
        return out
    }

    /** The article's lead chunk as a candidate (after its "Key facts:" box when it has one). */
    private fun leadCandidate(articleId: Long, score: Double): Candidate? {
        val rows = db.query("SELECT id, start, end FROM chunks WHERE article_id = ? ORDER BY id LIMIT 2", listOf(articleId)) {
            Triple(it.long(0), it.long(1).toInt(), it.long(2).toInt())
        }
        if (rows.isEmpty()) return null
        val a = article(articleId)
        val lead = if (a.text.startsWith("Key facts:", rows[0].second) && rows.size > 1) rows[1] else rows[0]
        return Candidate(lead.first, articleId, lead.second, lead.third, score)
    }

    /** Cosine of each article's lead embedding to the question (articles without one are left out). */
    @Synchronized fun leadSimilarity(ids: List<Long>, queryVec: FloatArray): Map<Long, Double> =
        leadVectors(ids.distinct()).mapValues { RagPure.cosineInt8(queryVec, it.value) }

    @Synchronized fun leadVectors(ids: List<Long>): Map<Long, ByteArray> {
        if (ids.isEmpty()) return emptyMap()
        return runCatching {
            db.query("SELECT article_id, vec FROM lead_vecs WHERE article_id IN (${ids.joinToString(",") { "?" }})", ids) { it.long(0) to it.blob(1)!! }.toMap()
        }.getOrDefault(emptyMap())
    }

    /**
     * The pack stores a vector for each passage (chunk_vecs) made by the search model with this GGUF SHA-256 (its
     * meta.embeddingModelSha256): then those vectors can be compared with a question that model embedded.
     */
    @Synchronized fun hasChunkVectorsFrom(searchModelSha256: String?): Boolean =
        hasChunkVecs && !searchModelSha256.isNullOrEmpty() && meta["embeddingModelSha256"] == searchModelSha256

    /** The stored int8 vectors of these passages (chunks.id), for those that have one. Primary-key reads: 24 cost about a millisecond. */
    @Synchronized fun chunkVectors(ids: List<Long>): Map<Long, ByteArray> {
        if (ids.isEmpty() || !hasChunkVecs) return emptyMap()
        val distinct = ids.distinct()
        return runCatching {
            db.query("SELECT chunk_id, vec FROM chunk_vecs WHERE chunk_id IN (${distinct.joinToString(",") { "?" }})", distinct) { it.long(0) to it.blob(1)!! }.toMap()
        }.getOrDefault(emptyMap())
    }

    /** Closes the pack's database (after a pack is removed or replaced). */
    @Synchronized fun close() = db.close()

    companion object {
        /** Index = articles.source code written by scripts/build-wiki-pack.mjs. */
        val SOURCES = listOf(
            PackSource.ENWIKI, PackSource.ENWIKIVOYAGE, PackSource.ENWIKIBOOKS, PackSource.APPROPEDIA, PackSource.USGOV,
            PackSource.EIPS, PackSource.ETHSPECS, PackSource.ETHEREUMORG, PackSource.BIPS, PackSource.PTWIKI,
            // Topic packs: public-domain texts from Wikisource, official law texts (statutes, gazettes), other open references.
            PackSource.WIKISOURCE, PackSource.LAWTEXT, PackSource.REFERENCE,
        )

        /** Keyword-index tokenizers a pack may name in meta.tokenizer (the builder's per-language choice). */
        val TOKENIZERS = setOf("porter unicode61 remove_diacritics 2", "unicode61 remove_diacritics 2")
        const val DEFAULT_TOKENIZER = "porter unicode61 remove_diacritics 2"
        /** Articles the meaning path brings (before the merge with the keyword shortlist). */
        const val MEANING_POOL = 30
        /** Meaning scans remembered per pack (by vector). */
        private const val SCAN_MEMO = 4
        /** Reciprocal-rank fusion constant. */
        private const val RRF_K = 60
        private val DISAMBIG = Regex("(?i)\\(disambiguation\\)\\z")
        private val UPPER_START = Regex("^\\p{Lu}")
        private val REGION_BEFORE = Regex("\\p{Lu}[\\p{L}\\p{N}.'’-]*,${Js.WS}*\\z")
        private val REGION_AFTER = Regex("^,${Js.WS}*(\\p{Lu}[\\p{L}.'’-]*(?:${Js.WS}+\\p{Lu}[\\p{L}.'’-]*){0,3})")

        /** Lead vectors up to this many bytes stay in the heap; more are mapped from a cache file (the 1M packs). */
        const val LEAD_HEAP_MAX = 64L * 1024 * 1024
        /** Lead vectors read per query while loading, so a million rows are never one list. */
        const val LEAD_PAGE = 20_000
        private const val LEADS_MAGIC = 0x424c5631 // "BLV1"

        /**
         * [leadCacheDir]: where a pack whose lead vectors are over [leadHeapMax] keeps them as a mapped file (the app's
         * cache folder); without it, the system temp folder.
         */
        fun open(
            db: SqlDatabase, zstd: Zstd, leadCacheDir: java.io.File? = null,
            leadHeapMax: Long = LEAD_HEAP_MAX, leadPage: Int = LEAD_PAGE,
            leadDots: LeadScan.LeadDots? = null,
        ): WikiPack {
            val meta = db.query("SELECT key, value FROM meta") { it.string(0)!! to (it.string(1) ?: "") }.toMap()
            if (meta["format"] != "boar-knowledge-pack" || meta["formatVersion"] != "2") throw IllegalStateException("not a format-2 knowledge pack")
            // The question is stemmed like the pack's index: a Portuguese pack has no English (Porter) stemmer.
            val tokenizer = meta["tokenizer"]?.takeIf { it in TOKENIZERS } ?: DEFAULT_TOKENIZER
            db.exec(
                """CREATE VIRTUAL TABLE IF NOT EXISTS temp.fts_v USING fts5vocab(main, fts, row);
                   CREATE VIRTUAL TABLE IF NOT EXISTS temp.qtok USING fts5(x, tokenize='$tokenizer');
                   CREATE VIRTUAL TABLE IF NOT EXISTS temp.qtok_v USING fts5vocab(temp, qtok, row);""",
            )
            val tables = db.query("SELECT name FROM sqlite_master WHERE type = 'table'") { it.string(0)!! }.toSet()
            val topicSources = if ("article_meta" in tables) {
                db.query("SELECT DISTINCT source FROM articles") { it.long(0).toInt() }
                    .mapNotNull { SOURCES.getOrNull(it) }.filter { it != PackSource.ENWIKI && it != PackSource.ENWIKIVOYAGE && it != PackSource.PTWIKI }
            } else emptyList()
            val indexed = meta["indexedChunks"]?.toDoubleOrNull()?.takeIf { it != 0.0 && !it.isNaN() } ?: 1.0
            val wikiSource = if (meta["language"] == "pt") PackSource.PTWIKI else PackSource.ENWIKI
            val articles = meta["articles"]?.toLongOrNull()?.takeIf { it > 0 }
                ?: db.query("SELECT COUNT(*) FROM articles") { it.long(0) }.firstOrNull() ?: 0L
            return WikiPack(
                db, zstd, meta, indexed, "redirects" in tables, "df" in tables, "article_meta" in tables, topicSources, wikiSource,
                articles, "lead_vecs" in tables, "chunk_vecs" in tables, leadCacheDir, leadHeapMax, leadPage, leadDots,
            )
        }

        /** JavaScript's Number → string for the bm25 weights (2 → "2", 1.5 → "1.5"). */
        private fun jsNumber(x: Double): String = if (x == floor(x) && kotlin.math.abs(x) < 1e15) x.toLong().toString() else x.toString()

        private fun <K, V> lru(max: Int) = object : LinkedHashMap<K, V>(16, 0.75f, false) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
        }
    }
}
