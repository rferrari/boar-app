package team.sopa.boar.engine.desktop

/**
 * The only addresses the desktop connection calls: loopback (the USB cable's `adb reverse`) and the private IPv4
 * ranges the desktop itself accepts (127.x, 10.x, 172.16–31.x, 192.168.x, 169.254.x). IP literals only: a name would
 * need DNS, which could point it anywhere, so BOAR stays offline-first and never leaves the user's own network.
 */
object LocalNetwork {
    fun isLocal(host: String): Boolean {
        val h = host.removePrefix("[").removeSuffix("]")
        if (h == "::1") return true
        val parts = h.split('.')
        if (parts.size != 4) return false
        val b = parts.map { p -> p.takeIf { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) }?.toInt()?.takeIf { it in 0..255 } ?: return false }
        return b[0] == 127 || b[0] == 10 || (b[0] == 172 && b[1] in 16..31) || (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)
    }

    /** Loopback: the desktop reached over the USB cable. */
    fun isLoopback(host: String): Boolean = host.removePrefix("[").removeSuffix("]").let { it == "::1" || it.startsWith("127.") }
}
