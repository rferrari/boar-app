package team.sopa.boar.engine.models

/**
 * How a pack's description shows on its card while setup downloads and in the pack views (adam, Dec 7): over [LIMIT]
 * characters it is cut at the last word that ends at or before [LIMIT], and the card adds "… more" to expand it.
 */
object PackDescription {
    const val LIMIT = 120

    /**
     * The cut text, or null when [text] fits whole (no "more" link). The cut never splits a word: it ends where the next
     * character is a space, and drops a comma, semicolon or colon left at its end (a full stop stays). One word longer
     * than [limit] is the only case cut inside a word.
     */
    fun cut(text: String, limit: Int = LIMIT): String? {
        val trimmed = text.trim()
        if (trimmed.length <= limit) return null
        // The last space at or before the limit: the text before it ends a word.
        val space = trimmed.lastIndexOf(' ', limit)
        val head = if (space > 0) trimmed.substring(0, space) else trimmed.substring(0, limit)
        return head.trimEnd().trimEnd(',', ';', ':').trimEnd().ifEmpty { trimmed.substring(0, limit) }
    }
}
