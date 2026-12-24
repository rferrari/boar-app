package team.sopa.boar.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.desktop.PairLink.Parsed
import team.sopa.boar.engine.desktop.PairLink.Reason

class PairLinkTest {
    private val pin = "JJk3zY2FPqvhklN6wc_mdU5ZTDpl7Xofk5BkWptePLw"
    private val code = "q1w2e3r4t5y6u7i8o9p0Aa"

    private fun link(rest: String) = "boar://pair?$rest"
    private fun ok(s: String) = (PairLink.parse(s) as Parsed.Ok).link
    private fun rejected(s: String) = (PairLink.parse(s) as Parsed.Rejected).reason

    @Test fun `the desktop's link, as URLSearchParams writes it`() {
        val l = ok(link("v=1&t=tls&pin=$pin&code=$code&url=https%3A%2F%2F192.168.1.50%3A41425&url=https%3A%2F%2F10.0.0.7%3A41425"))
        assertEquals(pin, l.pin)
        assertEquals(code, l.code)
        assertEquals(listOf("https://192.168.1.50:41425", "https://10.0.0.7:41425"), l.urls)
    }

    @Test fun `the cable's link reaches loopback`() {
        assertEquals(listOf("https://127.0.0.1:41425"), ok(link("v=1&t=tls&pin=$pin&code=$code&url=https://127.0.0.1:41425")).urls)
    }

    @Test fun `an unknown version or transport is refused, not guessed`() {
        assertEquals(Reason.UNKNOWN_VERSION, rejected(link("v=2&t=tls&pin=$pin&code=$code&url=https://127.0.0.1:41425")))
        assertEquals(Reason.UNKNOWN_VERSION, rejected(link("t=tls&pin=$pin&code=$code&url=https://127.0.0.1:41425")))
        assertEquals(Reason.UNKNOWN_TRANSPORT, rejected(link("v=1&t=noise&key=abc&code=$code&url=https://127.0.0.1:41425")))
        assertEquals(Reason.UNKNOWN_TRANSPORT, rejected(link("v=1&pin=$pin&code=$code&url=https://127.0.0.1:41425")))
    }

    @Test fun `a pin must be 32 bytes of base64url`() {
        assertEquals(Reason.BAD_PIN, rejected(link("v=1&t=tls&pin=abc&code=$code&url=https://127.0.0.1:41425")))
        assertEquals(Reason.BAD_PIN, rejected(link("v=1&t=tls&code=$code&url=https://127.0.0.1:41425")))
        assertEquals(Reason.BAD_CODE, rejected(link("v=1&t=tls&pin=$pin&code=x&url=https://127.0.0.1:41425")))
    }

    @Test fun `only https on this network, http, names and public addresses are dropped`() {
        val l = ok(link("v=1&t=tls&pin=$pin&code=$code&url=http://192.168.1.5:41425&url=https://evil.example:41425&url=https://8.8.8.8:41425&url=https://192.168.1.5:41425"))
        assertEquals(listOf("https://192.168.1.5:41425"), l.urls)
        assertEquals(Reason.NO_ADDRESS, rejected(link("v=1&t=tls&pin=$pin&code=$code&url=https://8.8.8.8:41425")))
        assertEquals(Reason.NO_ADDRESS, rejected(link("v=1&t=tls&pin=$pin&code=$code")))
    }

    @Test fun `not a pairing link`() {
        assertEquals(Reason.NOT_A_PAIR_LINK, rejected("https://example.com/pair?v=1"))
        assertEquals(Reason.NOT_A_PAIR_LINK, rejected("boar://other?v=1"))
        assertEquals(Reason.NOT_A_PAIR_LINK, rejected("not a link at all"))
    }

    @Test fun `a url with a path, a query or a user is dropped`() {
        assertNull(PairLink.normalizeUrl("https://127.0.0.1:41425/v1"))
        assertNull(PairLink.normalizeUrl("https://127.0.0.1:41425?x=1"))
        assertNull(PairLink.normalizeUrl("https://me@127.0.0.1:41425"))
        assertEquals("https://127.0.0.1:41425", PairLink.normalizeUrl("https://127.0.0.1:41425/"))
        assertEquals("https://[::1]:41425", PairLink.normalizeUrl("https://[::1]:41425"))
    }

    @Test fun `no port means 443, a port out of range is dropped`() {
        assertEquals("https://127.0.0.1:443", PairLink.normalizeUrl("https://127.0.0.1"))
        assertEquals("https://127.0.0.1:65535", PairLink.normalizeUrl("https://127.0.0.1:65535"))
        for (p in listOf("0", "65536", "99999")) assertNull(p, PairLink.normalizeUrl("https://127.0.0.1:$p"))
    }

    @Test fun `the private ranges the desktop accepts, and nothing else`() {
        listOf("127.0.0.1", "10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.0.10", "169.254.1.1", "[::1]").forEach { assertTrue(it, LocalNetwork.isLocal(it)) }
        listOf("172.15.0.1", "172.32.0.1", "8.8.8.8", "192.169.0.1", "localhost", "example.com", "256.1.1.1", "1.2.3", "fe80::1", "").forEach { assertFalse(it, LocalNetwork.isLocal(it)) }
        assertTrue(LocalNetwork.isLoopback("127.0.0.1"))
        assertFalse(LocalNetwork.isLoopback("192.168.0.10"))
    }

    @Test fun `pins read and print`() {
        assertEquals(32, Pins.decode(pin)!!.size)
        assertNull(Pins.decode(pin.dropLast(2)))
        assertEquals("JJk3 zY2F", Pins.grouped(pin).take(9))
    }
}
