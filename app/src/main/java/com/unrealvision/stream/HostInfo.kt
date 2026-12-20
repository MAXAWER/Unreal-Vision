package com.unrealvision.stream

/**
 * A PC running the Unreal Vision host program, as found by discovery or remembered from pairing.
 *
 * [id] is the host's permanent 16 byte id as 32 lowercase hex digits; it identifies the PC even
 * when its address changes. [address] is an IP literal.
 */
data class HostInfo(
    val id: String,
    val name: String,
    val address: String,
    val controlPort: Int = UvProtocol.CONTROL_PORT,
    val flags: Int = 0,
) {
    /** The SteamVR driver is installed on the PC. */
    val hasSteamVr: Boolean get() = flags and UvProtocol.HOST_STEAMVR != 0

    /** The virtual monitor driver is installed, so the PC can plug in an extra screen. */
    val hasVirtualDisplay: Boolean get() = flags and UvProtocol.HOST_VIRTUAL_DISPLAY != 0

    /** The host runs as a Windows service and can show the lock screen. */
    val isService: Boolean get() = flags and UvProtocol.HOST_SERVICE != 0
}
