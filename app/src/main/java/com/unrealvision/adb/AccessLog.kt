package com.unrealvision.adb

import com.unrealvision.Journal

/**
 * What every attempt to get the built-in access went through, step by step, in words: the
 * switches found in Settings, the ports tried, what the phone answered. Shown on the access
 * screen, where it can be copied and sent along with a question.
 *
 * Never holds key material or the pairing code.
 */
object AccessLog : Journal("access-log.txt", maxLines = 400, tag = "access")
