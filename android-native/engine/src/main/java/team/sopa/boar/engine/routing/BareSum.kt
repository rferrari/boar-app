package team.sopa.boar.engine.routing

/**
 * A question that is only a sum ("20% de 300", "what is 12 * 7?"). Nothing to look up: the plain answer already skips the
 * library for it, but Deep Research always searched, and "Research this" on "20% de 300" cited the user's own ebook
 * (F3, 25 Nov; BOAR-250).
 */
object BareSum {
    private const val NUM = """(?:\(*[-−])?\(*\d+(?:[.,]\d+)*\)*"""
    // A minus or a slash needs its spaces: "9/11", "24/7" and "1914-1918" are not sums.
    private const val OP = """(?:\s*[+*×÷x]\s*|\s+[-−/]\s+|\s+(?:times|plus|minus|divided by|multiplied by|vezes|mais|menos|dividido por|multiplicado por)\s+)"""
    private const val PERCENT = """[-−]?\d+(?:[.,]\d+)?\s*(?:%|percent|per cent|por cento)\s*(?:of|de)\s*[-−]?\d+(?:[.,]\d+)*"""
    private const val LEAD = """(?:(?:what is|what's|how much is|calculate|compute|quanto (?:é|e|dá|da|são)|qual é|calcule|calcula|calcular)\s+)?"""
    private val SUM = Regex("""^\s*$LEAD(?:$PERCENT|$NUM(?:$OP$NUM)+)\s*=?\s*\??\s*$""", RegexOption.IGNORE_CASE)

    /** No typed sum is longer; a pasted text isn't read. */
    private const val MAX = 200

    fun matches(query: String): Boolean = query.length <= MAX && SUM.matches(query)
}
