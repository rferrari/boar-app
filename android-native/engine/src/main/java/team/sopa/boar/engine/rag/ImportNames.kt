package team.sopa.boar.engine.rag

/**
 * An import is named after its file (adam, Dec 14: no collection name, each file is one import). A name already taken,
 * whatever the case, gets the next free number: "trip.pdf (2)".
 */
object ImportNames {
    fun unique(name: String, taken: Collection<String>): String {
        // Trimmed and in any case, on both sides: " trip.pdf" and "TRIP.pdf" are the same name (CodeRabbit on PR 195).
        val base = name.trim()
        val used = taken.map { it.trim().lowercase() }.toSet()
        if (base.lowercase() !in used) return base
        var n = 2
        while ("$base ($n)".lowercase() in used) n++
        return "$base ($n)"
    }
}
