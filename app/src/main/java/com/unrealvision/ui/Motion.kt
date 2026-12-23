package com.unrealvision.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.view.Choreographer
import android.view.View
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Magnify
import com.unrealvision.core.motion.Spring
import kotlin.math.abs

/**
 * Steps everything that is on a spring, once a frame, and stands still when all of it rests. Main
 * thread only.
 */
object Motion : Choreographer.FrameCallback {
    interface Moving {
        /** Goes on for [dt] seconds; false once it rests. */
        fun step(dt: Double): Boolean
    }

    private val moving = ArrayList<Moving>()
    private var last = 0L
    private var running = false

    /** Animations are switched off in the system's settings: springs jump. */
    val still: Boolean get() = !ValueAnimator.areAnimatorsEnabled()

    fun start(what: Moving) {
        if (what !in moving) moving.add(what)
        if (running) return
        running = true
        last = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(nanos: Long) {
        // The first frame moves too, or every touch would be answered a frame late.
        val dt = if (last == 0L) FIRST else ((nanos - last) / 1e9).coerceIn(0.0, LONGEST)
        last = nanos
        var i = moving.size
        while (--i >= 0) if (!moving[i].step(dt)) moving.removeAt(i)
        if (moving.isEmpty()) running = false else Choreographer.getInstance().postFrameCallback(this)
    }

    private const val FIRST = 1 / 120.0
    private const val LONGEST = 0.05
}

/**
 * A view's size on a spring: grown a little under the pointer, squeezed under a press, swinging
 * back when let go. While it changes fast it stretches one way and thins the other, as something
 * soft would.
 */
class Squish(private val view: View, private val hover: Double, private val press: Double) : Motion.Moving {
    private val scale = Spring(1.0)
    private var target = 1.0
    private var feel = Feel.RELEASE

    /** Multiplied in, for something that is also moved by its neighbours. */
    var share = 1.0
        set(value) {
            if (field == value) return
            field = value
            apply()
        }

    fun aim(state: State) {
        target = when (state) {
            State.REST -> 1.0
            State.HOVER -> hover
            State.PRESS -> press
        }
        feel = when (state) {
            State.REST -> Feel.RELEASE
            State.HOVER -> Feel.HOVER
            State.PRESS -> Feel.PRESS
        }
        if (Motion.still || !view.isAttachedToWindow) {
            scale.snap(target)
            apply()
        } else {
            Motion.start(this)
        }
    }

    override fun step(dt: Double): Boolean {
        scale.step(target, dt, feel.response, feel.damping)
        val rests = scale.rests(target, NEAR) || !view.isAttachedToWindow
        if (rests) scale.snap(target)
        apply()
        return !rests
    }

    private fun apply() {
        val soft = (scale.velocity * SOFT).coerceIn(-SOFTEST, SOFTEST)
        view.scaleX = (scale.value * share * (1 + soft)).toFloat()
        view.scaleY = (scale.value * share * (1 - soft)).toFloat()
    }

    /** Follows the view's own pressed and hovered states. */
    fun follow() {
        fun cue(state: State): Animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 0
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: Animator) = aim(state)
            })
        }
        view.stateListAnimator = StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), cue(State.PRESS))
            addState(intArrayOf(android.R.attr.state_hovered), cue(State.HOVER))
            addState(intArrayOf(), cue(State.REST))
        }
    }

    enum class State { REST, HOVER, PRESS }

    private companion object {
        const val NEAR = 0.0005
        const val SOFT = 0.012
        const val SOFTEST = 0.03
    }
}

/** The apps of a dock swelling under the pointer and making room for each other. */
class DockWave(private val cell: () -> Double) : Motion.Moving {
    private class Item(val view: View, val squish: Squish) {
        val scale = Spring(1.0)
        val shift = Spring(0.0)
    }

    private val items = ArrayList<Item>()
    private var scales = DoubleArray(0)
    private var shifts = DoubleArray(0)
    private var pointer = Double.NaN

    /** The apps are [views] now, from the first; those that were there before go on as they were. */
    fun arrange(views: List<View>) {
        val before = ArrayList(items)
        items.clear()
        for (view in views) items += before.firstOrNull { it.view === view } ?: made(view)
        if (scales.size < items.size) {
            scales = DoubleArray(items.size + 8)
            shifts = DoubleArray(items.size + 8)
        }
        if (items.isNotEmpty()) Motion.start(this)
    }

    private fun made(view: View): Item {
        view.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
            // They stand on the bar and grow upwards.
            v.pivotX = (r - l) / 2f
            v.pivotY = (b - t) * 0.92f
        }
        return Item(view, Squish(view, 1.0, 0.86).also { it.follow() })
    }

    /** The pointer is [x] pixels from the first one's left edge; NaN: not over the dock. */
    fun pointer(x: Double) {
        if (x == pointer || x.isNaN() && pointer.isNaN()) return
        pointer = x
        if (items.isNotEmpty()) Motion.start(this)
    }

    override fun step(dt: Double): Boolean {
        val jump = Motion.still
        Magnify.row(items.size, cell(), pointer, GAIN, REACH, scales, shifts)
        // Coming in and going out are waves of their own; under a moving pointer it keeps up.
        val feel = if (pointer.isNaN()) Feel.RELEASE else Feel.HOVER
        var moving = false
        for (i in items.indices) {
            val item = items[i]
            if (jump) {
                item.scale.snap(scales[i])
                item.shift.snap(shifts[i])
            } else {
                item.scale.step(scales[i], dt, feel.response * 0.7, feel.damping)
                item.shift.step(shifts[i], dt, feel.response * 0.7, feel.damping)
                if (!item.scale.rests(scales[i], 0.0005) || abs(item.shift.value - shifts[i]) > 0.05) moving = true
            }
            item.squish.share = item.scale.value
            item.view.translationX = item.shift.value.toFloat()
        }
        return moving
    }

    private companion object {
        const val GAIN = 0.30
        const val REACH = 1.7
    }
}

/**
 * Something that appears comes into focus: its contents are blurred the more, the less of it is
 * there. The few steps of blur are made once. The glass itself stays as it is.
 */
class Focusing {
    private val steps = arrayOfNulls<Any>(STEPS)
    private var shown: View? = null
    private var step = 0

    fun show(view: View?, alpha: Float) {
        if (android.os.Build.VERSION.SDK_INT < 31 || view !is android.view.ViewGroup) return
        val next = if (alpha <= 0f || Motion.still) 0 else ((1f - alpha) * STEPS).toInt().coerceIn(0, STEPS)
        if (view === shown && next == step) return
        shown = view
        step = next
        val effect = if (next == 0) null else steps[next - 1] ?: android.graphics.RenderEffect.createBlurEffect(
            MOST * next / STEPS, MOST * next / STEPS, android.graphics.Shader.TileMode.DECAL,
        ).also { steps[next - 1] = it }
        for (i in 0 until view.childCount) view.getChildAt(i).setRenderEffect(effect as android.graphics.RenderEffect?)
    }

    private companion object {
        const val STEPS = 12
        const val MOST = 22f
    }
}
