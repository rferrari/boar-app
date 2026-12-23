package team.sopa.boar.engine.desktop

import java.net.InetAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** A desktop's pin: SHA-256 of its certificate's SubjectPublicKeyInfo (DER), base64url without padding. */
object Pins {
    fun of(spki: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(spki))

    /** The pin's 32 bytes, or null when it isn't one. */
    fun decode(pin: String): ByteArray? = runCatching { Base64.getUrlDecoder().decode(pin) }.getOrNull()?.takeIf { it.size == 32 }

    /** "AbCd EfGh …": the pin in groups of four, to compare with the desktop's screen by eye. */
    fun grouped(pin: String): String = pin.chunked(4).joinToString(" ")
}

/**
 * Trusts exactly one key: the desktop's, by its pin. No certificate authority, name or date is checked, because the
 * desktop's certificate is self-signed and it's the key that identifies the computer (as LocalSend and KDE Connect do).
 * OkHttp's CertificatePinner alone wouldn't do: it runs after the normal validation, which refuses a self-signed one.
 */
class PinnedTrustManager(pin: String) : X509TrustManager {
    private val expected: ByteArray = Pins.decode(pin) ?: throw IllegalArgumentException("not a pin")

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("The computer sent no certificate.")
        val seen = MessageDigest.getInstance("SHA-256").digest(leaf.publicKey.encoded)
        // Constant time, so the comparison doesn't tell how much of the key matched.
        if (!MessageDigest.isEqual(seen, expected)) throw CertificateException("The computer's key doesn't match the paired one.")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("Not a server.")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

object PinnedTls {
    /** Sockets that trust only [pin]'s key, over TLS 1.2 or newer. */
    fun socketFactory(pin: String): SSLSocketFactory {
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(PinnedTrustManager(pin)), null) }
        return ModernTls(ctx.socketFactory)
    }

    /** Any name: the pin identifies the computer, and its addresses change with the Wi-Fi. */
    val anyHost = HostnameVerifier { _, _ -> true }

    /** Leaves out SSL 3, TLS 1.0 and 1.1 where the platform still offers them. */
    private class ModernTls(private val d: SSLSocketFactory) : SSLSocketFactory() {
        private fun Socket.modern(): Socket = apply {
            if (this is SSLSocket) enabledProtocols = enabledProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
        }
        override fun getDefaultCipherSuites(): Array<String> = d.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = d.supportedCipherSuites
        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket = d.createSocket(s, host, port, autoClose).modern()
        override fun createSocket(host: String?, port: Int): Socket = d.createSocket(host, port).modern()
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = d.createSocket(host, port, localHost, localPort).modern()
        override fun createSocket(host: InetAddress?, port: Int): Socket = d.createSocket(host, port).modern()
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = d.createSocket(address, port, localAddress, localPort).modern()
    }
}
