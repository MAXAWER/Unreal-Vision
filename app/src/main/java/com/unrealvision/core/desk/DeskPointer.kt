package com.unrealvision.core.desk

import com.unrealvision.core.layout.Heading
import com.unrealvision.core.layout.Hold
import com.unrealvision.core.layout.SpaceLayout
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * The pointer on the desktop. What matters is the direction it points in; for touches and for
 * drawing that is the point ([x], [y]) of the canvas on the wall of the [plane] that carries it.
 *
 * Usually it is [over] that plane. After a window was closed or moved away from under it, it
 * hangs in the air where it was, beside whatever is nearest, until it is pushed onto something.
 */
class DeskPointer(private val desk: Desk<*>) {
    var plane = 0
        private set
    var over = false
        private set
    var x = 0f
        private set
    var y = 0f
        private set

    /** Which thing it is over, by the key of its plane; -1 in the air. */
    val key: Int get() = if (over) desk.layout.planes.getOrNull(plane)?.key ?: -1 else -1

    /** The direction it points in, in the frame of the layout as it is now. */
    val heading: Heading get() = desk.layout.heading(plane.coerceIn(0, desk.layout.count - 1), x, y)

    /** Puts it at ([toX], [toY]) of the canvas; beside all planes it goes onto the nearest one. */
    fun put(toX: Float, toY: Float) {
        val layout = desk.layout
        val found = layout.screenAt(toX, toY)
        put(if (found >= 0) found else layout.nearest(toX, toY), toX, toY)
    }

    /** Puts it on plane [index], at ([toX], [toY]) or as near to that as the plane reaches. */
    fun put(index: Int, toX: Float, toY: Float) {
        val layout = desk.layout
        if (index !in 0 until layout.count) return
        val rect = layout.rect(index)
        plane = index
        over = true
        x = toX.coerceIn(rect.left.toFloat(), rect.right - 1f)
        y = toY.coerceIn(rect.top.toFloat(), rect.bottom - 1f)
    }

    /**
     * It was pushed to ([toX], [toY]) on the wall it is on. It goes onto whatever lies uppermost in
     * that direction, over the edge of everything to the next thing there, and stays at the edge
     * where there is none. While something is [pressed] it stays on that thing's wall.
     */
    fun push(toX: Float, toY: Float, pressed: Boolean = false) {
        val layout = desk.layout
        if (plane !in 0 until layout.count) plane = 0
        if (pressed && over) {
            // The wall goes on beyond the edges, but not for ever.
            val rect = layout.rect(plane)
            x = toX.coerceIn(rect.left - rect.width.toFloat(), rect.right + rect.width.toFloat())
            y = toY.coerceIn(rect.top - rect.height.toFloat(), rect.bottom + rect.height.toFloat())
            return
        }
        // On a thing it moves with the thing's pixels; in the air, where a wall seen aslant would
        // slow it down, by the angle that many pixels are when looked at squarely.
        val aim = if (over) layout.seen(plane, toX, toY) else {
            val angle = layout.planes[plane].scale / layout.focal
            layout.seen(plane, x, y).let { Heading(it.around + (toX - x) * angle, it.rise - (toY - y) * angle) }
        }
        if (land(aim)) return
        if (over) {
            val (nextX, nextY) = layout.transport(plane, toX, toY)
            val next = layout.screenAt(nextX, nextY)
            // Something may lie on top of the spot where it arrives, even what it comes from.
            val aimThere = layout.seen(next.coerceAtLeast(0), nextX, nextY)
            val under = if (next < 0) plane else desk.planeUnder(aimThere)
            if (under == plane) put(plane, toX, toY) else if (!land(aimThere)) put(next, nextX, nextY)
            return
        }
        val now = nearest(layout.seen(plane, x, y))
        val then = nearest(aim)
        if (then != null && (now == null || then.second <= max(now.second, ROAM))) hang(then.first, aim)
    }

    /**
     * The desktop was laid out anew, [before] being how it was: the pointer goes on pointing where
     * it did, at what stands there now. With something [pressed] it stays on that.
     */
    fun follow(before: SpaceLayout, pressed: Boolean = false) {
        val layout = desk.layout
        val was = before.planes.getOrNull(plane)
        if (was == null) {
            put(0, 0f, 0f)
            return
        }
        val same = layout.indexOf(was.key)
        if (pressed && over && same >= 0 && layout.planes[same].reachable) {
            val old = before.rect(plane)
            val new = layout.rect(same)
            x += new.left - old.left
            y += new.top - old.top
            plane = same
            return
        }
        // When the space is turned, what stands in it takes the pointer along.
        val turn = if (was.hold == Hold.SPACE) before.frontYaw - layout.frontYaw else 0.0
        fun Heading.turned() = copy(around = around + turn)
        val spot = if (same >= 0) layout.pointAt(same, before.heading(plane, x, y).turned()) else null
        val aim = if (spot != null) layout.seen(same, spot.first, spot.second) else before.seen(plane, x, y).turned()
        if (land(aim)) return
        val near = nearest(aim)
        if (near != null) hang(near.first, aim) else putBeside(aim)
    }

    /**
     * The pointer goes onto what is seen where it is drawn: the head may have turned since it was
     * moved, and what was pressed may have kept it beyond its edges. Far from everything it is
     * brought back to the edge of what is nearest.
     */
    fun settle() {
        val layout = desk.layout
        if (plane !in 0 until layout.count) return
        val aim = layout.seen(plane, x, y)
        if (over && desk.planeUnder(aim) == plane) return
        if (land(aim) || layout.rect(plane).contains(x, y)) return
        val (near, off) = nearest(aim) ?: return
        val (px, py) = layout.spotSeen(near, aim) ?: return
        if (off <= ROAM) hang(near, aim) else put(near, px, py)
    }

    /** Everything lies behind whoever looks in direction [aim]: it goes onto what is the least way round. */
    private fun putBeside(aim: Heading) {
        val layout = desk.layout
        val index = layout.planes.indices.filter { layout.planes[it].reachable }.minByOrNull { abs(layout.relativeYaw(it) - aim.around) } ?: return
        val middle = layout.rect(index)
        put(index, middle.centerX.toFloat(), middle.centerY.toFloat())
        land(layout.seen(plane, x, y))
    }

    /** Goes onto what lies uppermost in direction [aim]; false when nothing does. */
    private fun land(aim: Heading): Boolean {
        val there = desk.planeUnder(aim)
        if (there < 0) return false
        val (px, py) = desk.layout.spotSeen(there, aim) ?: return false
        put(there, px, py)
        return true
    }

    private fun hang(index: Int, aim: Heading) {
        val (px, py) = desk.layout.spotSeen(index, aim) ?: return
        plane = index
        over = false
        x = px
        y = py
    }

    /** The plane nearest to direction [aim], and how far off it is, as an angle. */
    private fun nearest(aim: Heading): Pair<Int, Double>? {
        val layout = desk.layout
        var best: Pair<Int, Double>? = null
        for (index in 0 until layout.count) {
            val plane = layout.planes[index]
            if (!plane.reachable || plane.alpha <= 0f) continue
            val (px, py) = layout.spotSeen(index, aim) ?: continue
            val rect = layout.rect(index)
            val dx = maxOf(rect.left - px, 0f, px - rect.right)
            val dy = maxOf(rect.top - py, 0f, py - rect.bottom)
            val miss = hypot(dx.toDouble(), dy.toDouble()) * plane.scale / layout.focal
            if (best == null || miss < best.second) best = index to miss
        }
        return best
    }

    private companion object {
        /** How far from everything the pointer may be pushed through the air. */
        val ROAM = Math.toRadians(6.0)
    }
}
