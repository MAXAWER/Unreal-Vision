package com.unrealvision.core.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureWindowsTest {

    private val dump = """
        WINDOW MANAGER WINDOWS (dumpsys window windows)
          Window #0 Window{d1c3e4f u0 com.netflix.mediaclient/com.netflix.mediaclient.ui.player.PlayerActivity}:
            mDisplayId=12 rootTaskId=45 mSession=Session{8e1 1234:u0a10234} mClient=android.os.BinderProxy@1
            mOwnerUid=10234 showForAllUsers=false package=com.netflix.mediaclient appop=NONE
            mAttrs={(0,0)(fillxfill) sim={adjust=pan forwardNavigation} ty=BASE_APPLICATION fmt=TRANSPARENT wanim=0x10302f8
              fl=LAYOUT_IN_SCREEN LAYOUT_INSET_DECOR SECURE SPLIT_TOUCH HARDWARE_ACCELERATED
              pfl=NO_MOVE_ANIMATION FORCE_DRAW_STATUS_BAR_BACKGROUND
          Window #1 Window{a2 u0 com.google.android.youtube/com.google.android.apps.youtube.app.watchwhile.MainActivity}:
            mDisplayId=13 rootTaskId=46 mSession=Session{8e2 2345:u0a10111} mClient=android.os.BinderProxy@2
            mOwnerUid=10111 showForAllUsers=false package=com.google.android.youtube appop=NONE
            mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION fmt=TRANSPARENT
              fl=LAYOUT_IN_SCREEN LAYOUT_INSET_DECOR SPLIT_TOUCH HARDWARE_ACCELERATED
              pfl=SECURE_SYSTEM_OVERLAY
          Window #2 Window{a3 u0 com.example.bank/com.example.bank.Main}:
            mDisplayId=0 rootTaskId=1 mSession=Session{8e3 3456:u0a10222} mClient=android.os.BinderProxy@3
            mOwnerUid=10222 showForAllUsers=false package=com.example.bank appop=NONE
            mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION fl=SECURE
    """.trimIndent()

    @Test
    fun findsTheSecureAppOnTheDisplayAsked() {
        assertEquals(setOf("com.netflix.mediaclient"), SecureWindows.securePackages(dump, 12))
    }

    @Test
    fun aPrivateFlagNamedSecureIsNotTheSecureFlag() {
        assertTrue(SecureWindows.securePackages(dump, 13).isEmpty())
    }

    @Test
    fun windowsOnOtherDisplaysDoNotCount() {
        assertEquals(setOf("com.example.bank"), SecureWindows.securePackages(dump, 0))
        assertTrue(SecureWindows.securePackages(dump, 99).isEmpty())
    }

    @Test
    fun thePackageComesFromTheWindowTitleWhenNoPackageLineIsPrinted() {
        val short = """
              Window #0 Window{d1 u0 ru.kinopoisk/ru.kinopoisk.Player}:
                mDisplayId=20 rootTaskId=5
                mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION fl=SECURE HARDWARE_ACCELERATED
        """.trimIndent()
        assertEquals(setOf("ru.kinopoisk"), SecureWindows.securePackages(short, 20))
    }

    @Test
    fun theShellFilterKeepsOnlyAsciiAndTheLinesTheParserReads() {
        val command = SecureWindows.COMMAND
        assertTrue(command.all { it.code in 32..126 })
        assertTrue(command.startsWith("dumpsys window windows"))
    }
}
