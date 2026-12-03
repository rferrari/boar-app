package team.sopa.boar.engine.labs

/**
 * Designer's history strip (adam, Dec 2): a drawing that finishes scrolls the strip to it, at the front. Only a picture
 * newer than any the strip has seen does: opening the page (the newest is what it starts from) or deleting one doesn't.
 */
object DesignerGallery {
    /** True when the gallery's newest picture, modified at [newestModified] (null: none), is newer than [seen]. */
    fun scrollsToNewest(newestModified: Long?, seen: Long): Boolean = newestModified != null && newestModified > seen
}
