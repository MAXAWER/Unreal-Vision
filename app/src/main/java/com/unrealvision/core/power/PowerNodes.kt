package com.unrealvision.core.power

import com.unrealvision.core.input.Ev
import com.unrealvision.core.input.InputNode

/**
 * Which nodes to take for the power button. The phone's own node must be among them: a wireless
 * keyboard's "System Control" node carries exactly POWER, SLEEP and WAKEUP as well, and holding
 * only that one would look like success while the button still puts Android to sleep.
 */
data class PowerNodes(val grab: List<InputNode>, val read: List<InputNode>, val ignored: List<InputNode>) {
    val canGrab: Boolean get() = grab.any { !it.external }

    companion object {
        private val POWER_LIKE = setOf(Ev.KEY_POWER, 142, 143, 356)

        fun of(nodes: List<InputNode>): PowerNodes {
            val power = nodes.filter { Ev.KEY_POWER in it.keys }
            val pure = power.filter { it.keys.all { key -> key in POWER_LIKE } }
            // Touch and fingerprint drivers often claim KEY_POWER for a gesture: they are never
            // taken (their other keys would go too), but the journal must name them.
            val small = power.filter { it !in pure && !it.external && it.keys.size <= 12 && it.axes.isEmpty() }
            return PowerNodes(grab = pure, read = pure.filter { !it.external } + small, ignored = power - pure.toSet() - small.toSet())
        }
    }
}
