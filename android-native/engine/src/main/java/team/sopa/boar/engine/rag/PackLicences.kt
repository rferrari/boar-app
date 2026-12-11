package team.sopa.boar.engine.rag

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A credit line a source asks for, shown in About only while a pack with that source is installed (licence audit, Dec 5). */
enum class PackCredit { WIKIPEDIA_EN, WIKIPEDIA_PT, CDC, NLM }

/** One source a pack names in its meta.sources: "enwiki" with 49,156 articles, "wikisource" with its licence. */
data class PackSourceEntry(val key: String, val name: String, val documents: Int?, val licenses: List<String>, val dataset: String?)

/**
 * What an installed pack says about itself, for the "Licence and sources" view (licence audit, Dec 5; adam approved):
 * its name, licence, notice (meta.notice: source, authors, changes), sources and build date, read from the pack's own
 * meta table. [legal]: the pack holds law texts (not legal advice, may be out of date).
 */
data class PackLicence(
    val id: String,
    val name: String,
    val license: String?,
    val notice: String?,
    val sources: List<PackSourceEntry>,
    /** The day it was built ("2026-12-02"), from meta.builtAt. */
    val builtAt: String?,
    val language: String?,
    val legal: Boolean,
    /** meta.disclaimer, when the builder wrote one (future packs); law packs carry theirs in the notice today. */
    val disclaimer: String?,
    val credits: Set<PackCredit>,
    /** Credit lines the pack asks to show as they are (meta.credits, one per line). */
    val creditLines: List<String>,
)

object PackLicences {
    /** CC BY-SA 4.0's legal code: Wikipedia, Wikivoyage, Wikibooks, Appropedia. */
    const val CC_BY_SA_4 = "https://creativecommons.org/licenses/by-sa/4.0/"

    private val LICENCE_LINKS = listOf(
        Regex("CC BY-SA 4\\.0", RegexOption.IGNORE_CASE) to CC_BY_SA_4,
        Regex("CC BY-SA 3\\.0", RegexOption.IGNORE_CASE) to "https://creativecommons.org/licenses/by-sa/3.0/",
        Regex("CC BY 4\\.0", RegexOption.IGNORE_CASE) to "https://creativecommons.org/licenses/by/4.0/",
        Regex("CC BY-ND 3\\.0", RegexOption.IGNORE_CASE) to "https://creativecommons.org/licenses/by-nd/3.0/",
        Regex("CC0", RegexOption.IGNORE_CASE) to "https://creativecommons.org/publicdomain/zero/1.0/",
    )

    /** Keys of meta.sources that describe how the pack was built, not where its text comes from. */
    private val NOT_SOURCES = setOf("selection", "redirects", "pageviews", "days")

    private val NAMES = mapOf(
        "enwiki" to ("English Wikipedia" to "Wikipédia em inglês"),
        "ptwiki" to ("Portuguese Wikipedia" to "Wikipédia em português"),
        "enwikivoyage" to ("Wikivoyage" to "Wikivoyage"),
        "enwikibooks" to ("Wikibooks" to "Wikibooks"),
        "wikisource" to ("Wikisource" to "Wikisource"),
        "appropedia" to ("Appropedia" to "Appropedia"),
        "usgov" to ("US government works" to "Obras do governo dos EUA"),
        "lawtext" to ("Official law texts" to "Textos oficiais de leis"),
        "reference" to ("Reference" to "Referência"),
        "bips" to ("Bitcoin BIPs" to "BIPs do Bitcoin"),
        "eips" to ("Ethereum EIPs and ERCs" to "EIPs e ERCs do Ethereum"),
        "ethereumorg" to ("ethereum.org" to "ethereum.org"),
    )

    private val CDC = Regex("\\bCDC\\b|cdc\\.gov|Centers for Disease Control")
    private val NLM = Regex("MedlinePlus|National Library of Medicine")

    /** The pack's meta table: a format-2 pack keeps it open, a format-1 pack is read here. Empty when it can't be read. */
    fun meta(pack: OpenPack): Map<String, String> = when (pack) {
        is OpenPack.Format2 -> pack.pack.meta
        is OpenPack.Format1 -> runCatching { pack.db.query("SELECT key, value FROM meta") { it.string(0)!! to (it.string(1) ?: "") }.toMap() }.getOrDefault(emptyMap())
    }

    fun of(pack: OpenPack, pt: Boolean = false): PackLicence = of(pack.id, meta(pack), pt)

    fun of(id: String, meta: Map<String, String>, pt: Boolean = false): PackLicence {
        val sources = sources(meta["sources"], pt).toMutableList()
        // A format-1 pack names its one source in plain text (meta.source).
        meta["source"]?.takeIf { it.isNotBlank() && sources.isEmpty() }?.let { sources += PackSourceEntry("source", it, meta["articles"]?.toIntOrNull(), emptyList(), null) }
        val keys = sources.map { it.key }.toSet()
        val haystack = listOfNotNull(meta["name"], meta["license"], meta["notice"], meta["source"], meta["credits"]).joinToString("\n") +
            sources.joinToString("\n") { (it.licenses + listOfNotNull(it.dataset)).joinToString("\n") }
        val credits = buildSet {
            if ("enwiki" in keys) add(PackCredit.WIKIPEDIA_EN)
            if ("ptwiki" in keys) add(PackCredit.WIKIPEDIA_PT)
            if (CDC.containsMatchIn(haystack)) add(PackCredit.CDC)
            if (NLM.containsMatchIn(haystack)) add(PackCredit.NLM)
        }
        return PackLicence(
            id = id,
            name = meta["name"]?.takeIf { it.isNotBlank() } ?: id,
            license = meta["license"]?.takeIf { it.isNotBlank() },
            notice = meta["notice"]?.trim()?.takeIf { it.isNotEmpty() },
            sources = sources,
            builtAt = meta["builtAt"]?.take(10)?.takeIf { it.length == 10 },
            language = meta["language"]?.takeIf { it.isNotBlank() },
            legal = "lawtext" in keys || !meta["disclaimer"].isNullOrBlank(),
            disclaimer = meta["disclaimer"]?.trim()?.takeIf { it.isNotEmpty() },
            credits = credits,
            creditLines = meta["credits"].orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() },
        )
    }

    /** meta.sources' entries that are sources of text, by name; build inputs (selection, redirects, pageviews) left out. */
    fun sources(json: String?, pt: Boolean = false): List<PackSourceEntry> {
        if (json.isNullOrBlank()) return emptyList()
        val obj = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return emptyList()
        return obj.entries.filter { (k, v) -> k !in NOT_SOURCES && v is JsonObject }.map { (k, v) ->
            val o = v.jsonObject
            val count = (o["documents"] ?: o["articles"])?.let { (it as? JsonPrimitive)?.intOrNull }
            val licenses = (o["licenses"] as? JsonObject)?.keys?.toList().orEmpty()
            val dataset = (o["dataset"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            PackSourceEntry(k, NAMES[k]?.let { if (pt) it.second else it.first } ?: k, count, licenses, dataset)
        }
    }

    /** The legal codes a licence string names ("CC BY-SA 4.0 (Wikipedia); CC BY 4.0" → both URLs), in order, once each. */
    fun licenceLinks(text: String?): List<Pair<String, String>> {
        if (text.isNullOrBlank()) return emptyList()
        return LICENCE_LINKS.mapNotNull { (re, url) -> re.find(text)?.let { it.range.first to (it.value to url) } }.sortedBy { it.first }.map { it.second }
    }

    /** Every credit the installed packs ask for. */
    fun credits(packs: List<PackLicence>): Set<PackCredit> = packs.flatMapTo(LinkedHashSet()) { it.credits }

    /**
     * An answer cites a law text: one of its sources' lines is a pack's official text ("Official text — https://…",
     * Packs.sourceLine). The chat then says once, under the sources, that it isn't legal advice.
     */
    fun citesLawText(sourceLines: List<String?>): Boolean {
        val prefix = (Packs.SOURCE_LABEL[PackSource.LAWTEXT] ?: return false) + " — "
        return sourceLines.any { it?.startsWith(prefix) == true }
    }
}
