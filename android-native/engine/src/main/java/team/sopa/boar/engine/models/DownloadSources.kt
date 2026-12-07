package team.sopa.boar.engine.models

/**
 * When a download moves to the asset's other source ([CatalogAsset.fallbackUrl]): the server refused (a rate limit, a
 * missing file, an error) or couldn't be reached. Not when the bytes themselves were wrong (another copy of the same file
 * would be too), nor for a stall mid-file, which resumes on the next attempt, nor for the phone's own limits.
 */
object DownloadSources {
    fun tryNext(e: java.io.IOException): Boolean = when (e) {
        is AssetStore.DownloadException.Http -> true
        is AssetStore.DownloadException -> false
        else -> true // connect failures, resets: another host may answer
    }
}
