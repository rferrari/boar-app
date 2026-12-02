package team.sopa.boar.engine.rag

import team.sopa.boar.engine.answer.AnswerLanguage

/**
 * Packs in more than one language installed (both Encyclopedia cores): a question's own language's packs rank first,
 * and another language's pack hits fill only the places left after them (t9 0610: with both cores a Portuguese question
 * got English articles above the Portuguese ones, held-out PT right-article 14/38 with the PT core alone, 9/38 with
 * both). Order, not weight: the packs' scores are each pack's own ranking and don't compare across languages, and the
 * PT-to-EN lexicon gives English names an exact-title match no Portuguese article can beat on score.
 *
 * The knowledge base, format-1 packs and packs without meta.language (older packs, wiki-vital5, converted ones) never
 * move. With no pack in the question's language (a Portuguese question, the English core only) nothing moves either:
 * the English pack is then all there is, and the lexicon is how the question finds it.
 */
class PackLanguageOrder private constructor(private val language: String, private val packLanguage: Map<String, String>) {
    private val prefixes = packLanguage.filterValues { it != language }.keys.map { "pack:$it:" }

    /** A hit from a pack in another language than the question's. */
    fun otherLanguage(c: Chunk): Boolean = prefixes.any { c.chunkId.startsWith(it) }

    /** The pack [id] is in another language than the question's (its hits are [otherLanguage]). */
    fun otherLanguagePack(id: String): Boolean = packLanguage[id].let { it != null && it != language }

    /** [chunks] with the other language's pack hits after everything else, each part in its own order. */
    fun questionLanguageFirst(chunks: List<Chunk>): List<Chunk> = chunks.partition { !otherLanguage(it) }.let { (own, other) -> own + other }

    companion object {
        /** The order for [query] over [packs], or null when nothing moves (one language installed, or the question's can't be told). */
        fun of(query: String, packs: List<OpenPack>): PackLanguageOrder? {
            val languages = packs.filterIsInstance<OpenPack.Format2>().mapNotNull { p -> normalize(p.pack.meta["language"])?.let { p.id to it } }.toMap()
            if (languages.values.toSet().size < 2) return null
            val lang = questionLanguage(query) ?: return null
            if (lang !in languages.values) return null
            return PackLanguageOrder(lang, languages)
        }

        /** "pt", "pt-BR", "PT" read as "pt"; blank as none. */
        fun normalize(language: String?): String? = language?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_')?.takeIf { it.isNotEmpty() }

        /**
         * The language search reads [query] in: Portuguese when search already treats it so (the lexicon path), else
         * the answer's clear language, else the app's setting when it is set; null when none tells (no reordering).
         */
        fun questionLanguage(query: String): String? {
            if (RagPure.searchesInPortuguese(query)) return "pt"
            return when (AnswerLanguage.clear(query)) {
                AnswerLanguage.Lang.PT -> "pt"
                AnswerLanguage.Lang.EN -> "en"
                AnswerLanguage.Lang.OTHER -> null
                null -> normalize(AnswerLanguage.appLanguage)
            }
        }
    }
}
