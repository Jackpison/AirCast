package com.aircast.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * This install's TLS identity: a P-256 key and a self-signed certificate.
 * Browsers only allow screen capture on HTTPS pages, and nobody can issue a public certificate for a TV at home.
 */
class TlsIdentity(val key: PrivateKey, val certificate: X509Certificate) {
    val fingerprint: String = fingerprint(certificate)

    fun serverContext(): SSLContext {
        val password = CharArray(0)
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("aircast", key, password, arrayOf(certificate))
        }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }
        return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, SecureRandom()) }
    }

    fun encodedKey(): ByteArray = key.encoded
    fun encodedCertificate(): ByteArray = certificate.encoded

    companion object {
        fun fingerprint(c: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(c.encoded).toHex()

        fun load(key: ByteArray, certificate: ByteArray) = TlsIdentity(
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(key)), parse(certificate),
        )

        fun create(commonName: String, now: Long = System.currentTimeMillis()): TlsIdentity {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val algorithm = seq(oid(0x2A, 0x86, 0x48, 0xCE, 0x3D, 0x04, 0x03, 0x02)) // ecdsa-with-SHA256
            val name = seq(der(0x31, seq(oid(0x55, 0x04, 0x03), der(0x0C, commonName.toByteArray()))))
            val serial = BigInteger(120, SecureRandom()).setBit(119)
            val tbs = seq(
                der(0xA0, der(0x02, byteArrayOf(2))), // v3
                der(0x02, serial.toByteArray()),
                algorithm,
                name,
                seq(time(now - 2 * DAY), time(now + 3650 * DAY)),
                name,
                pair.public.encoded,
            )
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(pair.private); update(tbs); sign()
            }
            val cert = seq(tbs, algorithm, der(0x03, byteArrayOf(0) + signature))
            return TlsIdentity(pair.private, parse(cert))
        }

        /** TLS 1.2 and up; Android 9 and older still offer 1.0 by default. */
        internal fun modern(supported: Array<String>) = supported.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()

        /** Client side: accept exactly one certificate, or on first use report which one was seen. */
        fun pinnedContext(expected: String?, seen: (String) -> Unit): SSLContext {
            val trust = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, auth: String) = throw CertificateException()
                override fun checkServerTrusted(chain: Array<X509Certificate>, auth: String) {
                    val actual = fingerprint(chain.first())
                    if (expected != null && expected != actual) throw CertificateException("The TV's identity has changed")
                    seen(actual)
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        }

        private const val DAY = 86_400_000L

        private fun parse(cert: ByteArray) =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(cert)) as X509Certificate

        private fun der(tag: Int, content: ByteArray): ByteArray {
            val n = content.size
            val head = when {
                n < 128 -> byteArrayOf(tag.toByte(), n.toByte())
                n < 256 -> byteArrayOf(tag.toByte(), 0x81.toByte(), n.toByte())
                else -> byteArrayOf(tag.toByte(), 0x82.toByte(), (n shr 8).toByte(), n.toByte())
            }
            return head + content
        }

        private fun seq(vararg parts: ByteArray) =
            der(0x30, ByteArrayOutputStream().also { out -> parts.forEach(out::write) }.toByteArray())

        private fun oid(vararg b: Int) = der(0x06, ByteArray(b.size) { b[it].toByte() })

        private fun time(t: Long): ByteArray {
            val f = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            val text = f.format(Date(t))
            // UTCTime up to 2049, GeneralizedTime afterwards (RFC 5280).
            return if (text < "2050") der(0x17, text.substring(2).toByteArray()) else der(0x18, text.toByteArray())
        }
    }
}
