package com.unrealvision.stream

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The phone's UVLink identity and the PCs it is paired with, in the private preferences file
 * `uvlink`. A paired secret lets its holder type on the PC, so it is wrapped with a key that never
 * leaves the Android Keystore (stored as is only on a phone whose Keystore does not work).
 * Thread-safe.
 */
class HostStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("uvlink", Context.MODE_PRIVATE)

    /** This phone's id towards every PC: 16 random bytes made on first use. */
    val deviceId: ByteArray
        @Synchronized get() {
            prefs.getString(KEY_DEVICE_ID, null)?.let { UvProtocol.idBytes(it) }?.takeIf { it.size == 16 }?.let { return it }
            val id = UvCrypto.randomBytes(UvProtocol.DEVICE_ID_SIZE)
            prefs.edit().putString(KEY_DEVICE_ID, UvProtocol.hexId(id)).apply()
            return id
        }

    @Synchronized
    fun pairedHosts(): List<HostInfo> = records().map { it.toHostInfo() }.sortedBy { it.name.lowercase() }

    @Synchronized
    fun isPaired(hostId: String): Boolean = record(hostId) != null

    /** The paired secret for [hostId], or null when not paired (or no longer readable). */
    @Synchronized
    fun secret(hostId: String): ByteArray? {
        val record = record(hostId) ?: return null
        if (!record.sealed) return record.secret
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(128, record.secret, 0, IV_SIZE))
            cipher.doFinal(record.secret, IV_SIZE, record.secret.size - IV_SIZE)
        } catch (e: Exception) {
            Log.w(TAG, "paired secret of $hostId cannot be unwrapped", e)
            null
        }
    }

    /** Remembers a freshly paired PC; false when it could not be written. */
    @Synchronized
    fun save(host: HostInfo, secret: ByteArray): Boolean {
        var sealed = true
        val stored = try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
            cipher.iv + cipher.doFinal(secret)
        } catch (e: Exception) {
            Log.w(TAG, "Android Keystore unavailable, storing the pairing unwrapped", e)
            sealed = false
            secret
        }
        val record = HostRecord(host.id, host.name, host.address, host.controlPort, host.flags, sealed, stored)
        return prefs.edit().putString(KEY_HOST + host.id, record.encode()).commit()
    }

    /** Updates name and address of a paired PC after it was reached (DHCP may move it). */
    @Synchronized
    fun updateAddress(host: HostInfo) {
        val old = record(host.id) ?: return
        if (old.name == host.name && old.address == host.address && old.controlPort == host.controlPort && old.flags == host.flags) return
        val record = HostRecord(host.id, host.name, host.address, host.controlPort, host.flags, old.sealed, old.secret)
        prefs.edit().putString(KEY_HOST + host.id, record.encode()).apply()
    }

    @Synchronized
    fun remove(hostId: String) {
        prefs.edit().remove(KEY_HOST + hostId).apply()
    }

    private fun record(hostId: String): HostRecord? =
        prefs.getString(KEY_HOST + hostId, null)?.let { HostRecord.decode(hostId, it) }

    private fun records(): List<HostRecord> = prefs.all.mapNotNull { (key, value) ->
        if (key.startsWith(KEY_HOST) && value is String) HostRecord.decode(key.removePrefix(KEY_HOST), value) else null
    }

    private fun keystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val TAG = "UvLink"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_HOST = "host."
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "uvlink-pairing"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
