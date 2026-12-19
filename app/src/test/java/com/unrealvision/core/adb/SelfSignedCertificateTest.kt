package com.unrealvision.core.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.GregorianCalendar
import java.util.TimeZone

class SelfSignedCertificateTest {

    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun parse(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

    private fun utc(year: Int, month: Int, day: Int): Date {
        val calendar = GregorianCalendar(TimeZone.getTimeZone("UTC"))
        calendar.clear()
        calendar.set(year, month - 1, day, 12, 0, 0)
        return calendar.time
    }

    @Test
    fun certificateParsesAndVerifiesAgainstItsOwnKey() {
        val der = SelfSignedCertificate.encode(keys.public, keys.private, "UnrealVision", utc(2026, 1, 1), utc(2049, 12, 31))
        val certificate = parse(der)

        certificate.verify(keys.public)
        assertEquals(3, certificate.version)
        assertEquals("CN=UnrealVision", certificate.subjectX500Principal.name)
        assertEquals(certificate.subjectX500Principal, certificate.issuerX500Principal)
        assertArrayEquals(keys.public.encoded, certificate.publicKey.encoded)
        assertEquals("SHA256withRSA", certificate.sigAlgName)
        assertEquals(utc(2026, 1, 1), certificate.notBefore)
        assertEquals(utc(2049, 12, 31), certificate.notAfter)
        assertArrayEquals(der, certificate.encoded)
    }

    @Test
    fun datesBeyond2049UseTheLongForm() {
        val der = SelfSignedCertificate.encode(keys.public, keys.private, "x", utc(2026, 6, 1), utc(2090, 6, 1))
        val certificate = parse(der)

        certificate.verify(keys.public)
        assertEquals(utc(2090, 6, 1), certificate.notAfter)
        certificate.checkValidity(utc(2060, 1, 1))
    }

    @Test
    fun nonAsciiNamesSurvive() {
        val der = SelfSignedCertificate.encode(keys.public, keys.private, "Очки №1", utc(2026, 1, 1), utc(2030, 1, 1))
        assertTrue(parse(der).subjectX500Principal.name.contains("Очки №1"))
    }
}
