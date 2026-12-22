package com.unrealvision.core.layout

import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * One thing standing in the spatial desktop: a window, the dock, the home view.
 *
 * [yaw] and [pitch] are the direction of its centre in radians, right and up positive. A plane
 * that is [attached] keeps its direction before the viewer however the space is turned; the
 * others belong to the space. [scale] enlarges it as seen, without giving it more pixels.
 */
data class SpacePlane(
    /** Stays the same for the same thing from one layout to the next. */
    val key: Int,
    val size: Size,
    val yaw: Double,
    val pitch: Double,
    val scale: Double = 1.0,
    val attached: Boolean = false,
    /** The cursor may go there. */
    val reachable: Boolean = true,
    /** How solid it is drawn: 0 not at all. */
    val alpha: Float = 1f,
)

/**
 * The spatial desktop at one moment: every window on a plane of its own that faces the viewer,
 * and the shell's planes among them. [frontYaw] is where the space is turned to, i.e. which of
 * its directions lies straight ahead of a head at rest.
 */
class SpaceLayout(
    val planes: List<SpacePlane>,
    /** Distance of the planes in pixels: the focal length of the glasses. */
    val focal: Double,
    view: Size,
    val frontYaw: Double,
) : PlaneLayout {
    override val count: Int get() = planes.size

    /** How far the attached planes have followed the head from the front. */
    var shellYaw = 0.0

    private val rects: List<IRect>
    override val canvas: Size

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

    override fun rect(index: Int): IRect = rects[index]

    fun indexOf(key: Int): Int = planes.indexOfFirst { it.key == key }

    /** Direction of plane [index]'s centre against the front. */
    fun relativeYaw(index: Int): Double = planes[index].let { if (it.attached) it.yaw + shellYaw else it.yaw - frontYaw }

    fun relativePitch(index: Int): Double = planes[index].pitch

    // Where the canvas lies straight ahead of plane [index]'s own direction, and how far away.
    private fun planeFocal(index: Int): Double = focal / planes[index].scale
    private fun turn(index: Int): Double = planes[index].let { if (it.attached) shellYaw else it.yaw - frontYaw }
    private fun aheadX(index: Int): Double = planes[index].let { plane ->
        val rect = rects[index]
        (rect.left + rect.right) / 2.0 - if (plane.attached) tan(plane.yaw) * planeFocal(index) else 0.0
    }
    private fun aheadY(index: Int): Double =
        rects[index].let { (it.top + it.bottom) / 2.0 } + tan(planes[index].pitch) * planeFocal(index)

    /** The direction in which the point ([x], [y]) of the canvas is seen when it lies on plane [index]. */
    fun heading(index: Int, x: Float, y: Float): Heading {
        val away = planeFocal(index)
        val aside = (x - aheadX(index)) / away
        val above = (aheadY(index) - y) / away
        return Heading(turn(index) + atan(aside), above / hypot(1.0, aside))
    }

    /** The point of plane [index] (or of the wall it lies on) seen in direction [heading]; null behind it. */
    fun pointAt(index: Int, heading: Heading): Pair<Float, Float>? {
        val around = heading.around - turn(index)
        if (abs(around) > MAX_SLANT) return null
        val away = planeFocal(index)
        val aside = tan(around)
        val above = heading.rise * hypot(1.0, aside)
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

    override fun screenAt(x: Float, y: Float): Int =
        planes.indices.firstOrNull { planes[it].reachable && rects[it].contains(x, y) } ?: -1

    override fun nearest(x: Float, y: Float): Int {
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
    override fun transport(from: Int, x: Float, y: Float): Pair<Float, Float> {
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
            val cost = max(alongNear, 0.0) + across * 2.5 + if (alongNear < -0.05) 0.2 else 0.0
            if (cost < bestCost) {
                bestCost = cost
                best = index
            }
        }
        if (best < 0) return edgeX to edgeY
        val there = rects[best]
        val (inX, inY) = pointAt(best, heading(from, edgeX, edgeY)) ?: (there.centerX.toFloat() to there.centerY.toFloat())
        val margin = 2f
        return when {
            sideways && pushX > 0 -> (there.left + min(pushX.toFloat(), margin)) to inY.coerceIn(there.top + 0f, there.bottom - 1f)
            sideways -> (there.right - 1f - min(-pushX.toFloat(), margin)) to inY.coerceIn(there.top + 0f, there.bottom - 1f)
            pushY > 0 -> inX.coerceIn(there.left + 0f, there.right - 1f) to (there.bottom - 1f - min(pushY.toFloat(), margin))
            else -> inX.coerceIn(there.left + 0f, there.right - 1f) to (there.top + min(-pushY.toFloat(), margin))
        }
    }

    /** The angle of a point [pixels] away from the middle of plane [index]. */
    private fun offsetAngle(index: Int, pixels: Double): Double = atan(pixels * planes[index].scale / focal)

    private companion object {
        const val PER_ROW = 4
        const val SPACING = 32
        val MIN_AHEAD = Math.toRadians(0.5)
        val MAX_JUMP = Math.toRadians(75.0)
        val MAX_ASIDE = Math.toRadians(25.0)
        val MAX_SLANT = Math.toRadians(80.0)
    }
}

/**
 * A direction from the viewer: [around] radians to the right of straight ahead, and [rise], the
 * height over the distance along the ground.
 */
data class Heading(val around: Double, val rise: Double)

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

/** A value on a critically damped spring: quick to start, soft to land, never beyond its target. */
class Spring(var value: Double) {
    private var velocity = 0.0

    /** Moves for [dt] seconds towards [target]; [response] is about how long the way takes. */
    fun step(target: Double, dt: Double, response: Double): Double {
        val stiffness = 2 * Math.PI / response
        val offset = value - target
        val pull = (velocity + stiffness * offset) * dt
        val decay = exp(-stiffness * dt)
        velocity = (velocity - stiffness * pull) * decay
        value = target + (offset + pull) * decay
        return value
    }

    fun snap(target: Double) {
        value = target
        velocity = 0.0
    }
}
