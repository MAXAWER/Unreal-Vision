package com.unrealvision.core.layout

import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.alignDown
import com.unrealvision.core.clamp

enum class Eye { LEFT, RIGHT }

enum class Anchor(val horizontal: Float, val vertical: Float) {
    TOP_LEFT(0f, 0f), TOP_CENTER(0.5f, 0f), TOP_RIGHT(1f, 0f),
    CENTER_LEFT(0f, 0.5f), CENTER(0.5f, 0.5f), CENTER_RIGHT(1f, 0.5f),
    BOTTOM_LEFT(0f, 1f), BOTTOM_CENTER(0.5f, 1f), BOTTOM_RIGHT(1f, 1f),
}

/**
 * Where things go on the glasses. All rectangles are in physical display pixels.
 *
 * Terms: the *viewport* is the part of the frame one picture is drawn into (the whole frame in 2D,
 * one half in side-by-side); the *workspace* is the viewport shrunk and shifted by the user's
 * "screen size" and "screen position" settings; windows are placed inside the workspace.
 */
object SceneLayout {
    /** Smallest window edge, so a window can always be grabbed again. */
    const val MIN_WINDOW_EDGE = 240

    /**
     * A frame at least three times wider than tall is a side-by-side stereo frame (3840x1080);
     * an ultrawide monitor (2560x1080, 3440x1440) is not.
     */
    fun isSideBySide(display: Size): Boolean = display.height > 0 && display.width >= display.height * 3

    fun fullViewport(display: Size): IRect = IRect(0, 0, display.width, display.height)

    /** The half of a side-by-side frame seen by [eye]. */
    fun eyeViewport(display: Size, eye: Eye): IRect {
        val half = display.width / 2
        return if (eye == Eye.LEFT) IRect(0, 0, half, display.height) else IRect(half, 0, half * 2, display.height)
    }

    /**
     * Shrinks [viewport] to [scalePercent] (25..100) of its size, keeping the aspect ratio, and
     * shifts it. Offsets are -100..100: the share of the freed margin to move by, so the workspace
     * can reach but never leave the viewport edges.
     */
    fun workspace(viewport: IRect, scalePercent: Int, offsetXPercent: Int = 0, offsetYPercent: Int = 0): IRect {
        val scale = scalePercent.clamp(25, 100)
        val width = (viewport.width * scale / 100).alignDown(2)
        val height = (viewport.height * scale / 100).alignDown(2)
        val freeX = viewport.width - width
        val freeY = viewport.height - height
        val left = viewport.left + freeX / 2 + freeX * offsetXPercent.clamp(-100, 100) / 200
        val top = viewport.top + freeY / 2 + freeY * offsetYPercent.clamp(-100, 100) / 200
        return IRect.ofSize(left, top, width, height)
    }

    /** The largest rectangle of aspect [contentWidth]:[contentHeight] centred inside [container]. */
    fun fitAspect(container: IRect, contentWidth: Int, contentHeight: Int): IRect {
        if (contentWidth <= 0 || contentHeight <= 0 || container.isEmpty) return container
        var width = container.width
        var height = (width.toLong() * contentHeight / contentWidth).toInt()
        if (height > container.height) {
            height = container.height
            width = (height.toLong() * contentWidth / contentHeight).toInt()
        }
        val left = container.left + (container.width - width) / 2
        val top = container.top + (container.height - height) / 2
        return IRect.ofSize(left, top, width, height)
    }

    /**
     * Splits [workspace] into a left and a right pane with [gap] pixels between them. The left
     * pane gets [ratioPercent] (20..80) of the usable width.
     */
    fun split(workspace: IRect, ratioPercent: Int, gap: Int): Pair<IRect, IRect> {
        val usable = workspace.width - gap
        val leftWidth = (usable * ratioPercent.clamp(20, 80) / 100).alignDown(2)
        val left = IRect.ofSize(workspace.left, workspace.top, leftWidth, workspace.height)
        val rightLeft = workspace.left + leftWidth + gap
        val right = IRect(rightLeft, workspace.top, workspace.right, workspace.bottom)
        return left to right
    }

    /** The split ratio that puts the divider at horizontal position [x] of [workspace]. */
    fun splitRatioAt(workspace: IRect, x: Int): Int {
        if (workspace.width <= 0) return 50
        return ((x - workspace.left) * 100 / workspace.width).clamp(20, 80)
    }

    /**
     * A [width] x [height] window pinned to [anchor] of [viewport], [margin] pixels from the edges.
     * A window larger than the available area is shrunk to fit, keeping its aspect ratio.
     */
    fun anchored(viewport: IRect, width: Int, height: Int, anchor: Anchor, margin: Int): IRect {
        val area = viewport.inset(margin)
        var w = width
        var h = height
        if (w > area.width || h > area.height) {
            val fitted = fitAspect(area, width, height)
            w = fitted.width
            h = fitted.height
        }
        val left = area.left + ((area.width - w) * anchor.horizontal).toInt()
        val top = area.top + ((area.height - h) * anchor.vertical).toInt()
        return IRect.ofSize(left, top, w, h)
    }

    /** Position for the [index]-th new floating window: centred, each next one stepped down-right. */
    fun cascade(workspace: IRect, index: Int, width: Int, height: Int, step: Int = 48): IRect {
        val w = width.clamp(MIN_WINDOW_EDGE, maxOf(MIN_WINDOW_EDGE, workspace.width))
        val h = height.clamp(MIN_WINDOW_EDGE, maxOf(MIN_WINDOW_EDGE, workspace.height))
        val freeX = maxOf(0, workspace.width - w)
        val freeY = maxOf(0, workspace.height - h)
        val slots = maxOf(1, minOf(freeX, freeY) / (2 * step) + 1)
        val shift = (index % slots) * step
        val left = workspace.left + minOf(freeX, freeX / 2 + shift)
        val top = workspace.top + minOf(freeY, freeY / 2 + shift)
        return IRect.ofSize(left, top, w, h)
    }

    /** Moves [rect] by ([dx], [dy]) while keeping at least [keepVisible] pixels of it inside [bounds]. */
    fun move(rect: IRect, dx: Int, dy: Int, bounds: IRect, keepVisible: Int = 96): IRect {
        val left = (rect.left + dx).clamp(bounds.left - rect.width + keepVisible, bounds.right - keepVisible)
        val top = (rect.top + dy).clamp(bounds.top, bounds.bottom - keepVisible)
        return IRect.ofSize(left, top, rect.width, rect.height)
    }

    /** Resizes [rect] from its bottom-right corner, within [bounds] and above the minimum size. */
    fun resize(rect: IRect, dx: Int, dy: Int, bounds: IRect): IRect {
        val maxWidth = maxOf(MIN_WINDOW_EDGE, bounds.right - rect.left)
        val maxHeight = maxOf(MIN_WINDOW_EDGE, bounds.bottom - rect.top)
        val width = (rect.width + dx).clamp(MIN_WINDOW_EDGE, maxWidth).alignDown(2)
        val height = (rect.height + dy).clamp(MIN_WINDOW_EDGE, maxHeight).alignDown(2)
        return IRect.ofSize(rect.left, rect.top, width, height)
    }

    /**
     * Maps a point given in a view of [viewWidth] x [viewHeight] to the pixel grid of the content
     * of [contentWidth] x [contentHeight] it shows, clamped to the content.
     */
    fun toContentX(x: Float, viewWidth: Int, contentWidth: Int): Float =
        if (viewWidth <= 0) 0f else (x * contentWidth / viewWidth).coerceIn(0f, (contentWidth - 1).toFloat())

    fun toContentY(y: Float, viewHeight: Int, contentHeight: Int): Float =
        if (viewHeight <= 0) 0f else (y * contentHeight / viewHeight).coerceIn(0f, (contentHeight - 1).toFloat())
}
