package team.sopa.boar.engine.rag

/**
 * Real words that aren't names, for [NothingRelevant] (nr-lexicon, Dec 5 2026). The rule declines a question with a word
 * no installed pack has, and real words fall into that too: a first-person verb ("cozinhei", "instalo"), a diminutive
 * ("barriguinha"), a prefixed or informal English word ("unclog", "hubby", "decaf"), a chat word ("obg", "nope").
 * On 75 answerable questions with such a word (files/nr-lexicon-20261205: 34 EN, 41 PT on the PT core and the full PT
 * pack), the shipped rule took the sources from 70 of 116; with this, 17. Held-out catches stay 31 of 51, tuning 54 of 74
 * (was 56: "instalo" in a question about an invented plugin is a real word), answerable and typo declines unchanged.
 *
 * A word is real when it isn't written as a name (capitalised mid-sentence, a digit, a capital inside) and:
 * - Portuguese: an inflection the packs know the word of. Its ending names its conjugation ("-ei", "-ou", "-aríamos":
 *   -ar; "-eu": -er; "-iu": -ir; "-o", "-a", "-e": any), and the pack has the infinitive or a sibling form (participle,
 *   gerund, 3rd person, "-ção", "-mento"); "gu"/"qu" before e go back to g/c (refoguei, descasquei). The pluperfect
 *   ("-ara", "Vantara") isn't read. A diminutive ("-inho", "-zinha"), a plural, "-eira" (composteira) or "-mente" goes
 *   back to its word. Checked against the installed packs themselves, so no Portuguese word list ships.
 * - English: in [inEnglishList] (12dicts 3of6all, public domain, only the words the English core has in at most 5
 *   passages: 10,931), or a prefix (un-, re-, de-, over-, under-, e-, self-...) or a final -y on a word the packs have.
 * - Either language: a chat word ([CHAT]).
 * Brand names and new compounds stay unknown (Roomba, Thermomix, powerbank, airfryer): a dictionary can't tell them from
 * an invented name, and splitting compounds lost real catches (HomeHub, Eiffelberg).
 */
object RealWords {
    /** Chat spellings and abbreviations, EN and PT. */
    val CHAT: Set<String> = ("obg obgd obgda blz vc vcs tb tbm pq oq kd pfv pf msg hj qdo qnd cmg ctg mt mto mta td tds flw vlw kkk " +
        "kkkk rs rsrs aff thx pls plz btw lol omg idk imo tbh ty np wassup sup nope yep yup yeah gonna wanna gotta kinda sorta " +
        "dunno lemme gimme").split(" ").toSet()

    private val WORDS = Regex("[\\p{L}\\p{N}]+")
    private const val SENTENCE_START = ".?!:\"“("

    /** [before] ends with an opening quote: ' or ‘ or « at the start or after a space or [SENTENCE_START] (not O'Neill's). */
    private fun openingQuote(before: String): Boolean {
        if (before.last() !in "'\u2018\u00ab") return false
        val prev = before.dropLast(1).trimEnd()
        return prev.isEmpty() || before[before.length - 2].isWhitespace() || prev.last() in SENTENCE_START
    }

    /** [word] (lower case) appears in [query] written as a name: capitalised and not first in its sentence, or with a digit or an inner capital. */
    fun nameLike(query: String, word: String): Boolean {
        for (m in WORDS.findAll(query)) {
            val w = m.value
            if (w.lowercase() != word) continue
            if (w.any { it.isDigit() } || w.drop(1).any { it.isUpperCase() }) return true
            val before = query.substring(0, m.range.first).trimEnd()
            if (w[0].isUpperCase() && before.isNotEmpty() && before.last() !in SENTENCE_START && !openingQuote(before)) return true
        }
        return false
    }

    /**
     * [word] (lower case, as the question has it) is a real word of [lang] ("pt", else English) and not written as a name
     * in [query]. [hasAny]: some installed pack has one of the words given.
     */
    fun known(word: String, query: String, lang: String?, hasAny: (Collection<String>) -> Boolean): Boolean {
        if (word.isEmpty() || !word.all { it.isLetter() } || nameLike(query, word)) return false
        if (word in CHAT) return true
        if (lang == "pt") return ptCandidates(word).let { it.isNotEmpty() && hasAny(it) }
        return inEnglishList(word) || enCandidates(word).let { it.isNotEmpty() && hasAny(it) }
    }

    // --- Portuguese ---

    private const val AR = 'a'
    private const val ER = 'e'
    private const val IR = 'i'

    /** Verb endings (accents as written, so "-ará" is the future and "-ara" the pluperfect, left out) and their conjugations. */
    private val VERB: Map<String, Set<Char>> = buildMap<String, MutableSet<Char>> {
        fun add(classes: String, endings: String) = endings.split(" ").forEach { getOrPut(it) { HashSet() }.addAll(classes.toList()) }
        add("a", "ei aste ou astes aram ava avas ávamos áveis avam arei arás ará aremos areis arão aria arias aríamos aríeis ariam " +
            "asse asses ássemos ásseis assem armos arem ando ado ada ados adas ar")
        add("e", "eu este estes eram erei erás erá eremos ereis erão eria erias eríamos eríeis eriam esse esses êssemos êsseis essem " +
            "ermos erem endo er")
        add("i", "i iste iu istes iram irei irás irá iremos ireis irão iria irias iríamos iríeis iriam isse isses íssemos ísseis issem " +
            "irmos irem indo ir")
        add("ei", "ia ias íamos íeis iam ido ida idos idas")
        add("aei", "o as a am es e em amos emos imos ais eis is")
    }
    private val VERB_ENDINGS = VERB.keys.sortedByDescending { it.length }

    /** The forms a verb of each conjugation is looked up by: infinitive, participle, gerund, 3rd person, nouns. */
    private val FORMS = mapOf(
        AR to listOf("ar", "ado", "ada", "ando", "ou", "a", "e", "acao", "amento"),
        ER to listOf("er", "ido", "ida", "endo", "eu", "e", "imento"),
        IR to listOf("ir", "ido", "ida", "indo", "iu", "e", "imento"),
    )
    private val DIMINUTIVE = listOf("zinhos", "zinhas", "zinho", "zinha", "inhos", "inhas", "inho", "inha", "itos", "itas", "ito", "ita")
    private val NOUN_ENDINGS = listOf("o", "a", "e", "", "os", "as", "es")
    private val PLURAL = listOf("oes" to "ao", "aes" to "ao", "aos" to "ao", "ais" to "al", "eis" to "el", "eis" to "il", "ois" to "ol",
        "uis" to "ul", "ns" to "m", "es" to "", "s" to "")
    private const val MIN_STEM = 3

    /** "gu" and "qu" before e or i are g and c (refoguei, descasquei); j can be g (fujo, fugir); c can be qu. */
    private fun respell(stem: String): Set<String> = buildSet {
        add(stem)
        if (stem.endsWith("gu")) add(stem.dropLast(2) + "g")
        if (stem.endsWith("qu")) add(stem.dropLast(2) + "c")
        if (stem.endsWith("j")) add(stem.dropLast(1) + "g")
        if (stem.endsWith("c")) add(stem.dropLast(1) + "qu")
    }

    /** The words (folded) a Portuguese [word] may be a form of: its verb's forms, the word under a diminutive or a plural. */
    fun ptCandidates(word: String): Set<String> {
        val s = word.lowercase()
        val w = NothingRelevant.fold(s)
        val out = HashSet<String>()
        for (e in VERB_ENDINGS) {
            if (!s.endsWith(e) || s.length - e.length < MIN_STEM) continue
            for (stem in respell(NothingRelevant.fold(s.dropLast(e.length)))) {
                for (c in VERB.getValue(e)) FORMS.getValue(c).forEach { out += stem + it }
            }
        }
        for (e in DIMINUTIVE) {
            if (!w.endsWith(e) || w.length - e.length < MIN_STEM) continue
            for (stem in respell(w.dropLast(e.length))) NOUN_ENDINGS.forEach { out += stem + it }
        }
        for ((a, b) in PLURAL) if (w.endsWith(a) && w.length - a.length >= MIN_STEM) out += w.dropLast(a.length) + b
        for (e in listOf("eira", "eiro", "eiras", "eiros")) {
            if (w.endsWith(e) && w.length - e.length >= 4) listOf("o", "a", "ar", "agem").forEach { out += w.dropLast(e.length) + it }
        }
        if (w.endsWith("mente") && w.length > 8) out += w.dropLast(5)
        out.remove(w)
        return out.filterTo(LinkedHashSet()) { it.length >= 3 }
    }

    // --- English ---

    private val PREFIXES = listOf("un", "re", "de", "dis", "mis", "non", "over", "under", "out", "pre", "anti", "e", "self", "super",
        "semi", "multi", "mini", "micro", "co", "sub", "inter", "ultra")

    /** The words an English [word] may be built on: without a prefix (4+ letters left), without a final -y. */
    fun enCandidates(word: String): Set<String> {
        val w = NothingRelevant.fold(word.lowercase())
        val out = LinkedHashSet<String>()
        for (p in PREFIXES) if (w.startsWith(p) && w.length - p.length >= 4) out += w.substring(p.length)
        if (w.endsWith("y") && w.length >= 6) out += w.dropLast(1)
        return out
    }

    /** Lower-case English words the English core rarely or never has (resource en-words.txt, scripts/build-en-words.mjs). */
    private val english: Set<String> by lazy {
        runCatching {
            RealWords::class.java.getResourceAsStream("en-words.txt")!!.bufferedReader().useLines { lines ->
                lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toHashSet()
            }
        }.getOrDefault(emptySet())
    }

    fun inEnglishList(word: String): Boolean = word.lowercase() in english
}
