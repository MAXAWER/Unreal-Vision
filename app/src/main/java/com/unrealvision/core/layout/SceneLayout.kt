package com.unrealvision.core.layout

import com.unrealvision.core.Size

/** What the size of the glasses' display says, and how points of a window map onto its picture. */
object SceneLayout {
    /**
     * A frame at least three times wider than tall is a side-by-side stereo frame (3840x1080);
     * an ultrawide monitor (2560x1080, 3440x1440) is not.
     */
    fun isSideBySide(display: Size): Boolean = display.height > 0 && display.width >= display.height * 3

    /**
     * Maps a point given in a view of [viewWidth] x [viewHeight] to the pixel grid of the content
     * of [contentWidth] x [contentHeight] it shows, clamped to the content.
     */
    fun toContentX(x: Float, viewWidth: Int, contentWidth: Int): Float =
        if (viewWidth <= 0) 0f else (x * contentWidth / viewWidth).coerceIn(0f, (contentWidth - 1).toFloat())

    fun toContentY(y: Float, viewHeight: Int, contentHeight: Int): Float =
        if (viewHeight <= 0) 0f else (y * contentHeight / viewHeight).coerceIn(0f, (contentHeight - 1).toFloat())
}
