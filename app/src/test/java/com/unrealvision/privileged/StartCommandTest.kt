package com.unrealvision.privileged

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ADB library sizes a request by its characters, not its bytes, so a command with anything
 * but ASCII in it fails with a BufferOverflowException on the phone. These must stay ASCII.
 */
class StartCommandTest {
    private fun ascii(text: String) = text.all { it.code in 1..127 }

    @Test
    fun startCommandIsAscii() {
        val command = ServerMain.startCommand(
            "/data/app/~~OuxWKKb6gi7aidVOOtOYvg==/com.unrealvision-X8vOBOpHLErr4Q1dlGEOQQ==/base.apk",
            10234, "0123456789abcdef0123456789abcdef", "com.unrealvision",
        )
        assertTrue(command, ascii(command))
    }

    @Test
    fun diagnosticCommandIsAscii() {
        assertTrue(ServerMain.diagnosticCommand, ascii(ServerMain.diagnosticCommand))
    }

    @Test
    fun probeCommandIsAscii() {
        val command = ServerMain.probeCommand("/data/app/~~x==/com.unrealvision-y==/base.apk")
        assertTrue(command, ascii(command))
    }
}
