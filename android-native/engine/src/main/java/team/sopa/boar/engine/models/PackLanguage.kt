package team.sopa.boar.engine.models

/** The knowledge-pack list's language filter, All / PT / EN (adam, Dec 7). Pure, so it's unit-tested. */
object PackLanguage {
    enum class Filter { ALL, PT, EN }

    /** The Knowledge page's filter at first: the app's language (adam, Dec 8), PT for Portuguese, EN for any other. */
    fun defaultFor(appLanguage: String?): Filter =
        if (appLanguage?.substringBefore('-')?.substringBefore('_')?.lowercase() == "pt") Filter.PT else Filter.EN

    /** [items] whose [CatalogAsset.language] matches [filter], in their order; ALL keeps every item. */
    fun apply(items: List<CatalogAsset>, filter: Filter): List<CatalogAsset> = when (filter) {
        Filter.ALL -> items
        Filter.PT -> items.filter { it.language == "pt" }
        Filter.EN -> items.filter { it.language == "en" }
    }
}
