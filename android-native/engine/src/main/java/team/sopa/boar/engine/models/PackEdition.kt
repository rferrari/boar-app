package team.sopa.boar.engine.models

import java.io.File

/**
 * A pack's edition in its file name, `<id>-2026.12.sqlite` (adam, Dec 7, "a+b"): a new edition is a new file, so it
 * never resumes into the old one, and a published edition never changes. A file without an edition (`<id>.sqlite`) is
 * the same pack's first one.
 */
object PackEdition {
    private val EDITION = Regex("""-(\d{4}\.\d{2})\.sqlite$""")

    /** "2026.12" for `<id>-2026.12.sqlite`; null for a name without an edition. */
    fun editionOf(name: String): String? = EDITION.find(name)?.groupValues?.get(1)

    /** Whether [name] is an edition of the pack [id]: `<id>.sqlite` or `<id>-YYYY.MM.sqlite`, nothing else. */
    fun sameEdition(id: String, name: String): Boolean = Regex("^" + Regex.escape(id) + """(-\d{4}\.\d{2})?\.sqlite$""").matches(name)

    /** Other editions of [asset]'s pack beside its file, newest first. */
    fun others(asset: CatalogAsset, file: File): List<File> =
        file.parentFile?.listFiles { f -> f.isFile && f.name != file.name && sameEdition(asset.id, f.name) }.orEmpty()
            // By edition: a name without one is the first, the oldest (CodeRabbit).
            .sortedByDescending { editionOf(it.name) ?: "" }
}
