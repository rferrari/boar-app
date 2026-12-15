package team.sopa.boar.engine.models

/**
 * Setup's knowledge step (rc3, spec §7, adam: option b): the two packages looked the same (5.2 GB and 5.4 GB) because the
 * models are almost all of the download; the real difference is the Wikipedia Vital Articles pack (about 164 MB). So
 * everyone with the space gets the Encyclopedia without being asked, and the choice shows only when it doesn't fit,
 * with the difference spelled out.
 */
object SetupKnowledge {
    /** No choice to make: the Encyclopedia fits the free space ([encyclopediaShortfall] 0). Unknown space asks. */
    fun skipChoice(encyclopediaShortfall: Long?): Boolean = encyclopediaShortfall == 0L

    /**
     * The package setup recommends, by package id ("essential", "encyclopedia", "none") from each one's shortfall in
     * bytes (0: it fits). Essential when it fits; the Encyclopedia (1M articles, several GB) is offered on its card, never
     * picked for the user. adam, Dec 12: no Basic any more, so without room for Essential nothing is recommended: setup
     * says how much to free, or goes on without a library.
     */
    fun recommendedPackage(shortfalls: Map<String, Long>): String? = if (shortfalls["essential"] == 0L) "essential" else null

    /** What the Encyclopedia adds over Essential: its packs Essential doesn't have, by their catalog sizes. */
    fun extraBytes(essential: List<CatalogAsset>, encyclopedia: List<CatalogAsset>): Long =
        encyclopedia.filter { e -> essential.none { it.id == e.id } }.sumOf { it.sizeBytes }

    /**
     * A package's knowledge packs, plus the picked [topics], each counted once, without the models (adam, Dec 7): the
     * card's size with no topics, the install button's total with them.
     */
    fun packsBytes(assets: List<CatalogAsset>, topics: List<CatalogAsset> = emptyList()): Long =
        (assets + topics).filter { it.kind == AssetKind.CORPUS }.distinctBy { it.id }.sumOf { it.sizeBytes }
}
