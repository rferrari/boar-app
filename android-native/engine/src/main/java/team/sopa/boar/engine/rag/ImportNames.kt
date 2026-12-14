package team.sopa.boar.engine.rag

/**
 * An import is named after its file (adam, Dec 14: no collection name, each file is one import). A name already taken,
 * whatever the case, gets the next free number: "trip.pdf (2)".
 */
object ImportNames {
    fun unique(name: String, taken: Collection<String>): String {
        val used = taken.map { it.trim().lowercase() }.toSet()
        if (name.lowercase() !in used) return name
        var n = 2
        while ("$name ($n)".lowercase() in used) n++
        return "$name ($n)"
    }
}
