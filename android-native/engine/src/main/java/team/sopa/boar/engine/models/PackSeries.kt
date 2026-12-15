package team.sopa.boar.engine.models

/**
 * Wikipedia tiers (adam, Dec 12): the packs of one [CatalogAsset.series] are nested sizes of one Wikipedia, each holding
 * every smaller one (wiki-en: Essential, 500k, 1M, 2M; wiki-pt: the core and the whole Portuguese Wikipedia). Knowledge
 * shows a series as one card with the sizes as choices; a bigger tier installed asks to remove a smaller one (never
 * removes it by itself), and a smaller tier a bigger one covers asks before it downloads. Pure, so it's unit-tested.
 */
object PackSeries {
    /** One entry of the pack list: a pack on its own, or a series' tiers, smallest first. */
    sealed interface Entry {
        data class Single(val asset: CatalogAsset) : Entry
        data class Series(val id: String, val tiers: List<CatalogAsset>) : Entry
    }

    /** [items] with each series' packs gathered where its first pack was, its tiers by [CatalogAsset.rank]. */
    fun group(items: List<CatalogAsset>): List<Entry> {
        val out = mutableListOf<Entry>()
        val seen = HashSet<String>()
        for (a in items) {
            val s = a.series
            if (s == null) out += Entry.Single(a)
            else if (seen.add(s)) out += Entry.Series(s, items.filter { it.series == s }.sortedBy { it.rank ?: 0 })
        }
        return out
    }

    private fun sameSeries(a: CatalogAsset, b: CatalogAsset) = a.series != null && a.series == b.series && a.id != b.id

    /** The [installed] tiers of [pack]'s series smaller than it, biggest first: what it already holds. */
    fun smallerInstalled(installed: List<CatalogAsset>, pack: CatalogAsset): List<CatalogAsset> =
        installed.filter { sameSeries(it, pack) && (it.rank ?: 0) < (pack.rank ?: 0) }.sortedByDescending { it.rank ?: 0 }

    /** The biggest [installed] tier of [pack]'s series bigger than it, which already holds everything in it; else null. */
    fun coveredBy(installed: List<CatalogAsset>, pack: CatalogAsset): CatalogAsset? =
        installed.filter { sameSeries(it, pack) && (it.rank ?: 0) > (pack.rank ?: 0) }.maxByOrNull { it.rank ?: 0 }

    /** The tier a series card opens on: the biggest one on the phone, else the smallest. */
    fun shownTier(tiers: List<CatalogAsset>, installedIds: Set<String>): CatalogAsset =
        tiers.filter { it.id in installedIds }.maxByOrNull { it.rank ?: 0 } ?: tiers.minBy { it.rank ?: 0 }

    /**
     * [installedIds] plus the ids of every smaller tier an installed tier holds, from [catalog]: what is searchable, for
     * code that asks for a pack by id (the chat's ideas gated on Essential still show with only the 1M on the phone).
     */
    fun withHeldTiers(installedIds: Collection<String>, catalog: List<CatalogAsset>): Set<String> {
        val held = catalog.filter { it.id in installedIds }.flatMap { big -> smallerInstalled(catalog, big) }.map { it.id }
        return (installedIds + held).toSet()
    }
}
