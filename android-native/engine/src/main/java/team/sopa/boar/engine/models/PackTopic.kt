package team.sopa.boar.engine.models

/**
 * Knowledge packs by topic (adam, Dec 7, from the portal's mockup-knowledge-packs): setup's topic pills and the topic
 * filter in Knowledge. The topic comes from the pack's id in the naming scheme, `<scope>-<topic>-<lang>-<depth>-r2`
 * (boar-pack-builder docs/NAMING.md); the encyclopedia packs (the Wikipedia tiers, the Portuguese core) are one
 * topic, [GENERAL]. Pure, so it's unit-tested.
 */
object PackTopic {
    const val GENERAL = "general"
    private val ENCYCLOPEDIA = setOf("essential", "vital5", "core", "top500k", "top1m", "top2m", "all")

    /** "wiki-arts-en-topic-r2" → "arts", "mixed-home-diy-en-topic-r2" → "home-diy"; null for an id outside the scheme. */
    fun key(id: String): String? {
        val p = id.split('-')
        if (p.size < 5 || p.last() != "r2") return null
        val topic = p.subList(1, p.size - 3).joinToString("-")
        return if (topic in ENCYCLOPEDIA) GENERAL else topic
    }

    /** The language packs are offered in: "pt" for Portuguese ("pt-BR" too), English for any other or unknown. */
    fun packLanguage(language: String?): String =
        if (language?.substringBefore('-')?.substringBefore('_')?.lowercase() == "pt") "pt" else "en"

    /** The topic packs setup offers as pills: the catalog's packs in the user's language, in catalog order, not [GENERAL]. */
    fun offered(catalog: Catalog, language: String?): List<CatalogAsset> {
        val lang = packLanguage(language)
        return catalog.corpusCatalog.filter { it.language == lang && key(it.id).let { k -> k != null && k != GENERAL } }
    }

    /** A pill's text: the pack's title without its trailing "(English)" / "(inglês)". */
    fun shortTitle(label: String): String = label.replace(Regex("""\s*\([^()]*\)\s*$"""), "")

    /** [items] of one [topic], in their order; null keeps every item. */
    fun filter(items: List<CatalogAsset>, topic: String?): List<CatalogAsset> =
        if (topic == null) items else items.filter { key(it.id) == topic }

    /** [items] of any of [topics], in their order; none keeps every item. */
    fun filter(items: List<CatalogAsset>, topics: Set<String>): List<CatalogAsset> =
        if (topics.isEmpty()) items else items.filter { key(it.id) in topics }

    /** The topics of [items], once each, [GENERAL] first, the rest in catalog order. */
    fun keys(items: List<CatalogAsset>): List<String> =
        items.mapNotNull { key(it.id) }.distinct().sortedBy { if (it == GENERAL) 0 else 1 }
}
