package com.unrealvision.adb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.unrealvision.core.adb.SelfSignedCertificate
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.GregorianCalendar
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The RSA identity this app presents to the phone's ADB daemon.
 *
 * ADB needs raw access to the private key (its handshake signs with a padding the hardware
 * keystore does not offer), so the key is generated in software. It is then stored encrypted
 * with an AES key that never leaves the Android keystore: a copy of the app's files is useless
 * on another device, and whoever holds this key may run shell commands on the phone.
 */
internal object AdbKeys {
    class Identity(val privateKey: PrivateKey, val certificate: X509Certificate)

    private const val TAG = "UnrealVision"
    private const val WRAP_ALIAS = "unrealvision.adb.wrap"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val FORMAT_VERSION = 1
    private const val IV_LENGTH = 12

    private var cached: Identity? = null

    /** Loads the identity, creating a new one on first use (or when the stored one is unreadable). */
    @Synchronized
    fun get(context: Context): Identity {
        cached?.let { return it }
        // A key that is there but cannot be read right now (the keystore can fail for a moment)
        // is not replaced: the phone trusts that one, and a new one would need pairing again.
        val identity = if (!exists(context)) {
            create(context)
        } else {
            try {
                read(context)
            } catch (t: Throwable) {
                Log.w(TAG, "stored ADB key is unreadable right now: $t")
                AccessLog.fail("чтение ключа приложения", t)
                throw t
            } ?: create(context)
        }
        cached = identity
        return identity
    }

    /** True when an identity is already stored, i.e. pairing may have been done with it. */
    fun exists(context: Context): Boolean = keyFile(context).isFile && certificateFile(context).isFile

    private fun directory(context: Context) = File(context.filesDir, "adb")

    private fun keyFile(context: Context) = File(directory(context), "key.bin")

    private fun certificateFile(context: Context) = File(directory(context), "cert.der")

    private fun read(context: Context): Identity? {
        if (!exists(context)) return null
        val stored = keyFile(context).readBytes()
        if (stored.size <= 1 + IV_LENGTH || stored[0].toInt() != FORMAT_VERSION) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val key = existingWrapKey() ?: return null
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, stored, 1, IV_LENGTH))
        val encoded = cipher.doFinal(stored, 1 + IV_LENGTH, stored.size - 1 - IV_LENGTH)
        val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(encoded))
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certificateFile(context).readBytes())) as X509Certificate
        return Identity(privateKey, certificate)
    }

    private fun create(context: Context): Identity {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val notBefore = Date(System.currentTimeMillis() - 24L * 60 * 60 * 1000)
        val notAfter = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2049, 11, 31, 23, 59, 59)
        }.time
        val der = SelfSignedCertificate.encode(pair.public, pair.private, "UnrealVision", notBefore, notAfter)
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, newWrapKey())
        val wrapped = cipher.doFinal(pair.private.encoded)
        check(cipher.iv.size == IV_LENGTH) { "unexpected IV length ${cipher.iv.size}" }

        directory(context).mkdirs()
        keyFile(context).writeBytes(byteArrayOf(FORMAT_VERSION.toByte()) + cipher.iv + wrapped)
        certificateFile(context).writeBytes(der)
        Log.i(TAG, "created a new ADB identity")
        return Identity(pair.private, certificate)
    }

    private fun existingWrapKey(): SecretKey? =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.getKey(WRAP_ALIAS, null) as SecretKey?

    private fun newWrapKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
