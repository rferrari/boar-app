package team.sopa.boar.engine.rag

import team.sopa.boar.engine.answer.AnswerLanguage
import java.text.Normalizer

/**
 * "Nothing relevant found" (measure/nothing-relevant, Dec 5 2026). When the library doesn't hold the answer the search
 * still sends the closest look-alike: "Glamsterdam" got Amsterdam and The Hague, "Madagastar" Madura, a made-up
 * antibiotic azithromycin, and a 1.7B then answered from them with confidence. Cosine floors can't stop these (an
 * unrelated question's best passage sits at 0.79 to 0.88, a right article's at 0.82 to 0.95), but their words can:
 * the question names something no passage of any installed pack has.
 *
 * The rule: a question word that no passage of any installed format-2 pack contains (FTS5's own term, so stemmed and
 * without accents; a number alone doesn't count), and that nothing in the passages the search returns spells closely
 * (same first letter, at most 1 edit for 4 to 5 letters, 2 from 6: "Newtonn", "Garrinxa", "Pesoa" are typos, not
 * new names), means nothing relevant was found: the search returns no passages and the answer gets [note].
 *
 * Measured on the desktop (files/nothing-relevant-20261205), Encyclopedia cores EN/PT and the full Portuguese pack,
 * V24 on: held-out, 31 of 51 not-in-pack questions caught (today's floors: 11), 0 of 120 answerable questions declined;
 * tuning sets 56 of 74 and 0 of 83; 40 answerable questions with a typo in the key name: 3 declined, none of which had
 * its facts in the prompt. It misses look-alikes one typo away from a real name (Corollix, Kilimanjira, Tordesilhanas)
 * and personal questions in ordinary words ("What is my bank account balance?").
 *
 * Only where it was measured: a pack in the question's language (an English pack doesn't know Portuguese words), and
 * at least [MIN_ARTICLES] articles in that language (a 1,000-article pack lacks ordinary words). Not in Personal Files,
 * not for questions about BOAR (Retriever keeps those paths as they were).
 */
object NothingRelevant {
    /** The switch, read by Retriever (the decline) and the answer paths (the note). Off: search and prompt as before. */
    @Volatile var enabled: Boolean = true

    /** The question's language's packs must hold this many articles (the Encyclopedia cores: about 49 K). */
    const val MIN_ARTICLES = 10_000L

    /** In the system message where the context instruction goes when there are no sources. */
    const val NOTE_EN = "The offline library has nothing on this question. Say so first, in one sentence. " +
        "Then answer briefly from general knowledge only if you are sure, without specific figures or names you're unsure of."
    const val NOTE_PT = "A biblioteca offline não tem nada sobre esta pergunta. Diga isso primeiro, em uma frase. " +
        "Depois, só se tiver certeza, responda brevemente com conhecimento geral, sem números ou nomes de que não tenha certeza."

    fun note(lang: AnswerLanguage.Lang, health: Boolean = false): String = when {
        health -> if (lang == AnswerLanguage.Lang.PT) HEALTH_NOTE_PT else HEALTH_NOTE_EN
        else -> if (lang == AnswerLanguage.Lang.PT) NOTE_PT else NOTE_EN
    }

    /**
     * Next to the question, after the style reminder. A 1.7B ignored the system note alone (15 of 30 caught questions
     * still asserted specifics, as with the look-alike sources); with the unknown word named here, 3 of 30.
     */
    const val USER_EN = "(The offline library has nothing on this. If you don't know it for certain, say you don't know. Never invent names, numbers or dates.)"
    const val USER_PT = "(A biblioteca offline não tem nada sobre isto. Se não souber com certeza, diga que não sabe. Nunca invente nomes, números ou datas.)"
    /** [USER_EN] naming the words the library doesn't have ({w}: “Glamsterveld”). */
    const val WORD_EN = "(The offline library has nothing on {w}: it may not exist, or be misspelled. If you don't know it for certain, say you don't know. Never invent names, numbers or dates.)"
    const val WORD_PT = "(A biblioteca offline não tem nada sobre {w}: pode não existir ou estar escrito errado. Se não souber com certeza, diga que não sabe. Nunca invente nomes, números ou datas.)"

    /** The line next to the question: naming [words] when the search declined for them, else the plain one; [health]: the first-aid wording. */
    fun userNote(lang: AnswerLanguage.Lang, words: List<String>, health: Boolean = false): String {
        val pt = lang == AnswerLanguage.Lang.PT
        if (words.isEmpty()) return if (health) (if (pt) HEALTH_USER_PT else HEALTH_USER_EN) else if (pt) USER_PT else USER_EN
        val line = if (health) (if (pt) HEALTH_WORD_PT else HEALTH_WORD_EN) else if (pt) WORD_PT else WORD_EN
        return line.replace("{w}", words.joinToString(" / ") { "\u201c$it\u201d" })
    }

    /**
     * Health and first aid (health-check-20261205): "say you don't know" made the 1.7B hedge on first aid it knew, and drop
     * or contradict the step that matters: "Do not apply any cold or hot substances" on a scald, "do not apply any local
     * treatment, as it can worsen the situation" on a box jellyfish, the Portuguese line echoed back as the whole answer
     * ("A biblioteca offline não tem nada sobre isto…") on a tick and a broken arm. On these questions the note asks
     * instead for well-established first-aid guidance and medical help, and still forbids invented names, numbers and
     * doses; a declined word is still named as possibly not existing ("amoxiphenol"). Off: the plain note, as before.
     */
    @Volatile var healthSafe: Boolean = true

    const val HEALTH_NOTE_EN = "The offline library has nothing on this question. If well-established first-aid or health guidance applies, " +
        "give it plainly and say when to get medical help. Don't invent figures, doses or names."
    const val HEALTH_NOTE_PT = "A biblioteca offline não tem nada sobre esta pergunta. Se houver orientação de primeiros socorros ou de saúde bem estabelecida, " +
        "dê essa orientação com clareza e diga quando procurar ajuda médica. Não invente números, doses ou nomes."
    const val HEALTH_USER_EN = "(The offline library has nothing on this. If well-established first-aid guidance applies, give it, and say to seek medical help. Never invent names, numbers or doses.)"
    const val HEALTH_USER_PT = "(A biblioteca offline não tem nada sobre isto. Se houver orientação de primeiros socorros bem estabelecida, dê essa orientação e diga para procurar ajuda médica. Nunca invente nomes, números ou doses.)"
    const val HEALTH_WORD_EN = "(The offline library has nothing on {w}: it may not exist, or be misspelled. If you don't know it for certain, say you don't know; never invent names, numbers or doses. If well-established first-aid guidance applies, give it, and say to seek medical help.)"
    const val HEALTH_WORD_PT = "(A biblioteca offline não tem nada sobre {w}: pode não existir ou estar escrito errado. Se não souber com certeza, diga que não sabe; nunca invente nomes, números ou doses. Se houver orientação de primeiros socorros bem estabelecida, dê essa orientação e diga para procurar ajuda médica.)"

    /**
     * Health words in English and Portuguese, on the question folded ([fold]): the health route (QueryContext) misses
     * a tick, an electric shock, bleach, a sprain, dehydration, an invented antibiotic. Route or words: 70 of 82 health
     * questions found, 0 false alarms, on the health set, the EN 60 / PT 30 bench and the 70 not-in-pack questions.
     */
    val HEALTH_WORDS = Regex("""(?<![a-z])(first aid|bit(e|es|ten)|stings?|stung|burn(ed|t|s)?|scald\w*|bleed\w*|wounds?|chok\w+|poison\w*|swallow\w*|overdose\w*|dose|doses|dosage|fever|faint\w*|unconscious|seizures?|fractur\w*|broken? (\w+ )?(arm|leg|wrist|ankle|bone)|sprain\w*|twisted|swollen|electric shock|electrocut\w*|ticks?|sunburn\w*|dehydrat\w*|diarrh\w*|vomit\w*|allerg\w*|rash|injur\w*|medicines?|medications?|antibiotics?|paracetamol|acetaminophen|ibuprofen|aspirin|pills?|rehydration|frostbite|hypotherm\w*|heat ?stroke|cpr|snake ?bites?|jellyfish|nosebleeds?|heart attack|chest pain|symptoms?|primeiros socorros|picad\w*|mordid\w*|mordeu|queimad\w*|queimou|queimei|sangr\w*|ferid\w*|engasg\w*|envenen\w*|intoxica\w*|engoliu|engoli|bebeu|febre|desmai\w*|convuls\w*|fratur\w*|quebr(ou|ei) (o|a) (braco|perna|pulso|osso|tornozelo)|torci|inchad\w*|choque eletrico|carrapatos?|desidrat\w*|diarreia|vomit\w*|alergi\w*|remedios?|medicamentos?|comprimidos?|antibioticos?|dipirona|ibuprofeno|soro caseiro|reidrata\w*|hipotermia|insolacao|rcp|massagem cardiaca|agua-viva|escorpi\w*|avc|infarto|dor no peito|sintomas?|agua sanitaria|produto de limpeza)(?![a-z])""")

    /** A health or first-aid question: the app's health route, or a word of [HEALTH_WORDS]. */
    fun isHealth(question: String): Boolean =
        team.sopa.boar.engine.routing.QueryContext.isHealthQuestion(question) || HEALTH_WORDS.containsMatchIn(fold(question))

    /**
     * The note on [question] takes the first-aid wording: [healthSafe] on, and [isHealth] or the meaning of the text the
     * search ran with ([searched]; HealthMeaning, from the vector the search already had), which also overrules the
     * route and the words when it reads clearly as not health ([HealthMeaning.gated]).
     */
    fun healthNote(question: String, searched: String = question): Boolean =
        healthSafe && HealthMeaning.gated(searched, isHealth(question))

    /** Questions the search declined lately, with the words it couldn't find, for the answer's note (a few kept). */
    private val declined = object : LinkedHashMap<String, List<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?) = size > 8
    }

    fun remember(query: String, words: List<String>) { synchronized(declined) { declined[query] = words } }

    /** The words the search couldn't find for [query] (as the question spells them), or none. */
    fun declinedWords(query: String): List<String> = synchronized(declined) { declined[query] } ?: emptyList()

    /**
     * The question's own spelling of each unknown term (a stem without accents): the word that is the term, else the
     * first that starts with it, else the first that starts like it (a stem's last letter changed: "zorbli", Zorbly).
     * Exact words are reserved first; a word already named for another term isn't taken again ("Zorblatta" and "Zorblattb" stay two words).
     */
    fun questionWords(query: String, terms: List<String>): List<String> {
        val words = WORDS.findAll(query).map { it.value }.distinct().toList()
        // Exact spellings first, so a shorter term's prefix match can't take a word that is another term exactly.
        val exact = terms.map { t -> words.firstOrNull { fold(it) == t } }
        val taken = exact.filterNotNull().toHashSet()
        return terms.mapIndexed { i, t ->
            exact[i] ?: run {
                val free = words.filter { it !in taken }
                val stem = t.take(maxOf(3, t.length - 1))
                (free.firstOrNull { fold(it).startsWith(t) } ?: free.firstOrNull { fold(it).startsWith(stem) })?.also { taken += it } ?: t
            }
        }.distinct()
    }

    /**
     * Look-alikes (nr-lexicon, adam: "take the +6"): a passage word within the tolerance counts as the question word's
     * spelling only when the edits between them are ones people make ([humanDistance]). Madagastar (t for c), Amazonária
     * (an extra "ar"), Tordesilhanas (an extra "na") aren't typos of the real names. Held-out catches 31 to 37 of 51; the
     * typo control 3 to 4 of 40 declined (Garrinxa on the full pack, whose sources had Garrincho), generated typos 28 to
     * 30 of 138, none of the new ones with the gold article in its sources. Look-alikes that change only vowels
     * (Kilimanjira, Lesothia) still pass. Off: any spelling within the tolerance is a typo, as first shipped.
     */
    @Volatile var lookAlikes: Boolean = true

    private const val VOWELS = "aeiouy"
    private val PHONETIC = listOf("ck", "cs", "sz", "gj", "vw", "iy", "mn", "cq", "kq", "cx").map { it[0] to it[1] }.flatMap { (a, b) -> listOf(a to b, b to a) }.toSet()
    private val KEYS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val KEY_AT: Map<Char, Pair<Int, Int>> = KEYS.flatMapIndexed { r, row -> row.mapIndexed { c, ch -> ch to (r to c) } }.toMap()
    private const val NO = 99

    /** Keys next to each other on a QWERTY keyboard (rows taken as aligned). */
    private fun neighbours(a: Char, b: Char): Boolean {
        val (r1, c1) = KEY_AT[a] ?: return false
        val (r2, c2) = KEY_AT[b] ?: return false
        return a != b && kotlin.math.abs(r1 - r2) <= 1 && kotlin.math.abs(c1 - c2) <= 1
    }

    /** The question's [u] where the word has [p]: a vowel for a vowel, a phonetic pair, a neighbouring key. */
    private fun swapCost(u: Char, p: Char): Int = when {
        u == p -> 0
        u in VOWELS && p in VOWELS -> 1
        (u to p) in PHONETIC -> 1
        neighbours(u, p) -> 1
        else -> NO
    }

    /** [t] has a letter the word hasn't at [i]: a vowel or h, a doubled letter, or a key next to its neighbour. */
    private fun extraCost(t: String, i: Int): Int {
        val c = t[i]
        if (c in VOWELS || c == 'h') return 1
        if ((i > 0 && t[i - 1] == c) || (i + 1 < t.length && t[i + 1] == c)) return 1
        if ((i > 0 && neighbours(c, t[i - 1])) || (i + 1 < t.length && neighbours(c, t[i + 1]))) return 1
        return NO
    }

    /**
     * Edits from the question's [t] to the word [p] counting only those people make: a letter left out, an extra
     * letter ([extraCost]), a swapped letter ([swapCost]), two neighbours swapped; [cap] + 1 when it must exceed [cap].
     */
    fun humanDistance(t: String, p: String, cap: Int): Int {
        if (kotlin.math.abs(t.length - p.length) > cap) return cap + 1
        val d = Array(t.length + 1) { IntArray(p.length + 1) { NO } }
        d[0][0] = 0
        for (i in 0..t.length) {
            for (j in 0..p.length) {
                if (i == 0 && j == 0) continue
                var best = NO
                if (i > 0 && j > 0) best = minOf(best, d[i - 1][j - 1] + swapCost(t[i - 1], p[j - 1]))
                if (i > 0) best = minOf(best, d[i - 1][j] + extraCost(t, i - 1))
                if (j > 0) best = minOf(best, d[i][j - 1] + 1)
                if (i > 1 && j > 1 && t[i - 1] == p[j - 2] && t[i - 2] == p[j - 1]) best = minOf(best, d[i - 2][j - 2] + 1)
                d[i][j] = minOf(best, NO)
            }
        }
        return minOf(d[t.length][p.length], cap + 1)
    }

    /** Edits a typo may have: none under 4 letters, 1 for 4 to 5, 2 from 6. */
    fun tolerance(term: String): Int = when {
        term.length < 4 -> 0
        term.length < 6 -> 1
        else -> 2
    }

    /** [term] is a word of [words], or a typo of one: same first letter, within [tolerance] edits of the word or its start. */
    fun nearSpelling(term: String, words: Set<String>): Boolean {
        if (term in words) return true
        val k = tolerance(term)
        // A short word: only itself, or the start of a passage word (a stem against the whole word).
        if (k == 0) return words.any { it.length - term.length in 1..3 && it.startsWith(term) }
        val human = lookAlikes
        fun close(p: String) = editDistance(term, p, k) <= k && (!human || humanDistance(term, p, k) <= k)
        return words.any { w ->
            w.isNotEmpty() && w[0] == term[0] && kotlin.math.abs(w.length - term.length) <= k + 3 &&
                (close(w) || (w.length > term.length && close(w.substring(0, term.length))))
        }
    }

    /**
     * Edit distance with two neighbours swapped as one edit (optimal string alignment: "Moutn" is 1 from Mount, Levenshtein
     * says 2; on 138 generated typos it kept 3 more questions' sources and lost no catch), or [cap] + 1 as soon as it
     * must exceed [cap].
     */
    fun editDistance(a: String, b: String, cap: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > cap) return cap + 1
        var prev2 = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..b.length) {
                var d = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d = minOf(d, prev2[j - 2] + 1)
                cur[j] = d
                rowMin = minOf(rowMin, d)
            }
            if (rowMin > cap) return cap + 1
            val t = prev2; prev2 = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** Lower case without accents, as the packs' FTS5 index reads text (remove_diacritics). */
    fun fold(text: String): String = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")

    private val MARKS = Regex("\\p{Mn}+")
    private val WORDS = Regex("[\\p{L}\\p{N}]+")

    /**
     * The question's words no installed format-2 pack has, or none when the check doesn't apply: no pack in the
     * question's language, or fewer than [minArticles] articles in it.
     */
    fun unknownWords(query: String, packs: List<OpenPack>, minArticles: Long = MIN_ARTICLES): List<String> {
        val wiki = packs.filterIsInstance<OpenPack.Format2>()
        if (wiki.isEmpty()) return emptyList()
        val lang = PackLanguageOrder.questionLanguage(query) ?: return emptyList()
        val own = wiki.filter { PackLanguageOrder.normalize(it.pack.meta["language"]) == lang }
        if (own.isEmpty() || own.sumOf { it.pack.articleCount } < minArticles) return emptyList()
        // A pack that can't tell (a failing read) makes no claim: nothing is unknown. A pack with every word: the same.
        for (p in wiki) if (runCatching { p.pack.unknownTerms(query) }.getOrNull()?.isEmpty() != false) return emptyList()
        // Then per question word: unknown when no pack has it. Packs stem differently (an English pack's porter gives
        // "glamsterland", a Portuguese pack's unicode61 "glamsterlands"), so their own terms can't be intersected. The
        // word is named by the term of the first pack in the question's language.
        val ordered = own + (wiki - own.toSet())
        val unknown = LinkedHashSet<String>()
        for (word in WORDS.findAll(query).map { it.value }.distinct()) {
            var term: String? = null
            var known = false
            for (p in ordered) {
                val u = runCatching { p.pack.unknownTerms(word) }.getOrNull() ?: return emptyList()
                if (u.isEmpty()) { known = true; break }
                if (term == null) term = u.first()
            }
            if (!known && term != null) unknown += term
        }
        return withoutRealWords(query, unknown, lang, wiki)
    }

    /**
     * [terms] without those every question word of which is a real word, not a name ([RealWords]: "cozinhei", "hubby",
     * "unclog"). Runs only when a question has an unknown term: a few lookups per question word and candidate form.
     */
    private fun withoutRealWords(query: String, terms: Set<String>, lang: String, wiki: List<OpenPack.Format2>): List<String> {
        if (terms.isEmpty() || !realWords) return terms.toList()
        val hasAny = { ws: Collection<String> -> wiki.any { p -> runCatching { p.pack.hasAnyWord(ws) }.getOrDefault(false) } }
        val surfaces = HashMap<String, MutableSet<String>>()
        for (w in WORDS.findAll(query).map { it.value.lowercase() }.distinct()) {
            for (p in wiki) {
                runCatching { p.pack.termsOf(w) }.getOrDefault(emptyList()).filter { it in terms }.forEach { surfaces.getOrPut(it) { HashSet() } += w }
            }
        }
        return terms.filter { t -> surfaces[t]?.all { RealWords.known(it, query, lang, hasAny) } != true }
    }

    /** The real-words check (RealWords) inside the rule; off: the rule as first shipped (b669ceb6). */
    @Volatile var realWords: Boolean = true

    /** Nothing relevant: [found] isn't empty, and a word of the question is unknown to the packs and not spelled in [found]. */
    fun declines(query: String, packs: List<OpenPack>, found: List<Chunk>, minArticles: Long = MIN_ARTICLES): Boolean =
        missingWords(query, packs, found, minArticles).isNotEmpty()

    /** The question's terms unknown to the packs and not spelled in [found] (none when [found] is empty). */
    fun missingWords(query: String, packs: List<OpenPack>, found: List<Chunk>, minArticles: Long = MIN_ARTICLES): List<String> {
        if (found.isEmpty()) return emptyList()
        val unknown = unknownWords(query, packs, minArticles)
        if (unknown.isEmpty()) return emptyList()
        val words = found.flatMap { c -> WORDS.findAll(fold("${c.title}\n${c.body}")).map { it.value }.toList() }.toHashSet()
        return unknown.filter { !nearSpelling(it, words) }
    }
}
