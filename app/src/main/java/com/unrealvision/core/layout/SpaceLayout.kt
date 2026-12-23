package com.unrealvision.core.layout

import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.tracking.NeckModel
import com.unrealvision.core.tracking.PlaneShift
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** What a plane keeps its place by while the viewer turns the head. */
enum class Hold {
    /** It stands in the space, wherever that is turned to. */
    SPACE,

    /** It stays before the viewer, and comes along once the head has turned to something else. */
    SHELL,

    /** It never leaves the view. */
    VIEW,
}

/**
 * One thing standing in the spatial desktop: a screen, a window, the dock, the home view.
 *
 * [yaw] and [pitch] are the direction of its centre in radians, right and up positive, counted
 * from what it [hold]s on to. [scale] enlarges it as seen, without giving it more pixels.
 */
data class SpacePlane(
    /** Stays the same for the same thing from one layout to the next. */
    val key: Int,
    val size: Size,
    val yaw: Double,
    val pitch: Double,
    val scale: Double = 1.0,
    val hold: Hold = Hold.SPACE,
    /** How far away it is, as a share of the distance things have by default. It only shows in depth. */
    val near: Double = 1.0,
    /** The cursor may go there. */
    val reachable: Boolean = true,
    /** How solid it is drawn: 0 not at all. */
    val alpha: Float = 1f,
) {
    val attached: Boolean get() = hold != Hold.SPACE
}

/**
 * The desktop in space at one moment: flat planes that face the viewer, each of which is also a
 * rectangle of its own on one flat canvas. Drawing, touches and the cursor live on the canvas, and
 * every plane is shown through the matrix of its place in space. [frontYaw] is where the space is
 * turned to, i.e. which of its directions lies straight ahead of a head at rest.
 */
class SpaceLayout(
    val planes: List<SpacePlane>,
    /** Distance of the planes in pixels: the focal length of the glasses. */
    val focal: Double,
    view: Size,
    val frontYaw: Double,
) {
    val count: Int get() = planes.size

    /** How far the shell's planes have followed the head from the front. */
    var shellYaw = 0.0

    /** Where the view points, for what never leaves it. */
    var viewYaw = 0.0
    var viewPitch = 0.0

    /** Where the eyes are while the desktop is seen through the head's pose; null while it is drawn straight ahead. */
    var viewpoint: Viewpoint? = null

    private val rects: List<IRect>
    val canvas: Size

    init {
        // Side by side in rows of a few, so that nothing overlaps for touches; where they lie on
        // the canvas has nothing to do with where they are in space.
        val placed = ArrayList<IRect>(planes.size)
        var x = 0
        var y = 0
        var rowHeight = 0
        var width = 0
        planes.forEachIndexed { index, plane ->
            if (index > 0 && index % PER_ROW == 0) {
                x = 0
                y += rowHeight + SPACING
                rowHeight = 0
            }
            placed += IRect.ofSize(x, y, plane.size.width, plane.size.height)
            x += plane.size.width + SPACING
            rowHeight = max(rowHeight, plane.size.height)
            width = max(width, x - SPACING)
        }
        rects = placed
        canvas = Size(max(width, view.width), max(y + rowHeight, view.height))
    }

    /** Plane [index] on the canvas. */
    fun rect(index: Int): IRect = rects[index]

    fun indexOf(key: Int): Int = planes.indexOfFirst { it.key == key }

    /** Direction of plane [index]'s centre against the front. */
    fun relativeYaw(index: Int): Double = turn(index) + aside(index)

    /** Its height against eye level. */
    fun relativePitch(index: Int): Double = planes[index].let { if (it.hold == Hold.VIEW) it.pitch + viewPitch else it.pitch }

    /**
     * Which way the wall that plane [index] lies on is turned. Windows stand around the viewer,
     * each on a wall of its own; what belongs to the shell or to the view lies on one flat wall
     * before the eyes, so that it is as sharp and as straight as on a monitor.
     */
    fun turn(index: Int): Double = planes[index].let {
        when (it.hold) {
            Hold.SPACE -> it.yaw - frontYaw
            Hold.SHELL -> shellYaw
            Hold.VIEW -> viewYaw
        }
    }

    /** How far to the side its middle is on that wall, as an angle. */
    fun aside(index: Int): Double = planes[index].let { if (it.attached) it.yaw else 0.0 }

    // Where the canvas lies straight ahead of plane [index]'s wall, and how far away.
    private fun planeFocal(index: Int): Double = focal / planes[index].scale
    private fun aheadX(index: Int): Double =
        rects[index].let { (it.left + it.right) / 2.0 } - tan(aside(index)) * planeFocal(index)
    private fun aheadY(index: Int): Double =
        rects[index].let { (it.top + it.bottom) / 2.0 } + tan(planes[index].pitch) * planeFocal(index)

    /** The direction in which the point ([x], [y]) of the canvas lies when it is on plane [index], were the eyes where the neck is. */
    fun heading(index: Int, x: Float, y: Float): Heading = heading(index, x, y, null)

    /** The point of plane [index] (or of the wall it lies on) in direction [heading], see there; null behind it. */
    fun pointAt(index: Int, heading: Heading): Pair<Float, Float>? = pointAt(index, heading, null)

    /**
     * Like [heading] from where the eyes really are. Things hang at different distances, so what is
     * drawn before what depends on how the head is turned and where it leans.
     */
    fun seen(index: Int, x: Float, y: Float): Heading = heading(index, x, y, viewpoint)

    /** The point of plane [index] that is [seen] in direction [heading]. */
    fun spotSeen(index: Int, heading: Heading): Pair<Float, Float>? = pointAt(index, heading, viewpoint)

    private fun heading(index: Int, x: Float, y: Float, from: Viewpoint?): Heading {
        val away = planeFocal(index)
        val aside = (x - aheadX(index)) / away
        val above = (aheadY(index) - y) / away
        if (planes[index].hold == Hold.VIEW) {
            // The view's own wall does not stand upright, it nods with the head.
            val c = cos(viewPitch)
            val s = sin(viewPitch)
            val ahead = c - above * s
            return Heading(viewYaw + atan2(aside, ahead), (above * c + s) / hypot(aside, ahead))
        }
        val eye = from?.against(turn(index), planes[index].near) ?: return Heading(turn(index) + atan(aside), above / hypot(1.0, aside))
        return Heading(turn(index) + atan2(aside - eye.x, 1 + eye.z), (above - eye.y) / hypot(aside - eye.x, 1 + eye.z))
    }

    private fun pointAt(index: Int, heading: Heading, from: Viewpoint?): Pair<Float, Float>? {
        val around = heading.around - turn(index)
        if (abs(around) > MAX_SLANT) return null
        val away = planeFocal(index)
        val aside: Double
        val above: Double
        if (planes[index].hold == Hold.VIEW) {
            val c = cos(viewPitch)
            val s = sin(viewPitch)
            val ahead = cos(around) * c + heading.rise * s
            if (ahead < MIN_FORWARD) return null
            aside = sin(around) / ahead
            above = (heading.rise * c - cos(around) * s) / ahead
        } else {
            val eye = from?.against(turn(index), planes[index].near)
            val ahead = 1 + (eye?.z ?: 0.0)
            aside = ahead * tan(around) + (eye?.x ?: 0.0)
            above = ahead * heading.rise / cos(around) + (eye?.y ?: 0.0)
        }
        return (aheadX(index) + aside * away).toFloat() to (aheadY(index) - above * away).toFloat()
    }

    /** Whether plane [index] is seen in direction [heading], give or take [margin] canvas pixels. */
    fun covers(index: Int, heading: Heading, margin: Int = 0): Boolean {
        val (x, y) = pointAt(index, heading) ?: return false
        val rect = rects[index]
        return x >= rect.left - margin && x < rect.right + margin && y >= rect.top - margin && y < rect.bottom + margin
    }

    /** Half the angle plane [index] spans. */
    fun halfWidth(index: Int): Double = planes[index].let { atan(it.size.width * it.scale / 2 / focal) }

    fun halfHeight(index: Int): Double = planes[index].let { atan(it.size.height * it.scale / 2 / focal) }

    /** The plane at ([x], [y]) of the canvas that the cursor may be on, or -1. */
    fun screenAt(x: Float, y: Float): Int =
        planes.indices.firstOrNull { planes[it].reachable && rects[it].contains(x, y) } ?: -1

    /** The plane nearest to ([x], [y]) that the cursor may be on. */
    fun nearest(x: Float, y: Float): Int {
        val open = planes.indices.filter { planes[it].reachable }
        if (open.isEmpty()) return 0
        return open.minBy {
            val r = rects[it]
            hypot(maxOf(r.left - x, 0f, x - r.right), maxOf(r.top - y, 0f, y - r.bottom))
        }
    }

    /**
     * The cursor leaves plane [from] in the direction it was pushed and arrives on the next
     * plane that lies there in space, however far apart the two are on the canvas; where there
     * is none it stays at the edge.
     */
    fun transport(from: Int, x: Float, y: Float): Pair<Float, Float> {
        val here = rects[from]
        if (here.contains(x, y)) return x to y
        val edgeX = x.coerceIn(here.left.toFloat(), here.right - 1f)
        val edgeY = y.coerceIn(here.top.toFloat(), here.bottom - 1f)
        // How far it went beyond the edge, and which way (up positive, as in space).
        val pushX = (x - edgeX).toDouble()
        val pushY = (edgeY - y).toDouble()
        val sideways = abs(pushX) >= abs(pushY)

        val startYaw = relativeYaw(from) + offsetAngle(from, (edgeX - here.centerX).toDouble())
        val startPitch = relativePitch(from) - offsetAngle(from, (edgeY - here.centerY).toDouble())
        var best = -1
        var bestCost = Double.MAX_VALUE
        for (index in planes.indices) {
            if (index == from || !planes[index].reachable) continue
            val left = relativeYaw(index) - halfWidth(index)
            val right = relativeYaw(index) + halfWidth(index)
            val low = relativePitch(index) - halfHeight(index)
            val high = relativePitch(index) + halfHeight(index)
            // The nearest point of it, along the push and across it.
            val alongFar = when {
                sideways && pushX > 0 -> right - startYaw
                sideways -> startYaw - left
                pushY > 0 -> high - startPitch
                else -> startPitch - low
            }
            val alongNear = when {
                sideways && pushX > 0 -> left - startYaw
                sideways -> startYaw - right
                pushY > 0 -> low - startPitch
                else -> startPitch - high
            }
            if (alongFar <= MIN_AHEAD || alongNear > MAX_JUMP) continue
            // Something that mostly lies beside the start is not "over there".
            val middle = if (sideways) abs(relativeYaw(index) - startYaw) else abs(relativePitch(index) - startPitch)
            if (alongNear < 0 && middle < MIN_AHEAD) continue
            val across = if (sideways) max(max(low - startPitch, startPitch - high), 0.0) else max(max(left - startYaw, startYaw - right), 0.0)
            if (across > MAX_ASIDE) continue
            // Nor is what stands beside it and only reaches further: that is met by going there.
            if (across > 0 && alongNear < -MIN_AHEAD) continue
            val cost = max(alongNear, 0.0) + across * 2.5 + if (alongNear < -0.05) 0.2 else 0.0
            if (cost < bestCost) {
                bestCost = cost
                best = index
            }
        }
        if (best < 0) return edgeX to edgeY
        val there = rects[best]
        val (inX, inY) = spotSeen(best, seen(from, edgeX, edgeY)) ?: (there.centerX.toFloat() to there.centerY.toFloat())
        // In at the side it is met from; where that lies further back than the pointer is already, from there on.
        val margin = 2f
        return when {
            sideways && pushX > 0 -> max(inX, there.left + min(pushX.toFloat(), margin)).coerceAtMost(there.right - 1f) to inY.coerceIn(there.top + 0f, there.bottom - 1f)
            sideways -> min(inX, there.right - 1f - min(-pushX.toFloat(), margin)).coerceAtLeast(there.left + 0f) to inY.coerceIn(there.top + 0f, there.bottom - 1f)
            pushY > 0 -> inX.coerceIn(there.left + 0f, there.right - 1f) to min(inY, there.bottom - 1f - min(pushY.toFloat(), margin)).coerceAtLeast(there.top + 0f)
            else -> inX.coerceIn(there.left + 0f, there.right - 1f) to max(inY, there.top + min(-pushY.toFloat(), margin)).coerceAtMost(there.bottom - 1f)
        }
    }

    /** The angle of a point [pixels] away from the middle of plane [index]. */
    private fun offsetAngle(index: Int, pixels: Double): Double = atan(pixels * planes[index].scale / focal)

    companion object {
        /** The most planes any layout has. */
        const val MAX_PLANES = 32

        private const val PER_ROW = 4
        private const val SPACING = 32
        private val MIN_AHEAD = Math.toRadians(0.5)
        private val MAX_JUMP = Math.toRadians(75.0)
        private val MAX_ASIDE = Math.toRadians(25.0)
        private val MAX_SLANT = Math.toRadians(80.0)
        private const val MIN_FORWARD = 0.17
    }
}

/**
 * A direction from the viewer: [around] radians to the right of straight ahead, and [rise], the
 * height over the distance along the ground.
 */
data class Heading(val around: Double, val rise: Double)

/**
 * The point between the eyes, metres to the right of the neck, above it and behind it as one looks
 * to the front; things hang [distance] metres away.
 */
class Viewpoint(val x: Double, val y: Double, val z: Double, val distance: Double) {
    /**
     * The same in the frame of a wall turned by [turn] radians, [near] times as far away, over that
     * distance and counted from where the eyes are when they look at it squarely.
     */
    fun against(turn: Double, near: Double): Viewpoint {
        val away = max(distance * near, PlaneShift.NEAREST)
        val back = (z * cos(turn) - x * sin(turn) + NeckModel.FORWARD) / away
        return Viewpoint((x * cos(turn) + z * sin(turn)) / away, (y - NeckModel.UP) / away, max(back, PlaneShift.NEAREST / away - 1), away)
    }
}

/** Where things go in the spatial desktop. */
object SpaceArranger {
    data class Place(val yaw: Double, val pitch: Double, val scale: Double)

    /** The angle [pixels] span when looked at squarely. */
    fun angle(pixels: Double, focal: Double): Double = 2 * atan(pixels / 2 / focal)

    /** Directions of things [widths] radians wide, in a row around the viewer, centred ahead. */
    fun row(widths: List<Double>, gap: Double): List<Double> {
        var at = -(widths.sum() + gap * (widths.size - 1).coerceAtLeast(0)) / 2
        return widths.map { width ->
            val centre = at + width / 2
            at += width + gap
            centre
        }
    }

    /**
     * All windows at once, small, in rows that fill [width] × [height] pixels of the view: the
     * arrangement that shows them largest.
     */
    fun overview(sizes: List<Size>, width: Double, height: Double, focal: Double): List<Place> {
        if (sizes.isEmpty()) return emptyList()
        val gap = height * 0.055
        var bestScale = 0.0
        var bestColumns = 1
        for (columns in 1..sizes.size) {
            val rows = ceil(sizes.size / columns.toDouble()).toInt()
            val cellWidth = (width - gap * (columns - 1)) / columns
            val cellHeight = (height - gap * (rows - 1)) / rows
            val scale = sizes.minOf { min(cellWidth / it.width, cellHeight / it.height) }
            if (scale > bestScale) {
                bestScale = scale
                bestColumns = columns
            }
        }
        val scale = min(bestScale, MAX_OVERVIEW_SCALE)
        val rows = sizes.indices.chunked(bestColumns)
        val rowHeights = rows.map { row -> row.maxOf { sizes[it].height } * scale }
        var top = (rowHeights.sum() + gap * (rows.size - 1)) / 2
        val places = arrayOfNulls<Place>(sizes.size)
        rows.forEachIndexed { r, row ->
            var left = -(row.sumOf { sizes[it].width * scale } + gap * (row.size - 1)) / 2
            for (index in row) {
                val w = sizes[index].width * scale
                places[index] = Place(atan((left + w / 2) / focal), atan((top - rowHeights[r] / 2) / focal), scale)
                left += w + gap
            }
            top -= rowHeights[r] + gap
        }
        return places.map { it!! }
    }

    /**
     * How far to turn so that something [half] radians to either side of [yaw] lies within
     * [viewHalf] of the middle: not at all when it does already.
     */
    fun turnToShow(yaw: Double, half: Double, viewHalf: Double): Double {
        if (half > viewHalf) return yaw
        val room = viewHalf - half
        return when {
            yaw > room -> yaw - room
            yaw < -room -> yaw + room
            else -> 0.0
        }
    }

    private const val MAX_OVERVIEW_SCALE = 0.62
}
