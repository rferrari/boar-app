package team.sopa.boar.engine.eval

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import team.sopa.boar.engine.rag.Chunk
import team.sopa.boar.engine.rag.Compress
import team.sopa.boar.engine.rag.MatchType
import team.sopa.boar.engine.rag.MoreOfArticle
import team.sopa.boar.engine.rag.OpenPack
import team.sopa.boar.engine.rag.RagPure

/**
 * The desktop runner's arm N, "numbers kept" (BOAR_DESKTOP_ARM N or N-1000): a measurement, not app behaviour, so it
 * lives in the engine's test code. The app's sources (Compress.forAnswer) plus the sentences with a figure that the
 * question asks for, from the found passages, the top articles and their fact lists. The articles' passages come from
 * the app's own S1 reader ([MoreOfArticle.articleOf]); [note] says what the arm did for the last question.
 */
class NumberArm(
    private val more: MoreOfArticle,
    /** The open packs, as the retriever has them: other packs with the same title are read too. */
    private val packs: () -> List<OpenPack>,
    private val embed: (String) -> FloatArray,
) {
    val note = LinkedHashMap<String, JsonElement>()

    private fun put(k: String, v: Any?) {
        note[k] = when (v) {
            null -> JsonPrimitive(null as String?)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is List<*> -> JsonArray(v.map { if (it is Number) JsonPrimitive(it) else JsonPrimitive(it?.toString()) })
            else -> JsonPrimitive(v.toString())
        }
    }

    fun reset() { note.clear() }

    /** Every passage titled [c]'s title in the format-1 pack [db] (id [packId]), in article order. */
    private fun titledIn(packId: String, db: team.sopa.boar.engine.db.SqlDatabase, c: Chunk, q: FloatArray): List<MoreOfArticle.Passage> =
        db.query(
            """SELECT c.id, c.body, c.source, c.vec FROM chunks_fts f JOIN chunks c ON c.id = f.rowid
               WHERE chunks_fts MATCH ? AND c.title = ? ORDER BY c.id LIMIT ${MoreOfArticle.MAX_PASSAGES}""",
            listOf("title:\"${c.title.replace("\"", "\"\"")}\"", c.title),
        ) {
            val id = it.long(0)
            MoreOfArticle.Passage(Chunk("pack:$packId:$id", c.docId, c.title, it.string(1)!!, it.string(2)?.ifBlank { null },
                matchType = MatchType.SEMANTIC), id, RagPure.cosineInt8(q, it.blob(3)!!))
        }

    /**
     * [c]'s article from every pack that has that title (wiki-vital5-en-5500c-r2 holds only introductions, a fuller pack the whole
     * article), the found copy first ([MoreOfArticle.articleOf]); the same text once.
     */
    private fun articleEverywhere(c: Chunk, q: FloatArray): List<MoreOfArticle.Passage> {
        val own = runCatching { more.articleOf(c, q) }.getOrDefault(emptyList())
        val ownPack = MoreOfArticle.packOf(c)?.first
        val seen = own.map { it.chunk.body }.toHashSet()
        val others = packs().filterIsInstance<OpenPack.Format1>().filter { it.id != ownPack }
        val extra = others.flatMap { p -> runCatching { titledIn(p.id, p.db, c, q) }.getOrDefault(emptyList()) }.filter { seen.add(it.chunk.body) }
        // Other packs' passages keep their own order after the found copy's.
        return own + extra.mapIndexed { i, p -> p.copy(order = Long.MAX_VALUE / 2 + i) }
    }

    /**
     * Arm N: D's compression (the app's sources, Compress.forAnswer) plus the sentences that carry a figure (a number of
     * 2+ digits, a percentage, a unit, a year) and look relevant to the question, from the found passages, the best
     * passages of the top 2 articles and the fact lists (infobox, table rows) of the top 3, inside D's own budget (450
     * tokens for a lookup, 700 otherwise) when [total] is null: if D's selection leaves less than [NumberFacts.reserve] of the budget free, D runs again on the smaller budget, and the
     * freed tokens go to figures. [total] (N-1000) lets the figures fill up to that many source tokens, D untouched.
     *
     * A figure sentence qualifies when it shares a question word that isn't in its article's title, or when the
     * question asks for a measure ([NumberFacts.hints]: how tall, population, when, how much …) and the sentence has
     * that measure's words or units. Order: measure match, shared words, the passage's similarity to the question, found
     * passages, the top article and fact lists first. v3: the top 2 articles are also scanned whole for the measure's
     * figures (not dates, not bare counts), in every pack that has the article's title; a measure question takes only that
     * measure's figures; question words match by their first 6 letters too; a sentence whose figures were already added
     * is skipped.
     */
    fun nContext(total: Int? = null): (String, List<Chunk>, String) -> Compress.Result = { query, found, task ->
        val budget = if (task == "lookup") Compress.FAST_LOOKUP_TOKENS else Compress.FAST_OTHER_TOKENS
        val limit = total ?: budget
        val full = Compress.forAnswer(query, found, task)
        if (found.isEmpty()) full
        else {
            val q = embed(query)
            val qTerms = Compress.tokenizeTerms(query).toSet()
            val hints = NumberFacts.hints(query)
            val strong = NumberFacts.hints(query, wide = true)
            // The pool: the found passages, then each top-2 article's lead and its 10 passages closest to the question,
            // and the fact lists (the infobox passage, linearised table rows) of the top 3 articles.
            val articles = found.map { it.docId }.distinct().take(3).map { doc -> found.first { it.docId == doc } }
            val foundIds = found.map { it.chunkId }.toHashSet()
            val topDoc = found.first().docId
            val pool = LinkedHashMap<String, Pair<Chunk, Double>>()
            found.forEach { pool[it.chunkId] = it to 1.0 }
            val factLists = HashSet<String>()
            // The top 2 articles' other passages: only their sentences with the measure the question asks for (scanned whole).
            val measureOnly = LinkedHashMap<String, Pair<Chunk, Double>>()
            for ((ai, a) in articles.withIndex()) {
                val all = articleEverywhere(a, q)
                all.filter { NumberFacts.isFactList(it.chunk.body) }.sortedByDescending { it.sim }.take(3).forEach { p ->
                    factLists += p.chunk.chunkId
                    pool[p.chunk.chunkId] = p.chunk to 1.0
                }
                if (ai >= 2) continue
                val lead = all.minByOrNull { it.order }
                val near = listOfNotNull(lead) + all.filter { it != lead }.sortedByDescending { it.sim }.take(10)
                near.forEach { p -> pool.putIfAbsent(p.chunk.chunkId, p.chunk to p.sim) }
                if (strong.isNotEmpty()) all.forEach { p -> if (p.chunk.chunkId !in pool) measureOnly.putIfAbsent(p.chunk.chunkId, p.chunk to p.sim) }
            }
            found.filter { NumberFacts.isFactList(it.body) }.forEach { factLists += it.chunkId }
            data class Cand(val chunk: Chunk, val text: String, val score: Double, val hint: Boolean, val shared: Int)
            val cands = ArrayList<Cand>()
            for ((c, sim) in pool.values + measureOnly.values) {
                val wide = c.chunkId in measureOnly
                val titleTerms = Compress.tokenizeTerms(c.title).toSet()
                val own = qTerms - titleTerms
                // A fact list's lines stay apart (Compress's unwrapping would join "key: value" lines that start lower-case).
                val list = c.chunkId in factLists
                val units = if (list) c.body.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                else Compress.splitSentences(c.body).flatMap(NumberFacts::splitFields)
                for (s in units) {
                    val figure = NumberFacts.hasFigure(s)
                    // A fact-list line without a figure ("capital: Nairobi") counts when it shares a question word.
                    if (!figure && !list) continue
                    val terms = Compress.tokenizeTerms(s).toSet()
                    // Shared question words, by their first 6 letters too ("populated" / "population").
                    val shared = own.count { t -> t in terms || (t.length >= 6 && terms.any { it.length >= 6 && it.take(6) == t.take(6) }) }
                    val hint = figure && (if (wide) strong else hints).any { it.containsMatchIn(s) }
                    if (wide && !hint) continue
                    if (shared == 0 && !hint) continue
                    // A question that asks for a measure takes only that measure's figures (and fact-list lines it names).
                    if (strong.isNotEmpty() && figure && !hint && !(list && shared > 0)) continue
                    cands += Cand(c, s, (if (hint) 4.0 else 0.0) + 1.5 * shared + sim + (if (c.chunkId in foundIds) 0.5 else 0.0) +
                        (if (c.docId == topDoc) 1.0 else 0.0) + (if (list) 0.5 else 0.0), hint, shared)
                }
            }
            fun cost(s: String) = Compress.approxTokens(s) + 1
            val coreText = full.chunks.joinToString(" ") { it.body }
            val fresh = cands.filter { it.text !in coreText && Compress.approxTokens(it.text) <= NumberFacts.MAX_SENTENCE_TOKENS }
                .distinctBy { it.text }.sortedByDescending { it.score }
            val want = fresh.take(NumberFacts.MAX_FIGURES).sumOf { cost(it.text) }
            // D keeps its selection when the figures fit in what it left free; otherwise D gets the budget minus the
            // reserve (or minus what the figures need, if less).
            val core = if (total != null || want == 0 || limit - full.tokensAfter >= minOf(want, NumberFacts.reserve(budget))) full
            else Compress.compress(query, found, tokenBudget = budget - minOf(want, NumberFacts.reserve(budget)))
            val coreNow = core.chunks.joinToString(" ") { it.body }
            var used = core.tokensAfter
            val chunks = core.chunks.toMutableList()
            val perArticle = HashMap<String, Int>()
            val picked = ArrayList<Cand>()
            val figureSets = HashSet<List<String>>()
            for (cnd in fresh) {
                if (picked.size >= NumberFacts.MAX_FIGURES) break
                if (cnd.text in coreNow) continue
                // The same figures said again (a table's repeated cell, the same fact in two passages) once only.
                val figs = NumberFacts.figures(cnd.text)
                if (figs.isNotEmpty() && figs in figureSets) continue
                if ((perArticle[cnd.chunk.docId] ?: 0) >= NumberFacts.MAX_PER_ARTICLE) continue
                val at = chunks.indexOfFirst { it.docId == cnd.chunk.docId }
                val c = cost(cnd.text) + if (at < 0) Compress.approxTokens(cnd.chunk.title) + 1 else 0
                if (used + c > limit) continue
                if (at >= 0) chunks[at] = chunks[at].copy(body = chunks[at].body + " " + cnd.text)
                else chunks += cnd.chunk.copy(body = cnd.text)
                used += c
                picked += cnd
                if (figs.isNotEmpty()) figureSets += figs
                perArticle[cnd.chunk.docId] = (perArticle[cnd.chunk.docId] ?: 0) + 1
            }
            put("hints", NumberFacts.hintNames(query))
            put("candidates", fresh.size)
            put("figuresAdded", picked.size)
            put("figuresByHint", picked.count { it.hint })
            put("figures", picked.map { it.text.take(160) })
            put("dTokens", full.tokensAfter)
            put("coreTokens", core.tokensAfter)
            put("dTrimmed", core !== full)
            put("poolPassages", pool.size)
            put("scannedForMeasure", measureOnly.size)
            put("figuresFromScan", picked.count { it.chunk.chunkId in measureOnly })
            put("factLists", factLists.size)
            put("figuresFromFactLists", picked.count { it.chunk.chunkId in factLists })
            Compress.Result(chunks, core.keptIndices, core.tokensBefore, chunks.sumOf { Compress.approxTokens("${it.title}\n${it.body}") })
        }
    }
}

/** Arm N's figure test, the question's measure hints, and the split of key-value runs (the Factbook's fields). */
object NumberFacts {
    const val MAX_FIGURES = 6
    const val MAX_PER_ARTICLE = 4
    const val MAX_SENTENCE_TOKENS = 90

    /** The share of D's budget kept free for figures when D fills it: 160 tokens of 450, 245 of 700. */
    fun reserve(budget: Int) = (budget * 0.35).toInt()

    private val FIGURE = Regex(
        """\d[\d,.]*\d|\d+\s?(?:%|°|percent|km|m\b|mi\b|ft\b|kg|lb|t\b|cm|mm|ha\b)|[$€£¥]\s?\d|\d\s?(?:million|billion|thousand|trillion)""",
        RegexOption.IGNORE_CASE,
    )

    /** A sentence with a figure: a number of 2+ digits (a year, a count, a measure), a percentage, money or a unit. */
    fun hasFigure(s: String) = FIGURE.containsMatchIn(s)

    private val NUMBER = Regex("""\d[\d,.]*\d|\d""")

    /** The sentence's numbers of 2+ digits, commas dropped, sorted: two sentences with the same set say the same figures. */
    fun figures(s: String): List<String> =
        NUMBER.findAll(s).map { it.value.trimEnd('.', ',').replace(",", "") }.filter { it.count(Char::isDigit) >= 2 }.distinct().sorted().toList()

    private val KEY_VALUE = Regex("""^[^.:;]{1,40}: \S""")

    /**
     * An infobox passage ("area km2: 377,975" lines) or linearised table rows ("Year: 1961; Event: …"): 3+ lines, most
     * of them "key: value" without a closing full stop, or rows of "key: value; key: value".
     */
    fun isFactList(body: String): Boolean {
        val lines = body.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 3) return false
        val kv = lines.count { KEY_VALUE.containsMatchIn(it) && !it.endsWith(".") }
        val rows = lines.count { "; " in it && it.split(": ").size >= 3 }
        return kv * 2 > lines.size || rows * 2 > lines.size
    }

    private val FIELD = Regex("""(?<=[\w)%.])\s+(?=[A-Z][A-Za-z ,()'/-]{2,40}(?: [—–-] [A-Za-z ,()'/-]{2,40})?: )""")

    /** A long run of "Field: value Field — part: value" (Factbook) cut into its fields; short sentences stay whole. */
    fun splitFields(s: String): List<String> =
        if (Compress.approxTokens(s) <= 60) listOf(s)
        else s.split(FIELD).map { it.trim() }.filter { it.isNotEmpty() }.flatMap { p ->
            if (Compress.approxTokens(p) <= MAX_SENTENCE_TOKENS) listOf(p) else p.split(Regex("""(?<=;)\s+""")).map { it.trim() }
        }

    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val HINTS: List<Triple<String, Regex, Regex>> = listOf(
        Triple("height", r("""\bhow (tall|high)\b|\bheight|\belevation|\baltitude|\btallest|\bhighest"""),
            r("""\d\s?(m|ft|metres?|meters?|feet)\b|\b(height|elevation|tall|high)\b""")),
        Triple("length", r("""\bhow (long|far|deep|wide)\b|\blength|\bdistance|\blongest|\bdepth|\bwidth"""),
            r("""\d\s?(km|mi|miles?|kilometres?|kilometers?|m|ft|metres?|meters?|years?|days?|hours?)\b|\b(long|length|distance|deep|depth)\b""")),
        Triple("area", r("""\bhow (big|large)\b|\barea\b|\bsize\b|\blargest|\bbigger|\bsmaller"""),
            r("""km2|km²|sq\b|square|\barea\b|hectares?|acres?|\bmi2|largest|\d\s?(km|mi)\b""")),
        Triple("population", r("""\bpopulation|\bpopulous|\bpopulated|\bdensity|\bdensely|\binhabitants|\bhow many people|\b(more|fewer|most) people|\bresidents"""),
            r("""\b(population|inhabitants|people|residents|census|populous|density|densely)\b|per (sq|square)|/km|\d\s?(million|billion)""")),
        Triple("date", r("""\bwhen\b|\bwhat year|\bwhich year|\bfounded|\bborn\b|\bdied\b|\bdate\b|\bcentury|\bhow old|\bsince when|\bbuilt\b|\bestablished"""),
            r("""\b(1\d{3}|20\d{2})\b|\bcentury\b|\b\d+\s?(BC|BCE|AD|CE)\b""")),
        Triple("money", r("""\bhow much (money|does|do|did|is|are|will|would)\b|\bcost|\bprice|\bgdp\b|\beconomy|\bincome|\bbudget|\bworth\b|\bspend"""),
            r("""[$€£¥]|\b(usd|dollars?|euros?|gdp|billion|million|percent)\b|%""")),
        Triple("temperature", r("""\btemperature|\bhow (hot|cold)\b|\bclimate|\bweather|\bdegrees"""),
            r("""°|\bdegrees?\b|\b\d+\s?(C|F)\b""")),
        Triple("share", r("""\bpercent|\bpercentage|\bproportion|\bshare of\b|\brate\b|\bhow common|\bprevalence"""),
            r("""%|\bpercent|\bper (cent|capita|100|1,000)|\bin \d+\b""")),
        Triple("weight", r("""\bweigh|\bweight|\bmass\b|\bheav(y|ier|iest)"""),
            r("""\d\s?(kg|lb|lbs|tonnes?|tons?|g|grams?|pounds?|kilograms?)\b|\bweigh""")),
        Triple("speed", r("""\bspeed|\bhow fast|\bfastest|\bfaster"""),
            r("""km/h|mph|\bspeed|\bm/s\b|\bknots?\b""")),
        Triple("dose", r("""\bdose|\bdosage|\bhow (often|many times)|\bmg\b"""),
            r("""\d\s?(mg|g|ml|mcg|µg|iu|units?)\b|\bevery \d+|\btimes (a|per) day""")),
        Triple("count", r("""\bhow many\b|\bnumber of\b|\bcount\b"""), r("""\d""")),
    )

    fun hintNames(query: String) = HINTS.filter { it.second.containsMatchIn(query) }.map { it.first }

    /**
     * The patterns a figure sentence may match for the measure the question asks for. [wide] (a whole article scanned)
     * leaves out "how many" (any number) and dates (any year), which only a shared question word can make relevant.
     */
    fun hints(query: String, wide: Boolean = false) =
        HINTS.filter { (!wide || it.first !in setOf("count", "date")) && it.second.containsMatchIn(query) }.map { it.third }
}
