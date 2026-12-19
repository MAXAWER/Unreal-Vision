package com.unrealvision.core.adb

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Builds the self-signed X.509 certificate that identifies this app to the phone's ADB daemon.
 *
 * The daemon ignores everything in it except the public key, so the certificate is as small as
 * the format allows: version 3, one common name, no extensions. It is encoded by hand because
 * the platform has no public API for creating certificates around an existing software key.
 */
object SelfSignedCertificate {

    /** Returns the DER encoding of a certificate for [publicKey], signed with [privateKey]. */
    fun encode(
        publicKey: PublicKey,
        privateKey: PrivateKey,
        commonName: String,
        notBefore: Date,
        notAfter: Date,
        serial: BigInteger = BigInteger.valueOf(notBefore.time.coerceAtLeast(1)),
    ): ByteArray {
        val name = sequence(set(sequence(OID_COMMON_NAME, tlv(TAG_UTF8_STRING, commonName.toByteArray(Charsets.UTF_8)))))
        val toBeSigned = sequence(
            tlv(TAG_CONTEXT_0, integer(BigInteger.valueOf(2))), // version 3
            integer(serial),
            SHA256_WITH_RSA,
            name, // issuer
            sequence(time(notBefore), time(notAfter)),
            name, // subject
            publicKey.encoded, // already a DER SubjectPublicKeyInfo
        )
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(toBeSigned)
        val signature = signer.sign()
        return sequence(toBeSigned, SHA256_WITH_RSA, tlv(TAG_BIT_STRING, byteArrayOf(0) + signature))
    }

    private const val TAG_INTEGER = 0x02
    private const val TAG_BIT_STRING = 0x03
    private const val TAG_UTF8_STRING = 0x0C
    private const val TAG_UTC_TIME = 0x17
    private const val TAG_GENERALIZED_TIME = 0x18
    private const val TAG_SEQUENCE = 0x30
    private const val TAG_SET = 0x31
    private const val TAG_CONTEXT_0 = 0xA0

    /** OBJECT IDENTIFIER 2.5.4.3 (commonName). */
    private val OID_COMMON_NAME = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    /** AlgorithmIdentifier { 1.2.840.113549.1.1.11 (sha256WithRSAEncryption), NULL }. */
    private val SHA256_WITH_RSA = sequence(
        byteArrayOf(0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B),
        byteArrayOf(0x05, 0x00),
    )

    private fun sequence(vararg parts: ByteArray) = tlv(TAG_SEQUENCE, concat(parts))

    private fun set(vararg parts: ByteArray) = tlv(TAG_SET, concat(parts))

    private fun integer(value: BigInteger) = tlv(TAG_INTEGER, value.toByteArray())

    /** Dates up to 2049 must use the two-digit-year form, later ones the four-digit form. */
    private fun time(date: Date): ByteArray {
        val calendar = Calendar.getInstance(UTC, Locale.US)
        calendar.time = date
        val generalized = calendar.get(Calendar.YEAR) !in 1950..2049
        val format = SimpleDateFormat(if (generalized) "yyyyMMddHHmmss'Z'" else "yyMMddHHmmss'Z'", Locale.US)
        format.timeZone = UTC
        val tag = if (generalized) TAG_GENERALIZED_TIME else TAG_UTC_TIME
        return tlv(tag, format.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        val length = content.size
        when {
            length < 0x80 -> out.write(length)
            length < 0x100 -> {
                out.write(0x81)
                out.write(length)
            }
            length < 0x10000 -> {
                out.write(0x82)
                out.write(length shr 8)
                out.write(length and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write(length shr 16)
                out.write((length shr 8) and 0xFF)
                out.write(length and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) out.write(part)
        return out.toByteArray()
    }

    private val UTC: TimeZone = TimeZone.getTimeZone("UTC")
}
