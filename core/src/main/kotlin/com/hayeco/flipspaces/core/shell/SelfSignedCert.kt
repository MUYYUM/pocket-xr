package com.hayeco.flipspaces.core.shell

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A self-signed X.509 v3 certificate for Pocket XR's ADB key, which Wireless debugging's TLS asks for. adbd checks the
 * key in it, not its name or dates. Built here with a small DER writer instead of a certificate library (none is on
 * Android's public API, and the one libadb's sample uses is a second JitPack package).
 */
object SelfSignedCert {
    private const val SHA256_WITH_RSA = "1.2.840.113549.1.1.11"
    private const val COMMON_NAME = "2.5.4.3"

    /** DER bytes of the certificate, signed with SHA256withRSA by [privateKey]. */
    fun build(
        publicKey: PublicKey,
        privateKey: PrivateKey,
        commonName: String,
        notBefore: Date,
        notAfter: Date,
        serial: BigInteger,
    ): ByteArray {
        val algorithm = Der.sequence(Der.oid(SHA256_WITH_RSA), Der.nul())
        val name = Der.sequence(Der.set(Der.sequence(Der.oid(COMMON_NAME), Der.utf8(commonName))))
        val tbs = Der.sequence(
            Der.explicit(0, Der.integer(BigInteger.valueOf(2))),
            Der.integer(serial),
            algorithm,
            name,
            Der.sequence(Der.time(notBefore), Der.time(notAfter)),
            name,
            publicKey.encoded,
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(tbs)
            sign()
        }
        return Der.sequence(tbs, algorithm, Der.bitString(signature))
    }
}

/** The few DER encodings a certificate needs. */
internal object Der {
    fun sequence(vararg parts: ByteArray): ByteArray = tagged(0x30, concat(parts))
    fun set(vararg parts: ByteArray): ByteArray = tagged(0x31, concat(parts))
    fun integer(value: BigInteger): ByteArray = tagged(0x02, value.toByteArray())
    fun nul(): ByteArray = byteArrayOf(0x05, 0x00)
    fun utf8(s: String): ByteArray = tagged(0x0C, s.toByteArray(Charsets.UTF_8))
    fun bitString(bytes: ByteArray): ByteArray = tagged(0x03, byteArrayOf(0) + bytes)
    fun explicit(tag: Int, inner: ByteArray): ByteArray = tagged(0xA0 or tag, inner)

    /** UTCTime before 2050, GeneralizedTime from 2050 (RFC 5280 4.1.2.5). */
    fun time(date: Date): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val year = java.util.Calendar.getInstance(utc).apply { time = date }.get(java.util.Calendar.YEAR)
        val (tag, pattern) = if (year < 2050) 0x17 to "yyMMddHHmmss'Z'" else 0x18 to "yyyyMMddHHmmss'Z'"
        val text = SimpleDateFormat(pattern, Locale.ROOT).apply { timeZone = utc }.format(date)
        return tagged(tag, text.toByteArray(Charsets.US_ASCII))
    }

    fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((arcs[0] * 40 + arcs[1]).toInt())
        for (arc in arcs.drop(2)) {
            val bytes = ArrayList<Int>()
            var v = arc
            bytes.add((v and 0x7F).toInt())
            v = v shr 7
            while (v > 0) {
                bytes.add(((v and 0x7F) or 0x80).toInt())
                v = v shr 7
            }
            bytes.asReversed().forEach { out.write(it) }
        }
        return tagged(0x06, out.toByteArray())
    }

    fun tagged(tag: Int, content: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + length(content.size) + content

    private fun length(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n <= 0xFF -> byteArrayOf(0x81.toByte(), n.toByte())
        n <= 0xFFFF -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        else -> byteArrayOf(0x83.toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }
}
