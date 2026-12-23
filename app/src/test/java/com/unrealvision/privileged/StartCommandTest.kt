package com.unrealvision.privileged

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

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

    // ------------------------------------------------------------ the script for a computer

    /** What the script says on a phone where the processes [running] are there after a while. */
    private fun said(running: String): String {
        val tools = Files.createTempDirectory("tools").toFile()
        for ((name, body) in mapOf("ps" to "echo '$running'", "sleep" to "")) File(tools, name).also { it.writeText("#!/bin/sh\n$body\n") }.setExecutable(true)
        val script = File(tools, "start.sh").also { it.writeText(ServerMain.computerScript("(true) &")) }
        val run = ProcessBuilder("sh", script.path).redirectErrorStream(true)
        run.environment()["PATH"] = "${tools.path}:${System.getenv("PATH")}"
        return run.start().inputStream.bufferedReader().readText().also { tools.deleteRecursively() }
    }

    @Test
    fun theComputerIsToldWhatCameOfIt() {
        assertTrue("Готово" in said("4711 ${ServerMain.PROCESS_NAME}"))
        val failed = said("4711 sh")
        assertTrue(failed, "Не получилось" in failed && "Готово" !in failed)
    }
}
