package com.unrealvision.stream

/**
 * The head pose datagram the phone sends to the host for SteamVR sessions, at least 250 a second.
 *
 * Orientation and angular velocity are in OpenVR's tracking space: x right, y up, z towards the
 * back of the head; identity is looking straight ahead as at the last re-centring.
 */
object PosePacket {
    const val SIZE = 44
    private const val FLAG_VALID = 1

    fun encode(
        session: Int,
        phoneNanos: Long,
        qx: Float, qy: Float, qz: Float, qw: Float,
        wx: Float, wy: Float, wz: Float,
        valid: Boolean = true,
    ): ByteArray = LeWriter(SIZE)
        .u8(UvProtocol.POSE_MAGIC).u8(if (valid) FLAG_VALID else 0).u16(0)
        .u32(session).u64(phoneNanos)
        .f32(qx).f32(qy).f32(qz).f32(qw)
        .f32(wx).f32(wy).f32(wz)
        .toByteArray()
}
