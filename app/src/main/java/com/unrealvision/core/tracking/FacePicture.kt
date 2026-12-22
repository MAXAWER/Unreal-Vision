package com.unrealvision.core.tracking

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** One camera picture as YUV_420_888 planes, and how it has to be turned to stand upright. */
class YuvPicture {
    lateinit var y: ByteBuffer
    lateinit var u: ByteBuffer
    lateinit var v: ByteBuffer
    var yStride = 0
    var uvStride = 0
    var uvStep = 1
    var rawWidth = 0
    var rawHeight = 0

    /** Quarter turns clockwise from the sensor's picture to the upright one. */
    var turns = 0

    val width: Int get() = if (turns and 1 == 0) rawWidth else rawHeight
    val height: Int get() = if (turns and 1 == 0) rawHeight else rawWidth
}

/** A square part of the upright picture: its middle and side in pixels, tilted by [angle] clockwise. */
class FaceRegion(var x: Double = 0.0, var y: Double = 0.0, var size: Double = 0.0, var angle: Double = 0.0)

/**
 * The arithmetic around MediaPipe's two face networks (BlazeFace short range, 128×128, and the
 * face landmark model, 256×256): cutting their inputs out of a camera picture and reading their
 * outputs. Everything the networks themselves do not need lives here, so that it can be tested.
 */
object FacePicture {
    const val DETECTOR_SIDE = 128
    const val LANDMARK_SIDE = 256
    const val ANCHORS = 896
    const val DETECTOR_VALUES = 16

    /** Landmarks the second network gives, three numbers each. */
    const val LANDMARKS = 478
    private const val DETECTOR_CONFIDENCE = 0.5
    private const val MARGIN = 1.5

    fun floats(side: Int): FloatBuffer =
        ByteBuffer.allocateDirect(side * side * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    /**
     * Fills [out] with [region] of [picture], [side]×[side] pixels, red, green and blue between
     * [low] and [high]. Shrinking averages over the pixels it leaves out: the detector finds a face
     * behind dark glasses far less often without that, or without colours.
     */
    fun cut(picture: YuvPicture, region: FaceRegion, side: Int, low: Float, high: Float, out: FloatBuffer) {
        out.rewind()
        val step = region.size / side
        val c = cos(region.angle) * step
        val s = sin(region.angle) * step
        val fine = step.roundToInt().coerceIn(1, 6)
        val scale = (high - low) / 255f
        val rgb = FloatArray(3)
        for (row in 0 until side) for (column in 0 until side) {
            var red = 0f
            var green = 0f
            var blue = 0f
            for (i in 0 until fine) for (j in 0 until fine) {
                val dx = column + (j + 0.5) / fine - side / 2.0
                val dy = row + (i + 0.5) / fine - side / 2.0
                read(picture, region.x + c * dx - s * dy, region.y + s * dx + c * dy, fine == 1, rgb)
                red += rgb[0]
                green += rgb[1]
                blue += rgb[2]
            }
            val n = (fine * fine).toFloat()
            out.put(low + red / n * scale)
            out.put(low + green / n * scale)
            out.put(low + blue / n * scale)
        }
        out.rewind()
    }

    /** The colour at a place of the upright picture (pixels, their middles at .5); black outside. */
    private fun read(p: YuvPicture, x: Double, y: Double, smooth: Boolean, rgb: FloatArray) {
        // To the sensor's picture.
        val sx: Double
        val sy: Double
        when (p.turns and 3) {
            0 -> { sx = x; sy = y }
            1 -> { sx = y; sy = p.rawHeight - x }
            2 -> { sx = p.rawWidth - x; sy = p.rawHeight - y }
            else -> { sx = p.rawWidth - y; sy = x }
        }
        if (sx < 0 || sy < 0 || sx >= p.rawWidth || sy >= p.rawHeight) {
            rgb[0] = 0f; rgb[1] = 0f; rgb[2] = 0f
            return
        }
        val light: Float
        if (smooth) {
            val fx = (sx - 0.5).coerceIn(0.0, p.rawWidth - 1.0)
            val fy = (sy - 0.5).coerceIn(0.0, p.rawHeight - 1.0)
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = min(x0 + 1, p.rawWidth - 1)
            val y1 = min(y0 + 1, p.rawHeight - 1)
            val ax = (fx - x0).toFloat()
            val ay = (fy - y0).toFloat()
            val top = luma(p, x0, y0) * (1 - ax) + luma(p, x1, y0) * ax
            val bottom = luma(p, x0, y1) * (1 - ax) + luma(p, x1, y1) * ax
            light = top * (1 - ay) + bottom * ay
        } else {
            light = luma(p, sx.toInt(), sy.toInt()).toFloat()
        }
        val at = (sy.toInt() shr 1) * p.uvStride + (sx.toInt() shr 1) * p.uvStep
        val cb = (p.u.get(min(at, p.u.limit() - 1)).toInt() and 0xFF) - 128f
        val cr = (p.v.get(min(at, p.v.limit() - 1)).toInt() and 0xFF) - 128f
        rgb[0] = (light + 1.402f * cr).coerceIn(0f, 255f)
        rgb[1] = (light - 0.344136f * cb - 0.714136f * cr).coerceIn(0f, 255f)
        rgb[2] = (light + 1.772f * cb).coerceIn(0f, 255f)
    }

    private fun luma(p: YuvPicture, x: Int, y: Int): Int = p.y.get(y * p.yStride + x).toInt() and 0xFF

    /** Where to look for a face when none is followed: everything, then the middle, by turns. */
    fun searchRegion(picture: YuvPicture, attempt: Int, out: FaceRegion): FaceRegion {
        out.x = picture.width / 2.0
        out.y = picture.height / 2.0
        out.size = (if (attempt and 1 == 0) max(picture.width, picture.height) else min(picture.width, picture.height)).toDouble()
        out.angle = 0.0
        return out
    }

    /**
     * Reads the detector: [boxes] (896×16) and [scores] (896) for the part [searched]. Writes the
     * region of the best face into [out]; false when there is none.
     */
    fun detected(boxes: FloatBuffer, scores: FloatBuffer, searched: FaceRegion, out: FaceRegion): Boolean {
        var best = -1
        var bestScore = Float.NEGATIVE_INFINITY
        for (i in 0 until ANCHORS) if (scores.get(i) > bestScore) {
            bestScore = scores.get(i)
            best = i
        }
        if (best < 0 || certainty(bestScore) < DETECTOR_CONFIDENCE) return false
        fun value(i: Int, k: Int) = boxes.get(i * DETECTOR_VALUES + k) / DETECTOR_SIDE.toDouble()
        val bx = value(best, 0) + anchorX(best)
        val by = value(best, 1) + anchorY(best)
        val near = value(best, 2) * 0.3
        // The boxes that agree with the best one, averaged by how sure they are.
        val sum = DoubleArray(8)
        var total = 0.0
        for (i in 0 until ANCHORS) {
            val w = certainty(scores.get(i))
            if (w < DETECTOR_CONFIDENCE) continue
            val ax = anchorX(i)
            val ay = anchorY(i)
            if (abs(value(i, 0) + ax - bx) > near || abs(value(i, 1) + ay - by) > near) continue
            total += w
            sum[0] += w * (value(i, 0) + ax)
            sum[1] += w * (value(i, 1) + ay)
            sum[2] += w * value(i, 2)
            sum[3] += w * value(i, 3)
            // The two eyes give the tilt.
            sum[4] += w * (value(i, 4) + ax)
            sum[5] += w * (value(i, 5) + ay)
            sum[6] += w * (value(i, 6) + ax)
            sum[7] += w * (value(i, 7) + ay)
        }
        for (i in 0 until 8) sum[i] /= total
        out.x = searched.x + (sum[0] - 0.5) * searched.size
        out.y = searched.y + (sum[1] - 0.5) * searched.size
        out.size = max(sum[2], sum[3]) * searched.size * MARGIN
        out.angle = atan2(sum[7] - sum[5], sum[6] - sum[4])
        return true
    }

    /**
     * Reads the landmark network: [values] (478×3, in pixels of its input) for the part [region].
     * Writes x and y of every landmark, in pixels of the upright picture, into [points] and where to
     * look in the next picture into [region].
     */
    fun landmarks(values: FloatBuffer, region: FaceRegion, points: DoubleArray) {
        val c = cos(region.angle) * region.size
        val s = sin(region.angle) * region.size
        for (i in 0 until LANDMARKS) {
            val u = values.get(i * 3) / LANDMARK_SIDE - 0.5
            val v = values.get(i * 3 + 1) / LANDMARK_SIDE - 0.5
            points[i * 2] = region.x + c * u - s * v
            points[i * 2 + 1] = region.y + s * u + c * v
        }
        // Upright between the outer corners of the eyes, the box around it all with a margin.
        val angle = atan2(points[263 * 2 + 1] - points[33 * 2 + 1], points[263 * 2] - points[33 * 2])
        val ca = cos(angle)
        val sa = sin(angle)
        var left = Double.MAX_VALUE
        var right = -Double.MAX_VALUE
        var top = Double.MAX_VALUE
        var bottom = -Double.MAX_VALUE
        for (i in 0 until LANDMARKS) {
            val x = ca * points[i * 2] + sa * points[i * 2 + 1]
            val y = -sa * points[i * 2] + ca * points[i * 2 + 1]
            left = min(left, x)
            right = max(right, x)
            top = min(top, y)
            bottom = max(bottom, y)
        }
        val mx = (left + right) / 2
        val my = (top + bottom) / 2
        region.x = ca * mx - sa * my
        region.y = sa * mx + ca * my
        region.size = max(right - left, bottom - top) * MARGIN
        region.angle = angle
    }

    /**
     * The tangents [FaceSolver] wants, from landmarks in pixels. [focal], [cx], [cy]: the camera's
     * focal length and principal point in pixels of the upright picture.
     */
    fun tangents(points: DoubleArray, focal: Double, cx: Double, cy: Double, out: DoubleArray) {
        for (i in FaceModel.INDEX.indices) {
            val k = FaceModel.INDEX[i] * 2
            out[i * 2] = (points[k] - cx) / focal
            out[i * 2 + 1] = (cy - points[k + 1]) / focal
        }
    }

    private fun certainty(score: Float): Double = 1.0 / (1.0 + exp(-score.toDouble().coerceIn(-100.0, 100.0)))

    // Two boxes at each place of a 16×16 grid, then six at each of an 8×8 grid.
    private fun anchorX(i: Int): Double = if (i < 512) (i / 2 % 16 + 0.5) / 16 else ((i - 512) / 6 % 8 + 0.5) / 8

    private fun anchorY(i: Int): Double = if (i < 512) (i / 32 + 0.5) / 16 else ((i - 512) / 48 + 0.5) / 8
}
