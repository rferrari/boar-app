package team.sopa.boar.engine.desktop

import java.net.URI
import java.net.URLDecoder

/**
 * A pairing link from DeepDen, shown as a QR code (boar-remote
 * docs/PROTOCOL.md, "Pairing link"):
 *
 *     boar://pair?v=1&t=tls&pin=<SHA-256 of the key, base64url>&code=<one-time>&url=https%3A%2F%2F192.168.1.50%3A41425[&url=…]
 *
 * Only version 1 and the TLS transport are known; anything else is refused, never guessed. Each address must be an
 * https URL on this phone's own network or loopback (the cable's `adb reverse`); the others are dropped, and a link
 * with none left is refused.
 */
data class PairLink(val pin: String, val code: String, val urls: List<String>) {

    sealed interface Parsed {
        data class Ok(val link: PairLink) : Parsed
        data class Rejected(val reason: Reason) : Parsed
    }

    enum class Reason { NOT_A_PAIR_LINK, UNKNOWN_VERSION, UNKNOWN_TRANSPORT, BAD_PIN, BAD_CODE, NO_ADDRESS }

    companion object {
        const val VERSION = "1"
        const val TRANSPORT_TLS = "tls"
        /** More than a computer has addresses; a longer list is someone else's link. */
        const val MAX_URLS = 8
        private val CODE = Regex("[A-Za-z0-9_-]{16,128}")

        fun parse(link: String): Parsed {
            val uri = runCatching { URI(link.trim()) }.getOrNull()
            if (uri == null || !uri.scheme.equals("boar", ignoreCase = true) || !uri.host.equals("pair", ignoreCase = true)) return Parsed.Rejected(Reason.NOT_A_PAIR_LINK)
            val params = query(uri.rawQuery ?: "")
            fun one(key: String) = params.lastOrNull { it.first == key }?.second
            if (one("v") != VERSION) return Parsed.Rejected(Reason.UNKNOWN_VERSION)
            if (one("t") != TRANSPORT_TLS) return Parsed.Rejected(Reason.UNKNOWN_TRANSPORT)
            val pin = one("pin")?.takeIf { Pins.decode(it) != null } ?: return Parsed.Rejected(Reason.BAD_PIN)
            val code = one("code")?.takeIf { CODE.matches(it) } ?: return Parsed.Rejected(Reason.BAD_CODE)
            val urls = params.filter { it.first == "url" }.mapNotNull { normalizeUrl(it.second) }.distinct().take(MAX_URLS)
            if (urls.isEmpty()) return Parsed.Rejected(Reason.NO_ADDRESS)
            return Parsed.Ok(PairLink(pin, code, urls))
        }

        /** `https://<a local IP>:<port>`, without a path; null for anything else (http, a name, a public address). */
        fun normalizeUrl(raw: String): String? {
            val u = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
            if (!u.scheme.equals("https", ignoreCase = true) || u.rawUserInfo != null || u.rawQuery != null || u.rawFragment != null) return null
            if (!(u.rawPath.isNullOrEmpty() || u.rawPath == "/")) return null
            val host = u.host ?: return null
            if (!LocalNetwork.isLocal(host)) return null
            val port = if (u.port == -1) 443 else u.port.takeIf { it in 1..65535 } ?: return null
            return "https://$host:$port"
        }

        private fun query(raw: String): List<Pair<String, String>> = raw.split('&').filter { it.isNotEmpty() }.mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) return@mapNotNull null
            runCatching { decode(part.substring(0, i)) to decode(part.substring(i + 1)) }.getOrNull()
        }

        private fun decode(s: String) = URLDecoder.decode(s, Charsets.UTF_8.name())
    }
}
