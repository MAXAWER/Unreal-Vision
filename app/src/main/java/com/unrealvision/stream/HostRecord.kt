package com.unrealvision.stream

import java.util.Base64

/**
 * A paired PC as [HostStore] keeps it: one preference string per host. [secret] is the paired
 * secret, wrapped with an Android Keystore key when [sealed] is true.
 */
class HostRecord(
    val id: String,
    val name: String,
    val address: String,
    val controlPort: Int,
    val flags: Int,
    val sealed: Boolean,
    val secret: ByteArray,
) {
    fun toHostInfo(): HostInfo = HostInfo(id, name, address, controlPort, flags)

    /** `1|name (base64)|address|port|flags|k or p|secret (base64)`. */
    fun encode(): String = listOf(
        VERSION, b64(name.toByteArray(Charsets.UTF_8)), address, controlPort.toString(), flags.toString(),
        if (sealed) "k" else "p", b64(secret),
    ).joinToString("|")

    companion object {
        private const val VERSION = "1"

        /** Null for a damaged record or one written by a newer version. */
        fun decode(id: String, text: String): HostRecord? {
            val parts = text.split('|')
            if (parts.size != 7 || parts[0] != VERSION) return null
            return try {
                HostRecord(
                    id = id,
                    name = String(Base64.getDecoder().decode(parts[1]), Charsets.UTF_8),
                    address = parts[2],
                    controlPort = parts[3].toInt(),
                    flags = parts[4].toInt(),
                    sealed = parts[5] == "k",
                    secret = Base64.getDecoder().decode(parts[6]),
                )
            } catch (e: IllegalArgumentException) {
                null
            }
        }

        private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    }
}
