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
    /** [params]: fusion weights and similarity floors; the default is the retrieval the golden tests pin. */
    fun retrieve(
        query: String, topK: Int = 6, queryVec: FloatArray? = null, includeWikiPacks: Boolean = true, params: RetrievalParams = RetrievalParams.DEFAULT,
    ): List<Chunk> {
        // The model's own floors replace bge-small's defaults; floors set by hand stay.
        @Suppress("NAME_SHADOWING") val params = params.withModelFloors(floors)
        if (!params.ownOnly) {
            // A question about BOAR itself: its own passages (guide and FAQ, BoarPack) first, then the search as before.
            if (!BoarPack.aboutBoar(query)) return OwnFiles.dropCoveredCards(retrieveAll(query, topK, queryVec, includeWikiPacks, params))
            val vec = queryVec ?: embed(query)
            val lang = if (team.sopa.boar.engine.answer.AnswerLanguage.of(query) == team.sopa.boar.engine.answer.AnswerLanguage.Lang.PT) "pt" else "en"
            // A question to BOAR about itself reads "What BOAR is" and "Plugins" first (adam, 30 Nov): every BOAR passage is a candidate.
            val boar = if (BoarPack.selfQuestion(query)) BoarPack.forSelfQuestion(kb.boarSearch(query, vec, SELF_CANDIDATES), lang, SELF_MAX, floors.minSemanticSimilarity)
                else BoarPack.rank(kb.boarSearch(query, vec, topK * 2), lang, floors.minSemanticSimilarity).take(BOAR_MAX)
            val rest = OwnFiles.dropCoveredCards(retrieveAll(query, topK, vec, includeWikiPacks, params))
            return (boar + rest).distinctBy { it.chunkId }.take(topK)
        }
        // Personal Files: a file the question names is searched alone; a question about all the files brings each one's
        // opening part after what the search found, since no single passage is close to "summarize my files".
        val files = kb.ownFiles()
        val vec = queryVec ?: embed(query)
        OwnFiles.named(query, files)?.let { f -> return OwnFiles.dropCoveredCards(kb.rankWithin(OwnFiles.docsOf(f, files), vec, topK + 1)).take(topK) }
        val found = OwnFiles.dropCoveredCards(retrieveAll(query, topK, vec, includeWikiPacks, params))
        if (!OwnFiles.aboutTheFiles(query)) return found
        return OwnFiles.withOpenings(found, kb.openingParts(files.map { it.docId }), topK, maxOf(topK, OwnFiles.OVERVIEW_MAX_FILES))
    }

    /** The user's switched-on files, for the prompt's list of them (OwnFiles.note). */
    fun ownFiles(): List<OwnFiles.File> = kb.ownFiles()

    private fun retrieveAll(query: String, topK: Int, queryVec: FloatArray?, includeWikiPacks: Boolean, params: RetrievalParams): List<Chunk> {
        // Packs in two languages: the question's own language's packs first, the other's fill the places left (PackLanguageOrder).
        val order = if (params.ownOnly || !includeWikiPacks) null else PackLanguageOrder.of(query, packs())
        val main = retrieveOne(query, topK, queryVec, includeWikiPacks, null, null, null, params, order)
        // A Portuguese question against English sources: search again with the English names it mentions and put
        // those results first. The English embedder and keyword index barely match Portuguese words.
        if (!RagPure.searchesInPortuguese(query)) return main
        // A standard's number (EIP-1559, ERC-20, BIP-32) names its page exactly: it goes before any lexicon name.
        val ids = Identifiers.identifiersIn(query)
        val names = ids + PtLexicon.englishNamesIn(query, lexicon()).filter { it !in ids }
        if (names.isEmpty()) return main
        val action = WikiPackText.ACTION_INTENT.containsMatchIn(query)
        val found = retrieveOne(names.joinToString(" "), topK, null, includeWikiPacks, names, action, Explain.EXPLAIN_INTENT.containsMatchIn(query), params, order)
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
        return Dedupe.dedupeArticleCopies(merged.filter(::byId) + merged.filterNot(::byId)).take(topK)
    }

    private fun retrieveOne(
        query: String, topK: Int, queryVec: FloatArray?, includeWikiPacks: Boolean, titles: List<String>?, action: Boolean?, explain: Boolean?,
        params: RetrievalParams, order: PackLanguageOrder? = null,
    ): List<Chunk> {
        // A later step could skip the embedding when params.semanticWeight is 0 (KEYWORD): lexical hits still read
        // their similarity from it for the relevance gate, so that needs a decision first.
        val vec = queryVec ?: embed(query)
        val lexical = kb.lexicalSearch(query, vec, topK * 2, params.ownOnly)
        val semantic = kb.semanticSearch(vec, topK * 2, params.minSemanticSimilarity, params.ownOnly)
        // Personal Files: the user's own files only, never the packs.
        val installed = if (params.ownOnly) emptyList() else packs()
        // A failing pack is skipped, never fatal.
        val f1 = installed.filterIsInstance<OpenPack.Format1>().mapNotNull { p ->
            runCatching { Packs.searchFormat1(p.db, p.id, query, vec, topK * 2, explain, params.minSemanticSimilarity) }.getOrNull()
        }
        val wiki = if (!includeWikiPacks) emptyList() else installed.filterIsInstance<OpenPack.Format2>().mapNotNull { p ->
            runCatching {
                p.id to p.pack.searchDetailed(
                    query,
                    PackSearchOptions(
                        titles = titles ?: emptyList(), k = topK, action = action, explain = explain, queryVec = vec,
                        semanticKeep = floors.packSemanticKeep, meaningFloor = floors.packMeaningFloor,
                    ),
                ).hits
            }.getOrNull()
        }
        fun chunks(keep: (PackHit) -> Boolean) = wiki.flatMap { (id, hits) -> hits.filter(keep).map { Packs.packHitToChunk(id, it) } }

        // Passages from articles the question names come first, in the pack's own order; a named disambiguation page
        // is a list of links, not a source. The pack's keyword hits compete with everything else.
        val named = chunks { it.via == "title" }.filter { !isDisambiguation(it) }
        // Packs in two languages: the other language's keyword hits are fused on their own, after, so they neither take
        // a place from the question's own language nor change its scores (fuse scales each list by its best hit).
        val (wikiLexical, wikiOther) = chunks { it.via != "title" }.partition { order?.otherLanguage(it) != true }
        // The knowledge base and format-1 packs pass the relevance gate first; large-pack hits have their own
        // ranking and no similarity, so they aren't gated here.
        // With keyword weight 0 (MEANING) the large-pack hits still compete at the meaning weight: they are the
        // library's only results here (the pack ranks them with the question's embedding too), not keyword-only ones.
        val keywordOff = params.lexicalWeight <= 0.0
        // The user's own documents (a collection they imported): a keyword hit that already covers the question's key
        // words reaches the model without the similarity floor. Their parts are long and mixed, so a short question
        // scored under the floor against the very post it names (X6, Oct 21). The library and the packs keep the floor.
        val (own, shared) = lexical.partition { it.collectionId != null }
        val fused = RagPure.fuse(
            (if (keywordOff) emptyList() else own + RagPure.gateByRelevance(shared + f1.flatMap { it.lexical }, params.answerMinSimilarity)) + wikiLexical,
            // Only the user's files can come back in Personal Files, so their meaning hits pass at the search floor
            // (0.55): a lower floor can't pull in the library there.
            RagPure.gateByRelevance(semantic + f1.flatMap { it.semantic }, if (params.ownOnly) params.minSemanticSimilarity else params.answerMinSimilarity),
            topK,
            if (keywordOff) params.semanticWeight else params.lexicalWeight,
            params.semanticWeight,
        )
        val fusedOther = if (wikiOther.isEmpty()) emptyList()
            else RagPure.fuse(wikiOther, emptyList(), topK, if (keywordOff) params.semanticWeight else params.lexicalWeight, params.semanticWeight)
        // A what-to-do question: up to three pack sections that say what to do, right after the named articles.
        val isAction = action ?: WikiPackText.ACTION_INTENT.containsMatchIn(query)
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

    companion object {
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
