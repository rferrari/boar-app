package team.sopa.boar.engine.rag

import team.sopa.boar.engine.db.SqlDatabase
import kotlin.math.ceil

/** An installed knowledge pack, opened: format 1 (FTS5 + int8 vectors) or format 2 (WikiPack). */
sealed class OpenPack(val id: String) {
    class Format1(id: String, val db: SqlDatabase) : OpenPack(id)
    class Format2(id: String, val pack: WikiPack) : OpenPack(id)
}

/**
 * Hybrid retrieval over the knowledge base and the installed packs (port of src/rag/retrieve.ts): lexical and
 * semantic results fused after the relevance gate, articles the question names first, what-to-do sections and lay
 * sources kept for action questions, and a second, English search for Portuguese questions. Nothing here touches
 * the network. Synchronous; run it off the main thread.
 */
class Retriever(
    private val kb: KnowledgeBase,
    /** Installed packs in the order the app lists them (catalog first, then local files by name). */
    private val packs: () -> List<OpenPack>,
    private val embed: (String) -> FloatArray,
    private val lexicon: () -> Map<String, String>,
    /**
     * The similarity floors of the search model that embedded the knowledge base and the packs
     * (SearchModelFloors.forModel of its SHA-256). bge-small's are today's.
     */
    private val floors: SearchModelFloors = SearchModelFloors.BGE_SMALL,
) {
    /**
     * V24 (PassageRerank): when every installed format-2 pack stores its passages' vectors from this search model, the
     * search takes PassageRerank.POOL passages and keeps the [retrieve] topK closest to the question by those vectors.
     * On by default; false only to compare with the search before it (the desktop's RetrievalProbe).
     */
    @Volatile var passageRerank: Boolean = true

    /** NothingRelevant applies once the question's language's packs hold this many articles (tests lower it). */
    @Volatile var nothingRelevantMinArticles: Long = NothingRelevant.MIN_ARTICLES

    /**
     * Loads what the first search would otherwise load, so it can run when the app opens or a pack is installed: the
     * Portuguese-to-English names' index (F3: 3.6 s of the first Portuguese search), the knowledge base's embeddings and
     * each pack's lead vectors when the search model has a meaning floor (most of the first search's 2 s). Each is read once; a search that arrives meanwhile waits
     * for the part it needs instead of reading it again. Idempotent; run it off the main thread.
     */
    fun warmUp() {
        runCatching { PtLexicon.prepare(lexicon()) }
        runCatching { kb.warmUp() }
        // The lead vectors serve only the meaning path: without a meaning floor they would be held for nothing.
        if (floors.packMeaningFloor != null) for (p in runCatching { packs() }.getOrDefault(emptyList())) if (p is OpenPack.Format2) runCatching { p.pack.warmUp() }
    }

    /**
     * What one search computes once for both its passes: a text's embedding, and the knowledge base's results for a text
     * (the English-names pass searches again; when its text is one already searched, nothing is embedded or scanned again).
     * The packs remember their own meaning scans by vector and their stems by text (WikiPack).
     */
    private inner class SearchRun {
        private val vectors = HashMap<String, FloatArray>()
        private val kbLexical = HashMap<Triple<String, Int, Boolean>, List<Chunk>>()
        private val kbSemantic = HashMap<Pair<Triple<String, Int, Double>, Boolean>, List<Chunk>>()

        fun given(text: String, vec: FloatArray?) { if (vec != null) vectors[text] = vec }
        fun vec(text: String): FloatArray = vectors.getOrPut(text) { SearchTiming.time("embed") { embed(text) } }
        /** [text]'s vector if this search already has it; never embeds. */
        fun cached(text: String): FloatArray? = vectors[text]
        fun lexical(text: String, vec: FloatArray, limit: Int, ownOnly: Boolean) =
            kbLexical.getOrPut(Triple(text, limit, ownOnly)) { SearchTiming.time("kb") { kb.lexicalSearch(text, vec, limit, ownOnly) } }
        fun semantic(text: String, vec: FloatArray, limit: Int, floor: Double, ownOnly: Boolean) =
            kbSemantic.getOrPut(Triple(text, limit, floor) to ownOnly) { SearchTiming.time("kb") { kb.semanticSearch(vec, limit, floor, ownOnly) } }
    }

    /** [params]: fusion weights and similarity floors; the default is the retrieval the golden tests pin. */
    fun retrieve(
        query: String, topK: Int = 6, queryVec: FloatArray? = null, includeWikiPacks: Boolean = true, params: RetrievalParams = RetrievalParams.DEFAULT,
        /**
         * The place the user's file part takes when the caller keeps fewer than [topK] (a Labs search stage gets twice the
         * passages to choose from and keeps the first half): the last of these, not the last of [topK].
         */
        ownPlace: Int = topK,
    ): List<Chunk> {
        // The model's own floors replace bge-small's defaults; floors set by hand stay.
        @Suppress("NAME_SHADOWING") val params = params.withModelFloors(floors)
        val run = SearchRun().apply { given(query, queryVec) }
        if (!params.ownOnly) {
            // A question about BOAR itself: its own passages (guide and FAQ, BoarPack) first, then the search as before.
            if (!BoarPack.aboutBoar(query)) {
                // V24: a wider search ranked by each passage's own vector, when the packs store them (else null: as before).
                val rerank = (if (passageRerank && includeWikiPacks) PassageRerank.of(packs(), kb, floors.modelSha256) else null)
                    ?: return nothingRelevant(query, withOwnFilePlace(run, query, OwnFiles.dropCoveredCards(retrieveAll(run, query, topK, queryVec, includeWikiPacks, params)), minOf(ownPlace, topK)), includeWikiPacks, run)
                val pool = OwnFiles.dropCoveredCards(retrieveAll(run, query, maxOf(PassageRerank.POOL, topK), queryVec, includeWikiPacks, params))
                val qv = run.vec(query)
                return nothingRelevant(query, withOwnFilePlace(run, query, SearchTiming.time("rerank") { Comparison.keepBothSides(query, rerank.rerank(pool, qv, topK, query), pool) }, minOf(ownPlace, topK)), includeWikiPacks, run)
            }
            val vec = run.vec(query)
            val lang = if (team.sopa.boar.engine.answer.AnswerLanguage.of(query) == team.sopa.boar.engine.answer.AnswerLanguage.Lang.PT) "pt" else "en"
            // A question to BOAR about itself reads "What BOAR is" and "Plugins" first (adam, 30 Nov): every BOAR passage is a candidate.
            val boar = if (BoarPack.selfQuestion(query)) BoarPack.forSelfQuestion(kb.boarSearch(query, vec, SELF_CANDIDATES), lang, SELF_MAX, floors.minSemanticSimilarity)
                else BoarPack.rank(kb.boarSearch(query, vec, topK * 2), lang, floors.minSemanticSimilarity).take(BOAR_MAX)
            val rest = OwnFiles.dropCoveredCards(retrieveAll(run, query, topK, vec, includeWikiPacks, params))
            // "What does my imports say about X?" names a BOAR feature and asks about a file: the file's part keeps its
            // place after BOAR's passages (CodeRabbit).
            val all = (boar + rest).distinctBy { it.chunkId }
            return withOwnFilePlace(run, query, all, minOf(ownPlace, topK)).take(maxOf(topK, 1))
        }
        // A question about the user's files (FileQuestion): a file it names is searched alone; a question about all the files brings each one's
        // opening part after what the search found, since no single passage is close to "summarize my files".
        val files = kb.ownFiles()
        val vec = run.vec(query)
        params.ownFile?.let { f ->
            val docs = OwnFiles.docsOf(f, files)
            val ranked = kb.rankWithin(docs, vec, topK + 1)
            // No part is close to "summarize my housing file": how the file starts says what it is.
            val first = if (params.opening) kb.openingParts(docs.take(1)) else emptyList()
            return (first + ranked).distinctBy { it.chunkId }.take(topK)
        }
        val found = OwnFiles.dropCoveredCards(retrieveAll(run, query, topK, vec, includeWikiPacks, params))
        if (!OwnFiles.aboutTheFiles(query)) return found
        return OwnFiles.withOpenings(found, kb.openingParts(files.map { it.docId }), topK, maxOf(topK, OwnFiles.OVERVIEW_MAX_FILES))
    }

    /**
     * An imported file in every style: the best part of the user's files at the search model's
     * [SearchModelFloors.ownFilePlace] or more (one with the question's words first) takes the place of a weaker part of the same import in [found], else the last of the
     * [topK] places. Library articles the question
     * names took all of them, so "What was my LDL cholesterol?" never reached the blood test that held it (12 Dec,
     * OwnFilesProbe). Before NothingRelevant, so a word only the file has doesn't decline the question.
     */
    private fun withOwnFilePlace(run: SearchRun, query: String, found: List<Chunk>, topK: Int): List<Chunk> {
        val floor = floors.ownFilePlace ?: return found
        if (topK <= 0) return found
        // Each file has a card (OwnFiles.card), which can be closer to the question than any of its parts: read past them all.
        val cards = runCatching { kb.ownFiles().size }.getOrDefault(0)
        val vec = run.vec(query)
        // A part that has the question's words goes first, when it is close enough too: the trip's opening (0.890) was
        // closer by meaning than the part with the flight number (0.859), which the keyword search found (12 Dec).
        // Only hits at the floor count toward the limit: parts under it with the question's words can't use it up.
        val best = SearchTiming.time("kb") { kb.lexicalSearch(query, vec, cards + 1, true, floor) }.firstOrNull { !OwnFiles.isCard(it) }
            ?: run.semantic(query, vec, cards + 1, floor, true).firstOrNull { !OwnFiles.isCard(it) }
            // No part that close: one with the question's words, from the search floor (the My imports style's own bar). A
            // small PDF is one part, so one line of it is far from its question: 0.816 for the company's phone (F3, Dec 13).
            ?: SearchTiming.time("kb") { kb.lexicalSearch(query, vec, cards + 1, true, floors.minSemanticSimilarity) }.firstOrNull { !OwnFiles.isCard(it) }
        val fact = floors.ownFactPlace?.takeIf { OwnFiles.asksOwnFact(query) } ?: return if (best == null) found else OwnFiles.place(found, best, topK)
        // A fact about the user: two files get a place, since the closest one isn't always the one that has it (the blood
        // test for "my blood type"), and a lower bar when none is that close.
        val near = run.semantic(query, vec, cards + OWN_FACT_PARTS, if (best == null) fact else floor, true).filter { !OwnFiles.isCard(it) }
        val first = best ?: near.firstOrNull() ?: return found
        val second = near.firstOrNull { OwnFiles.fileOf(it) != OwnFiles.fileOf(first) }
        val placed = OwnFiles.place(found, first, topK)
        return if (second == null) placed else OwnFiles.placeSecond(placed, second, topK)
    }

    /**
     * NothingRelevant: no passages when the question names a word no installed pack has and nothing found spells it
     * (an invented name gets its closest look-alike otherwise). [found] as it is when the switch is off.
     */
    private fun nothingRelevant(query: String, found: List<Chunk>, includeWikiPacks: Boolean, run: SearchRun): List<Chunk> =
        SearchTiming.time("nothingRelevant") { declineOrKeep(query, found, includeWikiPacks) }.also { sent ->
            // Nothing sent: the answer's note may read the question as health by its meaning (HealthMeaning), from the
            // vector this search already computed (none is embedded for it).
            if (sent.isEmpty()) HealthMeaning.remember(query, run.cached(query), floors.modelSha256)
        }

    private fun declineOrKeep(query: String, found: List<Chunk>, includeWikiPacks: Boolean): List<Chunk> {
        if (!NothingRelevant.enabled || !includeWikiPacks) return found
        val missing = NothingRelevant.missingWords(query, runCatching { packs() }.getOrDefault(emptyList()), found, nothingRelevantMinArticles)
        if (missing.isEmpty()) return found
        // The answer's note names them (NothingRelevant.userNote).
        NothingRelevant.remember(query, NothingRelevant.questionWords(query, missing))
        return emptyList()
    }

    /** The user's switched-on files ([active] false: the switched-off ones), for FileQuestion and the prompt's list (OwnFiles.note). */
    fun ownFiles(active: Boolean = true): List<OwnFiles.File> = kb.ownFiles(active)

    /** The prompt's note for a question about the files: their names, and the named one's section titles. */
    fun filesNote(question: FileQuestion): String? {
        val files = ownFiles()
        val f = (question as? FileQuestion.Named)?.file ?: return OwnFiles.note(files)
        return OwnFiles.noteOn(f, kb.card(OwnFiles.docsOf(f, files)))
    }

    private fun retrieveAll(run: SearchRun, query: String, topK: Int, queryVec: FloatArray?, includeWikiPacks: Boolean, params: RetrievalParams): List<Chunk> {
        // Packs in two languages: the question's own language's packs first, the other's fill the places left (PackLanguageOrder).
        val order = if (params.ownOnly || !includeWikiPacks) null else PackLanguageOrder.of(query, packs())
        val main = retrieveOne(run, query, topK, queryVec, includeWikiPacks, null, null, null, params, order)
        // A Portuguese question against English sources: search again with the English names it mentions and put
        // those results first. The English embedder and keyword index barely match Portuguese words.
        if (!RagPure.searchesInPortuguese(query)) return main
        // A standard's number (EIP-1559, ERC-20, BIP-32) names its page exactly: it goes before any lexicon name.
        val ids = Identifiers.identifiersIn(query)
        // A comparison's sides first, each read on its own: "Brasil e Rússia comparados" lost Brasil (X6, Dec 3).
        val sides = Comparison.englishSideNames(query, lexicon())
        val names = ids + (sides + PtLexicon.englishNamesIn(query, lexicon())).distinct().filter { it !in ids }.take(maxOf(4, sides.size))
        if (names.isEmpty()) return main
        val action = WikiPackText.ACTION_INTENT.containsMatchIn(query)
        val found = SearchTiming.time("englishNames") {
            retrieveOne(run, names.joinToString(" "), topK, null, includeWikiPacks, names, action, Explain.EXPLAIN_INTENT.containsMatchIn(query), params, order)
        }
        val named = names.map { it.lowercase() }.toSet()
        // What-to-do sections first in an action question, then articles named exactly; disambiguation lists never.
        fun rank(c: Chunk) = if (action && c.action) 0 else if (c.title.lowercase() in named) 1 else 2
        // With a Portuguese pack installed, an English pack's exact title doesn't take one of the leading places either.
        val english = found.filter { !isDisambiguation(it) }.sortedBy(::rank).let { order?.questionLanguageFirst(it) ?: it }
        val first = if (action) english.filter { it.action } else english
        val seen = HashSet<String>()
        // The English names' hits lead, except a hit from a pack in another language: it fills after.
        val merged = (first.take(ceil(topK * 2 / 3.0).toInt()) + main + english).filter { !isDisambiguation(it) && seen.add(it.chunkId) }
            .let { order?.questionLanguageFirst(it) ?: it }
        fun byId(c: Chunk) = ids.any { Identifiers.titleHasIdentifier(c.title, it) }
        // At most 2 passages of one article, across packs: the named article from every pack filled the pool (Dec 8).
        val capped = PassageRerank.capPerArticle(Dedupe.dedupeArticleCopies(merged.filter(::byId) + merged.filterNot(::byId)), topK) { order?.otherLanguage(it) == true }
        // BOAR-168: the English names lead the merge, so a side only the question's own words found can fall past the cut.
        return Comparison.keepBothSides(query, capped, main)
    }

    private fun retrieveOne(
        run: SearchRun, query: String, topK: Int, queryVec: FloatArray?, includeWikiPacks: Boolean, titles: List<String>?, action: Boolean?, explain: Boolean?,
        params: RetrievalParams, order: PackLanguageOrder? = null,
    ): List<Chunk> {
        // A later step could skip the embedding when params.semanticWeight is 0 (KEYWORD): lexical hits still read
        // their similarity from it for the relevance gate, so that needs a decision first.
        val vec = queryVec ?: run.vec(query)
        val lexical = run.lexical(query, vec, topK * 2, params.ownOnly)
        val semantic = run.semantic(query, vec, topK * 2, params.minSemanticSimilarity, params.ownOnly)
        // Personal Files: the user's own files only, never the packs.
        val installed = if (params.ownOnly) emptyList() else packs()
        // A failing pack is skipped, never fatal.
        val f1 = installed.filterIsInstance<OpenPack.Format1>().mapNotNull { p ->
            runCatching { Packs.searchFormat1(p.db, p.id, query, vec, topK * 2, explain, params.minSemanticSimilarity) }.getOrNull()
        }
        val wikiPacks = if (!includeWikiPacks) emptyList() else installed.filterIsInstance<OpenPack.Format2>()
        val searched = HashMap<String, List<PackHit>>()
        fun search(p: OpenPack.Format2) {
            runCatching {
                p.pack.searchDetailed(
                    query,
                    PackSearchOptions(
                        titles = titles ?: emptyList(), k = topK, action = action, explain = explain, queryVec = vec,
                        semanticKeep = floors.packSemanticKeep, meaningFloor = floors.packMeaningFloor,
                    ),
                ).hits
            }.getOrNull()?.let { searched[p.id] = it }
        }
        // Packs in two languages: the question's own language's packs are searched first; another language's only when
        // its hits can still reach the result (below).
        val (otherPacks, ownPacks) = wikiPacks.partition { order?.otherLanguagePack(it.id) == true }
        ownPacks.forEach(::search)
        // The packs' hits in their install order (the order the merge reads them in), of the packs searched.
        fun wiki() = wikiPacks.mapNotNull { p -> searched[p.id]?.let { p.id to it } }
        fun chunks(keep: (PackHit) -> Boolean) = wiki().flatMap { (id, hits) -> hits.filter(keep).map { Packs.packHitToChunk(id, it) } }

        // The knowledge base and format-1 packs pass the relevance gate first; large-pack hits have their own
        // ranking and no similarity, so they aren't gated here.
        // With keyword weight 0 (MEANING) the large-pack hits still compete at the meaning weight: they are the
        // library's only results here (the pack ranks them with the question's embedding too), not keyword-only ones.
        val keywordOff = params.lexicalWeight <= 0.0
        // The user's own documents (a collection they imported): a keyword hit that already covers the question's key
        // words reaches the model without the similarity floor. Their parts are long and mixed, so a short question
        // scored under the floor against the very post it names (X6, Oct 21). The library and the packs keep the floor.
        val (own, shared) = lexical.partition { it.collectionId != null }
        // Packs in two languages: the other language's keyword hits are fused on their own, after, so they neither take
        // a place from the question's own language nor change its scores (fuse scales each list by its best hit).
        // The fusion reads only the question's own language's hits: it is the same before and after the other's search.
        val wikiLexical = chunks { it.via != "title" }.filter { order?.otherLanguage(it) != true }
        val fused = RagPure.fuse(
            (if (keywordOff) emptyList() else own + RagPure.gateByRelevance(shared + f1.flatMap { it.lexical }, params.answerMinSimilarity)) + wikiLexical,
            // Only the user's files can come back in Personal Files, so their meaning hits pass at the search floor
            // (0.55): a lower floor can't pull in the library there.
            RagPure.gateByRelevance(semantic + f1.flatMap { it.semantic }, if (params.ownOnly) params.minSemanticSimilarity else params.answerMinSimilarity),
            topK,
            if (keywordOff) params.semanticWeight else params.lexicalWeight,
            params.semanticWeight,
        )
        // A what-to-do question: up to three pack sections that say what to do, right after the named articles.
        val isAction = action ?: WikiPackText.ACTION_INTENT.containsMatchIn(query)
        // The other language's hits only fill the places the question's own language leaves (PackLanguageOrder), so its
        // packs aren't searched when the own language already fills them: the result is the same, without their search
        // (F3: an English pack's meaning scan and SQL, about 150 ms a question). Not in a what-to-do question: its
        // three what-to-do sections are taken across every pack's hits, the other language's included.
        if (otherPacks.isNotEmpty() && (isAction || !ownLanguageFills(chunks { it.via == "title" }, fused, topK))) otherPacks.forEach(::search)

        // Passages from articles the question names come first, in the pack's own order; a named disambiguation page
        // is a list of links, not a source. The pack's keyword hits compete with everything else.
        val named = chunks { it.via == "title" }.filter { !isDisambiguation(it) }
        val wikiOther = chunks { it.via != "title" }.filter { order?.otherLanguage(it) == true }
        val fusedOther = if (wikiOther.isEmpty()) emptyList()
            else RagPure.fuse(wikiOther, emptyList(), topK, if (keywordOff) params.semanticWeight else params.lexicalWeight, params.semanticWeight)
        val steps = if (isAction) chunks { it.via != "title" && it.action }.take(3) else emptyList()
        val first = (named + steps).distinctBy { it.chunkId }
        val seen = first.map { it.chunkId }.toHashSet()
        // One copy per article passage across libraries, before the cut.
        // An other-language named article doesn't widen the cut: it only fills a place left.
        val candidates = (first + (fused + fusedOther).filter { it.chunkId !in seen }).let { order?.questionLanguageFirst(it) ?: it }
        val keepNamed = if (order == null) named.size else named.count { !order.otherLanguage(it) }
        val result = Dedupe.dedupeArticleCopies(candidates).take(maxOf(topK, keepNamed)).toMutableList()
        // The lay sources the pack search added past its limit (a first-aid manual next to the clinical article) stay.
        if (isAction) {
            val inResult = result.map { it.chunkId }.toHashSet()
            val lay = chunks { it.source in WikiPackText.LAY_SOURCES }.filter { it.chunkId !in inResult && order?.otherLanguage(it) != true }
            result += Dedupe.dedupeArticleCopies(result + lay).drop(result.size).take(2)
        }
        return result
    }

    /**
     * The question's own language's candidates fill the result on their own: the articles it names, then the fusion, one
     * copy per article, at least as many as the result keeps. The other language's hits come after all of them
     * (questionLanguageFirst) and one copy per article keeps the first, so they can't reach the cut.
     */
    private fun ownLanguageFills(named: List<Chunk>, fused: List<Chunk>, topK: Int): Boolean {
        val first = named.filter { !isDisambiguation(it) }.distinctBy { it.chunkId }
        val seen = first.map { it.chunkId }.toHashSet()
        val keep = maxOf(topK, named.count { !isDisambiguation(it) })
        return Dedupe.dedupeArticleCopies(first + fused.filter { it.chunkId !in seen }).size >= keep
    }

    companion object {
        /** Parts of the user's files read to find a second file for a fact about the user. */
        private const val OWN_FACT_PARTS = 12
        /** BOAR's own passages an answer about it gets at most, before the rest of the search. */
        const val BOAR_MAX = 3
        /** A self-question looks at all of BOAR's passages (guide and FAQ, a few hundred) to find its pinned sections. */
        const val SELF_CANDIDATES = 1000
        /** A self-question's BOAR passages: the pinned sections (what BOAR is, the plugins, how to turn them on) and the search's best. */
        const val SELF_MAX = 5
        private val DISAMBIG_TITLE = Regex("(?i)\\(disambiguation\\)\\z")
        private val REFERS = Regex("(?i)${Js.B0}may (also )?refer to${Js.B1}")

        /** A "may refer to" list or a "(disambiguation)" page: never a source. */
        fun isDisambiguation(c: Chunk) = DISAMBIG_TITLE.containsMatchIn(c.title) || REFERS.containsMatchIn(c.body.take(300))
    }
}
