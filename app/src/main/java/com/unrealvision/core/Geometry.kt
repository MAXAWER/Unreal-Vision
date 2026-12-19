package com.unrealvision.core

/** Plain integer size. Kept free of android.* so the core can be unit tested on the JVM. */
data class Size(val width: Int, val height: Int) {
    val area: Long get() = width.toLong() * height.toLong()
    val isPortrait: Boolean get() = height > width

    override fun toString(): String = "${width}x$height"
}

/** Plain integer rectangle; right and bottom are exclusive. */
data class IRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom

    fun offset(dx: Int, dy: Int): IRect = IRect(left + dx, top + dy, right + dx, bottom + dy)

    fun inset(d: Int): IRect = IRect(left + d, top + d, right - d, bottom - d)

    fun size(): Size = Size(width, height)

    companion object {
        fun ofSize(left: Int, top: Int, width: Int, height: Int): IRect =
            IRect(left, top, left + width, top + height)
    }
}

internal fun Int.alignDown(step: Int): Int = this - (this % step)

internal fun Float.clamp(min: Float, max: Float): Float = if (this < min) min else if (this > max) max else this

internal fun Int.clamp(min: Int, max: Int): Int = if (this < min) min else if (this > max) max else this
