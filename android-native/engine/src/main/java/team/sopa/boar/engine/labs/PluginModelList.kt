package team.sopa.boar.engine.labs

/**
 * The Model Catalog's Plugin models (adam, Dec 2): models a Boar Labs plugin downloads for itself, such as Designer's
 * drawing model, not answer models. Unlike the search model, the user downloads and removes them there, and a removed one
 * stays listed with Download: a reference to get it back.
 */
object PluginModelList {
    /** A model [labId]'s plugin declares (LabPlugin.catalogModels), by its catalog id. */
    data class Declared(val labId: String, val assetId: String)

    /**
     * What the section lists. With Boar Labs on: every model a plugin in the build declares, on the phone or not, its plugin
     * switched on or off (the file can be removed either way). With Boar Labs off no plugin shows anywhere, so only a model
     * still on the phone is listed, for its space. A model two plugins declare is listed once, in declaration order.
     */
    fun listed(declared: List<Declared>, labsOn: Boolean, onPhone: Set<String>): List<Declared> =
        declared.distinctBy { it.assetId }.filter { labsOn || it.assetId in onPhone }

    /**
     * The space a download of [sizeBytes] is short of, with [partialBytes] already on the phone and [freeBytes] free; 0 when
     * it fits or the free space is unknown (0), when the download's own storage check decides.
     */
    fun shortBy(sizeBytes: Long, partialBytes: Long, freeBytes: Long): Long {
        if (freeBytes <= 0) return 0
        val needed = (sizeBytes - partialBytes.coerceIn(0, sizeBytes))
        return (needed - freeBytes).coerceAtLeast(0)
    }
}
