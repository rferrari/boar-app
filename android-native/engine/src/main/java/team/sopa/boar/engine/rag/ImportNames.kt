package team.sopa.boar.engine.rag

/**
 * A collection imported without a name (adam, Dec 13: the name is optional): "Import N" ("Importação N"), N one more than
 * the highest "Import N" already taken, saved or still waiting. Another name that only starts like one doesn't count.
 */
object ImportNames {
    fun next(taken: Collection<String>, base: String): String {
        val own = Regex("^${Regex.escape(base)} (\\d{1,6})$", RegexOption.IGNORE_CASE)
        val top = taken.mapNotNull { own.matchEntire(it.trim())?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return "$base ${top + 1}"
    }
}
