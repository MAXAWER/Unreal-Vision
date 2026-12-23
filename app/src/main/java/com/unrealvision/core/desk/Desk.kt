package com.unrealvision.core.desk

import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.alignDown
import com.unrealvision.core.layout.Heading
import com.unrealvision.core.layout.Hold
import com.unrealvision.core.layout.SpaceArranger
import com.unrealvision.core.layout.SpaceLayout
import com.unrealvision.core.layout.SpacePlane
import com.unrealvision.core.layout.Viewpoint
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tan

/** Where one window stands on the desktop. What it shows is somebody else's business. */
open class DeskWindow(val key: Int) {
    /** Its frame on the canvas, title bar or handle included. */
    var bounds = IRect(0, 0, 0, 0)

    /** The plane it is drawn on, an index into the layout; -1 while it is nowhere to be seen. */
    var slot = -1

    /** The size of its picture while it is free or loose, pixels. */
    var width = 0
    var height = 0

    /** Where a free window stands: radians right of the desktop's zero and above eye level (null: at eye level). */
    var yaw = 0.0
    var pitch: Double? = null

    /** How much larger than its pixels a free window is seen. */
    var zoom = 1.0

    /** Id of the screen it is on; 0 for a window that stands on its own. */
    var screen = 0

    /** On a screen: the part it fills, or null while it lies loose at [loose] (in the screen's pixels, title bar included). */
    var zone: Zone? = null
    var loose: IRect? = null

    /** Put away into the dock: its app rests, nothing of it is drawn. */
    var minimized = false

    /** It was taken off a screen and is in the pointer's hand; it keeps its title bar until it lands. */
    var lifted = false

    /**
     * It never leaves the view, wherever the head turns: [yaw] and [pitch] then count from where
     * the view points. Changed through [Desk.pin].
     */
    var pinned = false

    /** Where it stood before it was pinned: direction, height and size as seen. */
    var stood: Triple<Double, Double?, Double>? = null

    /** Its picture has a size of its own that windows only scale: a computer's screen. */
    var fixedPicture = false

    /** Its app is made for a phone held upright: it opens tall, and does not take a whole screen by itself. */
    var upright = false

    /** What it goes back to when it stops filling the view or its screen. */
    var before: Before? = null

    data class Before(val width: Int, val height: Int, val zoom: Double, val pitch: Double?, val zone: Zone?, val loose: IRect?)

    /** It has a title bar above its picture instead of a handle below it. */
    val titled: Boolean get() = screen != 0 || lifted

    /** Fills the view, or its whole screen. */
    val fills: Boolean get() = if (screen != 0) zone?.full == true else before != null && !pinned
}

/** The measures the desktop is laid out by, in pixels of one eye's picture unless said otherwise. */
data class DeskMetrics(
    /** One eye's picture. */
    val view: Size,
    /** How far away the pixels lie: the focal length of the glasses. */
    val focal: Double,
    /** The size the user chose for everything, 1 being pixel for pixel. */
    val seen: Double = 1.0,
    /** Angle left between things that stand side by side. */
    val gap: Double = Math.toRadians(2.0),
    /** The strip under a free window or a screen that it is held by. */
    val handle: Int = 46,
    /** The strip with a window's name while all are shown at once. */
    val label: Int = 100,
    /** The title bar of a window on a screen. */
    val title: Int = 56,
    /** Space between windows that share a screen. */
    val zoneGap: Int = 10,
    /** Around the shell's pieces. */
    val margin: Int = 20,
    /** How near to a screen's edge a window is let go to fill a part of it. */
    val snap: Float = 32f,
    /** The first size of a window. */
    val window: Size = Size(1392, 784),
) {
    /** The first size of a window for an app made to be held upright: like a large phone, not a banner. */
    val upright: Size
        get() {
            val height = minOf(window.height * 11 / 10, view.height * 4 / 5)
            return Size((height * 16 / 25).alignDown(2), height.alignDown(2))
        }
}

/** What the shell shows, and how large its pieces are. */
data class ShellState(
    val home: Boolean = true,
    val panel: Boolean = false,
    val overview: Boolean = false,
    val toast: Boolean = false,
    /** The message has a button, so the pointer can go there. */
    val toastActs: Boolean = false,
    /** The message hangs above the dock: at the top it would cover what the pointer is on. */
    val toastLow: Boolean = false,
    /** The dock steps back while something reaches down to its place, until the pointer looks for it. */
    val dockHidden: Boolean = false,
    val dockSize: Size = Size(720, 104),
    val panelSize: Size = Size(620, 700),
    val toastSize: Size = Size(600, 80),
)

/**
 * The desktop: screens and windows standing around the user, and the rules by which they are
 * opened, moved, divided and put away. Pure: it knows nothing of apps, displays or drawing.
 *
 * Screens and free windows are planes in space, next to the shell's own (Home, dock, panel). A
 * window on a screen has no plane of its own; it is a rectangle on its screen's.
 */
class Desk<W : DeskWindow> {
    var metrics = DeskMetrics(Size(1920, 1080), 2595.0)
        set(value) {
            val before = field
            field = value
            // Everything is seen larger or smaller now: things move apart with it, so that none overlap.
            if (before.seen > 0 && value.seen > 0 && before.seen != value.seen) spread(value.seen / before.seen)
            // What is pinned takes the same part of the view whatever that is.
            for (window in windows) if (window.pinned) fitPinned(window)
        }
    var shell = ShellState()

    /** All windows, minimised ones too, from the bottom to the top. */
    val windows = ArrayList<W>()
    var focused: W? = null
        private set

    /** The screens, in the order they were set up. */
    var screens: List<DeskScreen> = emptyList()
        private set

    /** Which direction of the desktop lies straight ahead. */
    var frontYaw = 0.0

    /** How far the shell's planes follow the head around the desktop. */
    var shellYaw = 0.0
        set(value) {
            field = value
            layout.shellYaw = value
        }

    /** Where the view points, radians right of the front and above eye level: pinned windows go with it. */
    var viewYaw = 0.0
        private set
    var viewPitch = 0.0
        private set

    /** Where the eyes are, see [SpaceLayout.viewpoint]. */
    private var viewpoint: Viewpoint? = null

    fun lookAt(yaw: Double, pitch: Double, from: Viewpoint? = null) {
        viewYaw = yaw
        viewPitch = pitch
        viewpoint = from
        layout.viewYaw = yaw
        layout.viewPitch = pitch
        layout.viewpoint = from
    }

    /** The planes as they stand; replaced by [layOut]. */
    var layout: SpaceLayout = SpaceLayout(emptyList(), 1.0, Size(1, 1), 0.0)
        private set

    init {
        layOut()
    }

    // ------------------------------------------------------------ measures

    /** How far away things lie once the chosen size is taken into account: angles are measured with this. */
    private val reach: Double get() = metrics.focal / metrics.seen

    /** The part of the view's height the dock takes, and how far up what is left is centred. */
    private val dockZone: Int get() = shell.dockSize.height + 2 * metrics.margin
    val lift: Double get() = atan(dockZone / 2.0 / metrics.focal)

    /** What of the view's height is left above the dock, counted from its middle, over the distance. */
    private val dockTop: Double get() = (metrics.view.height / 2.0 - metrics.margin - shell.dockSize.height) / metrics.focal

    /**
     * Something in the space reaches down to where the dock is, as larger windows do: what it is
     * held and closed by would lie behind the dock.
     */
    val dockInTheWay: Boolean
        get() {
            val half = atan(shell.dockSize.width / 2.0 / metrics.focal)
            return layout.planes.indices.any { index ->
                val plane = layout.planes[index]
                if (plane.hold != Hold.SPACE || !plane.reachable || plane.alpha <= 0f) return@any false
                if (abs(layout.relativeYaw(index) - shellYaw) > half + layout.halfWidth(index)) return@any false
                foot(index) < -dockTop - TOUCH
            }
        }

    /** How far up (down, being negative) the lower edge of plane [index] is, over the distance. */
    private fun foot(index: Int): Double = layout.rect(index).let { layout.heading(index, it.centerX.toFloat(), it.bottom.toFloat()).rise }

    /**
     * A pointer on plane [on] in direction [at] calls a hidden dock back, at the lower edge of the
     * view, or keeps the one that is there. On something that goes on far below that edge, as a
     * second row of screens does, nothing is called: there is work to do down there.
     */
    fun callsDock(on: Int, at: Heading): Boolean {
        val aside = at.around - shellYaw
        if (abs(aside) > 1) return false
        val edge = metrics.view.height / 2.0
        if (!shell.dockHidden) return at.rise / cos(aside) < -dockTop
        if (on in layout.planes.indices && layout.planes[on].hold == Hold.SPACE && foot(on) < -(edge + 2 * metrics.handle) / metrics.focal) return false
        return at.rise / cos(aside) < -(edge - metrics.margin) / metrics.focal
    }

    /** A standard screen: as large as the view leaves room for above the dock, 16:9. */
    val standardScreen: Size
        get() {
            val height = (metrics.view.height - dockZone - metrics.handle - metrics.margin).coerceAtLeast(DeskScreen.MIN_HEIGHT).alignDown(20)
            return Size((height * 16 / 9).alignDown(2), height)
        }

    // ------------------------------------------------------------ looking things up

    fun screen(id: Int): DeskScreen? = screens.firstOrNull { it.id == id }
    fun screenOf(window: DeskWindow): DeskScreen? = if (window.screen == 0) null else screen(window.screen)

    /** The windows on screen [id], from the bottom to the top. */
    fun on(id: Int): List<W> = windows.filter { it.screen == id && !it.minimized }

    /** All windows as they lie on each other, from the bottom to the top: pinned ones above the rest. */
    val stack: List<W> get() = if (windows.none { it.pinned }) windows else windows.sortedBy { it.pinned }

    /** The windows that are not put away, from left to right as they stand, pinned ones last. */
    val row: List<W>
        get() = windows.filter { !it.minimized }
            .sortedWith(compareBy({ it.pinned }, { screenOf(it)?.yaw ?: it.yaw }, { it.zone?.left ?: 0f }, { it.key }))

    /** The plane [window] is drawn on, or -1. */
    fun planeOf(window: DeskWindow): Int {
        if (window.minimized && !shell.overview) return -1
        val own = layout.indexOf(WINDOWS + window.key)
        return if (own >= 0) own else if (window.screen != 0) layout.indexOf(SCREENS + window.screen) else -1
    }

    fun planeOf(screen: DeskScreen): Int = layout.indexOf(SCREENS + screen.id)

    /** The screen that plane [index] is. */
    fun screenOnPlane(index: Int): DeskScreen? {
        val key = layout.planes.getOrNull(index)?.key ?: return null
        return screens.firstOrNull { SCREENS + it.id == key }
    }

    /** The picture of [screen] on the canvas, without its handle; empty while it is not shown. */
    fun screenRect(screen: DeskScreen): IRect {
        val index = planeOf(screen)
        if (index < 0) return IRect(0, 0, 0, 0)
        val rect = layout.rect(index)
        return IRect(rect.left, rect.top, rect.right, rect.bottom - metrics.handle)
    }

    /** The picture's part of [window]'s frame. */
    fun contentRect(window: DeskWindow): IRect {
        val b = window.bounds
        val top = b.top + if (window.titled) metrics.title else 0
        val bottom = b.bottom - if (shell.overview) metrics.label else if (!window.titled) metrics.handle else 0
        return IRect(b.left, top, b.right, bottom.coerceAtLeast(top + 1))
    }

    /** The size [window]'s picture should have where it stands. */
    fun contentSize(window: DeskWindow): Size {
        val frame = if (window.screen != 0) frameOnScreen(window) else null
        return if (frame != null) Size(frame.width, (frame.height - metrics.title).coerceAtLeast(2)) else Size(window.width, window.height)
    }

    /** The uppermost window at ([x], [y]) of the canvas. */
    fun windowAt(x: Float, y: Float): W? = stack.lastOrNull { it.slot >= 0 && it.bounds.contains(x, y) }

    /** A straight line from the viewer into the desktop. */
    fun interface Ray {
        /** Writes the point of the canvas where it meets the wall plane [index] lies on to [out]; false when it does not. */
        fun meets(index: Int, out: FloatArray): Boolean
    }

    private val met = FloatArray(2)

    /** What lies uppermost on [ray]: the plane the pointer belongs on when it points there, or -1 for nothing. */
    fun planeUnder(ray: Ray): Int {
        val planes = layout.planes
        fun open(index: Int) = index in planes.indices && planes[index].reachable && planes[index].alpha > 0f && ray.meets(index, met)
        for (key in SHELL_ORDER) {
            val index = layout.indexOf(key)
            if (open(index) && layout.rect(index).contains(met[0], met[1])) return index
        }
        for (window in stack.asReversed()) {
            if (open(window.slot) && window.bounds.contains(met[0], met[1])) return window.slot
        }
        for (screen in screens.asReversed()) {
            val index = planeOf(screen)
            if (open(index) && layout.rect(index).contains(met[0], met[1])) return index
        }
        return -1
    }

    /** What is seen uppermost in direction [heading], or -1. */
    fun planeUnder(heading: Heading): Int = planeUnder { index, out ->
        val point = layout.spotSeen(index, heading) ?: return@planeUnder false
        out[0] = point.first
        out[1] = point.second
        true
    }

    // ------------------------------------------------------------ laying out

    private fun outer(window: DeskWindow): Size {
        val frame = if (window.screen != 0) frameOnScreen(window)?.size() else null
        val size = frame ?: Size(window.width, window.height + if (window.titled) metrics.title else 0)
        return when {
            shell.overview -> Size(size.width, size.height + metrics.label)
            !window.titled -> Size(size.width, size.height + metrics.handle)
            else -> size
        }
    }

    private fun plan(): SpaceLayout {
        val m = metrics
        val s = shell
        val focal = m.focal
        val view = m.view
        val zone = dockZone
        val lift = lift
        val planes = ArrayList<SpacePlane>()
        planes += SpacePlane(
            HOME, Size(view.width, (view.height - zone).alignDown(2)), 0.0, lift, hold = Hold.SHELL,
            reachable = s.home, alpha = if (s.home) 1f else 0f,
        )
        val dockPitch = -atan((view.height / 2.0 - m.margin - s.dockSize.height / 2.0) / focal)
        planes += SpacePlane(
            DOCK, s.dockSize, 0.0, if (s.dockHidden) dockPitch - lift else dockPitch, hold = Hold.SHELL, near = NEAR_DOCK,
            reachable = !s.dockHidden, alpha = if (s.dockHidden) 0f else 1f,
        )
        planes += SpacePlane(
            PANEL, s.panelSize, 0.0, -atan((view.height / 2.0 - zone - s.panelSize.height / 2.0) / focal), hold = Hold.SHELL, near = NEAR_PANEL,
            reachable = s.panel, alpha = if (s.panel) 1f else 0f, scale = if (s.panel) 1.0 else 0.94,
        )
        planes += SpacePlane(
            TOAST, s.toastSize, 0.0,
            if (s.toastLow) -atan((view.height / 2.0 - zone - s.toastSize.height / 2.0) / focal) else atan((view.height / 2.0 - m.margin - s.toastSize.height / 2.0) / focal),
            hold = Hold.SHELL, near = NEAR_PANEL,
            reachable = s.toast && s.toastActs, alpha = if (s.toast) 1f else 0f, scale = if (s.toast) 1.0 else 0.94,
        )
        if (s.overview && !s.home) {
            // Every window by itself, small, the ones put away last.
            val shown = row + windows.filter { it.minimized }
            val sizes = shown.map { outer(it) }
            val places = SpaceArranger.overview(sizes, view.width - 4.0 * m.margin, view.height - zone - 2.0 * m.margin, focal)
            shown.forEachIndexed { index, window ->
                val place = places[index]
                planes += SpacePlane(WINDOWS + window.key, sizes[index], place.yaw, place.pitch + lift, place.scale, hold = Hold.SHELL)
            }
            return SpaceLayout(planes, focal, view, frontYaw)
        }
        val alpha = if (s.home) 0f else 1f
        val back = m.seen * if (s.home) BEHIND_HOME else 1.0
        val far = if (s.home) FAR_BEHIND else 1.0
        for (screen in screens) {
            planes += SpacePlane(
                SCREENS + screen.id, Size(screen.width, screen.height + m.handle), screen.yaw, screen.pitch + lift, screen.zoom * back,
                near = far, reachable = !s.home, alpha = alpha,
            )
        }
        // By their keys: brought to the top, a window stays where it is on the canvas, and so does a click under way.
        for (window in windows.sortedBy { it.key }) {
            if (window.minimized || window.screen != 0) continue
            if (window.pinned) {
                planes += SpacePlane(
                    WINDOWS + window.key, outer(window), window.yaw, window.pitch ?: 0.0, window.zoom * m.seen, hold = Hold.VIEW, near = NEAR_PINNED,
                )
                continue
            }
            planes += SpacePlane(
                WINDOWS + window.key, outer(window), window.yaw,
                // One that fills the view fills it whatever size was chosen, its handle just below the edge.
                if (window.before != null) -atan(m.handle / 2.0 / focal) else (window.pitch ?: 0.0) + lift,
                zoomOf(window) * back,
                near = far, reachable = !s.home, alpha = alpha,
            )
        }
        return SpaceLayout(planes, focal, view, frontYaw)
    }

    private fun filling(window: DeskWindow): Double =
        min(metrics.view.width / window.width.coerceAtLeast(1).toDouble(), metrics.view.height / window.height.coerceAtLeast(1).toDouble())

    /** How much larger than its pixels a free [window] is seen; one that fills the view does so at any chosen size. */
    private fun zoomOf(window: DeskWindow): Double = if (window.fills) filling(window) / metrics.seen else window.zoom

    /** Computes the planes and every window's frame anew. */
    fun layOut() {
        for (window in windows) {
            if (window.width <= 0 || window.height <= 0) firstSize(window)
            // Its first place on a screen is its own from then on, whatever others come and go.
            if (window.zone == null && window.loose == null) window.loose = frameOnScreen(window)
        }
        val next = plan()
        next.shellYaw = shellYaw
        next.viewYaw = viewYaw
        next.viewPitch = viewPitch
        next.viewpoint = viewpoint
        layout = next
        for (window in windows) {
            window.slot = planeOf(window)
            if (window.slot < 0) {
                window.bounds = IRect(0, 0, 0, 0)
                continue
            }
            val plane = next.rect(window.slot)
            val frame = if (window.screen != 0 && !shell.overview) frameOnScreen(window) else null
            window.bounds = frame?.offset(plane.left, plane.top) ?: plane
        }
    }

    private fun firstSize(window: DeskWindow) {
        val size = if (window.upright) metrics.upright else metrics.window
        window.width = size.width
        window.height = size.height
    }

    /** The frame of [window] in its screen's own pixels, title bar included; null for a free one. */
    fun frameOnScreen(window: DeskWindow): IRect? {
        val screen = screenOf(window) ?: return null
        val area = IRect(0, 0, screen.width, screen.height)
        window.zone?.let { return it.of(area, if (it.full) 0 else metrics.zoneGap) }
        // Only shown inside: where it was put is remembered, for when the screen is large again.
        return inside(window.loose ?: cascade(area, window), area)
    }

    /** Where a loose window first appears: a good part of the screen, each next one a step further in. */
    private fun cascade(area: IRect, window: DeskWindow): IRect {
        val index = windows.count { it.screen == window.screen && it.zone == null && it.key < window.key }
        val width = (if (window.width > 0) window.width else area.width * 2 / 3).coerceAtMost(area.width * 3 / 4)
        val height = (if (window.height > 0) window.height + metrics.title else area.height * 2 / 3).coerceAtMost(area.height * 3 / 4)
        val step = metrics.title
        val left = (area.width - width) / 2 + (index % 5 - 2) * step
        val top = (area.height - height) / 2 + (index % 5 - 2) * step
        return IRect.ofSize(left, top, width.alignDown(2), height.alignDown(2))
    }

    /** [rect] moved (and if need be shrunk) so that it lies wholly inside [area]. */
    private fun inside(rect: IRect, area: IRect): IRect {
        val width = rect.width.coerceIn(MIN_WINDOW.coerceAtMost(area.width), area.width).alignDown(2)
        val height = rect.height.coerceIn((MIN_WINDOW * 3 / 4).coerceAtMost(area.height), area.height).alignDown(2)
        return IRect.ofSize(rect.left.coerceIn(area.left, area.right - width), rect.top.coerceIn(area.top, area.bottom - height), width, height)
    }

    // ------------------------------------------------------------ screens

    /** The preset the screens are in, or null for the user's own arrangement. */
    val preset: DeskPreset? get() = DeskPreset.of(screens, standardScreen)

    /** Sets up [next] as the screens; windows whose screen is gone move to the nearest one, or stand alone there. */
    fun setUp(next: List<DeskScreen>) {
        val kept = next.distinctBy { it.id }.take(DeskScreen.MAX)
        val gone = screens.filter { old -> kept.none { it.id == old.id } }
        screens = kept
        for (window in windows) {
            val old = gone.firstOrNull { it.id == window.screen } ?: continue
            val heir = kept.minByOrNull { hypot(it.yaw - old.yaw, it.pitch - old.pitch) }
            if (heir != null) window.screen = heir.id else setFree(window, old.yaw)
        }
        layOut()
    }

    /**
     * Sets up the screens of [preset] around what is straight ahead. Screens that are there keep
     * their windows. Where there were none, the open windows go onto the new ones: the one in use
     * in front, the others beside it.
     */
    fun apply(preset: DeskPreset) {
        val rows = preset.rows(standardScreen)
        val sizes = rows.flatten()
        val had = screens.isNotEmpty()
        val old = screens.sortedBy { it.yaw }
        val ids = ArrayList<Int>()
        for (index in sizes.indices) ids += old.getOrNull(index)?.id ?: (1..DeskScreen.MAX * 2).first { it !in ids && old.none { o -> o.id == it } }
        val next = sizes.mapIndexed { index, size -> DeskScreen(ids[index], size.width, size.height) }
        val placed = Placing.arrange(next, rows.map { it.size }, reach, metrics.gap, 0.0).map { it.copy(yaw = around(it.yaw + frontYaw)) }
        if (!had && placed.isNotEmpty()) {
            screens = placed
            // From the middle outwards, the window in use first.
            val order = placed.sortedBy { hypot(it.yaw - frontYaw, it.pitch) }
            val open = windows.filter { !it.minimized && !it.pinned }.asReversed()
            open.forEachIndexed { index, window ->
                window.screen = order[index % order.size].id
                window.zone = Zone.FULL
                window.loose = null
                window.before = null
            }
        }
        setUp(placed)
    }

    /** One more screen beside the others, on the side the user looks to ([look] radians right of the front). */
    fun addScreen(look: Double = 0.0, size: Size = standardScreen): DeskScreen? {
        if (screens.size >= DeskScreen.MAX) return null
        val id = (1..DeskScreen.MAX + 1).first { n -> screens.none { it.id == n } }
        val yaw = Placing.spot(
            taken(null), Placing.angle(size.width.toDouble(), reach) / 2, Placing.angle(size.height.toDouble(), reach) / 2, 0.0, metrics.gap, frontYaw + look, MAX_YAW,
        )
        val screen = DeskScreen(id, size.width, size.height, around(yaw))
        setUp(screens + screen)
        return screen
    }

    fun removeScreen(id: Int) = setUp(screens.filter { it.id != id })

    /** Replaces the screen of the same id. */
    fun change(screen: DeskScreen) {
        screens = screens.map { if (it.id == screen.id) screen else it }
        layOut()
    }

    /**
     * Gives a screen the size it has in [screen], where it stands. What stands beside it, above or
     * below moves as far as that edge does, so that nothing is covered and nothing else changes.
     */
    fun resize(screen: DeskScreen) {
        val old = screen(screen.id) ?: return
        val was = place(old)
        val now = place(screen.copy(yaw = old.yaw, pitch = old.pitch))
        val aside = now.halfWidth - was.halfWidth
        val above = now.halfHeight - was.halfHeight
        fun beside(other: Placing.Taken) = abs(other.pitch - was.pitch) < other.halfHeight + was.halfHeight - 1e-9
        fun yaw(other: Placing.Taken) = if (beside(other)) around(other.yaw + sign(other.yaw - was.yaw) * aside) else other.yaw
        fun pitch(other: Placing.Taken) =
            if (beside(other)) other.pitch else (other.pitch + sign(other.pitch - was.pitch) * above).coerceIn(-MAX_PITCH, MAX_PITCH)
        for (window in windows) {
            if (window.minimized || window.pinned || window.screen != 0 || window.fills) continue
            val there = place(window)
            window.yaw = yaw(there)
            if (!beside(there)) window.pitch = pitch(there)
        }
        screens = screens.map { if (it.id == screen.id) screen.copy(yaw = old.yaw, pitch = old.pitch) else place(it).let { there -> it.copy(yaw = yaw(there), pitch = pitch(there)) } }
        layOut()
    }

    /** The screen next to [screen] at its height, on the right (+1) or on the left (-1). */
    fun neighbour(screen: DeskScreen, step: Int): DeskScreen? = screens
        .filter { it.id != screen.id && (it.yaw - screen.yaw) * step > 1e-6 && abs(it.pitch - screen.pitch) < place(it).halfHeight }
        .minByOrNull { abs(it.yaw - screen.yaw) }

    /** The two neighbours change places; between them they take the same room as before. */
    fun swap(one: DeskScreen, other: DeskScreen) {
        val (left, right) = if (one.yaw < other.yaw) one to other else other to one
        val from = left.yaw - place(left).halfWidth
        val to = right.yaw + place(right).halfWidth
        screens = screens.map {
            when (it.id) {
                left.id -> it.copy(yaw = to - place(left).halfWidth, pitch = right.pitch)
                right.id -> it.copy(yaw = from + place(right).halfWidth, pitch = left.pitch)
                else -> it
            }
        }
        layOut()
    }

    /** Moves the line between windows of one screen: the [side] edge of [window] goes to share [to]. */
    fun moveDivider(window: W, side: Direction, to: Float) {
        val tiled = on(window.screen).filter { it.zone != null && !it.fills }
        val index = tiled.indexOf(window)
        if (index < 0) return
        val moved = Divider.move(tiled.map { it.zone!! }, index, side, to)
        tiled.forEachIndexed { i, one -> one.zone = moved[i] }
        layOut()
    }

    // ------------------------------------------------------------ where things stand

    /** What stands around the user already, for finding room beside it. */
    fun taken(except: Any?): List<Placing.Taken> {
        val places = ArrayList<Placing.Taken>()
        for (s in screens) if (s.id != (except as? DeskScreen)?.id) places += place(s)
        for (w in windows) if (w !== except && !w.minimized && !w.pinned && w.screen == 0) places += place(w)
        return places
    }

    private fun place(s: DeskScreen) = Placing.Taken(
        s.yaw, s.pitch, Placing.angle(s.width * s.zoom, reach) / 2, Placing.angle((s.height + metrics.handle) * s.zoom, reach) / 2,
    )

    private fun place(w: DeskWindow): Placing.Taken {
        val size = outer(w)
        val zoom = zoomOf(w)
        return Placing.Taken(w.yaw, w.pitch ?: 0.0, Placing.angle(size.width * zoom, reach) / 2, Placing.angle(size.height * zoom, reach) / 2)
    }

    /** Puts [window] on its own, as near to direction [prefer] as there is room. */
    fun setFree(window: DeskWindow, prefer: Double) {
        window.screen = 0
        window.zone = null
        window.loose = null
        window.lifted = false
        window.pinned = false
        window.before = null
        window.pitch = null
        if (window.width <= 0) firstSize(window)
        val mine = place(window)
        window.yaw = around(Placing.spot(taken(window), mine.halfWidth, mine.halfHeight, 0.0, metrics.gap, prefer, MAX_YAW))
    }

    /**
     * Adds a new [window] and gives it its place: on the screen the user looks at ([look] radians
     * right of the front, [lookPitch] up), filling what is empty of it; or on its own beside what
     * is there. It becomes the one in use.
     */
    fun open(window: W, look: Double = 0.0, lookPitch: Double = 0.0) {
        if (window.width <= 0) firstSize(window)
        val screen = Placing.facing(screens, reach, frontYaw + look, lookPitch - lift, SCREEN_REACH)
        if (screen == null) {
            setFree(window, frontYaw + look)
        } else {
            window.screen = screen.id
            window.zone = if (window.upright) null else roomOn(screen.id)
        }
        windows += window
        focused = window
        layOut()
    }

    /** The part of screen [id] a new window takes: all of it, or what the one there leaves. Null: loose. */
    private fun roomOn(id: Int): Zone? {
        val there = on(id)
        val top = there.lastOrNull() ?: return Zone.FULL
        if (top.fills) return Zone.FULL
        val rest = top.zone?.rest() ?: return if (top.zone == null) null else Zone.FULL
        val tiled = there.mapNotNull { it.zone }.filter { !it.full }
        return if (tiled.none { it.overlaps(rest) }) rest else Zone.FULL
    }

    /**
     * Puts [window] on screen [id]: filling [zone], or loose with the point ([grabX], [grabY]) of
     * its frame at ([x], [y]) of the screen when that is null.
     */
    fun putOnScreen(window: W, id: Int, zone: Zone?, x: Float = 0f, y: Float = 0f, grabX: Float = 0f, grabY: Float = 0f) {
        val screen = screen(id) ?: return
        if (window !in windows) return
        window.screen = id
        window.lifted = false
        window.pinned = false
        window.minimized = false
        window.before = null
        if (zone == null) {
            val area = IRect(0, 0, screen.width, screen.height)
            val frame = inside(IRect.ofSize((x - grabX).toInt(), (y - grabY).toInt(), window.width, window.height + metrics.title), area)
            window.zone = null
            window.loose = frame
            window.width = frame.width
            window.height = frame.height - metrics.title
        } else {
            // What it is loose again after filling its part.
            window.before = if (zone.full) remember(window, zone = null) else null
            window.zone = zone
            makeRoom(window, zone)
        }
        raise(window)
        layOut()
    }

    /** One window that fills the screen gives way to [window], which takes only a part of it. */
    private fun makeRoom(window: W, zone: Zone) {
        val rest = zone.rest() ?: return
        val others = on(window.screen).filter { it !== window }
        val top = others.lastOrNull() ?: return
        if (top.fills && others.none { it.zone != null && !it.fills && it.zone!!.overlaps(rest) }) top.zone = rest
    }

    private fun remember(window: DeskWindow, zone: Zone? = window.zone) =
        DeskWindow.Before(window.width, window.height, window.zoom, window.pitch, zone, window.loose)

    /** Fills [zone] of the screen [window] is on. */
    fun setZone(window: W, zone: Zone) {
        if (window.screen == 0 || window !in windows) return
        window.before = when {
            !zone.full -> null
            window.fills -> window.before
            else -> remember(window)
        }
        window.zone = zone
        if (!zone.full) makeRoom(window, zone)
        raise(window)
        layOut()
    }

    /** Takes [window] out of its part of the screen: it lies loose on it again. */
    fun loosen(window: W) {
        if (window.screen == 0 || window !in windows) return
        window.loose = window.before?.loose ?: window.loose
        window.zone = null
        window.before = null
        raise(window)
        layOut()
    }

    /** Lets [window] fill the view (or its screen), or go back to what it was. */
    fun toggleFill(window: W) {
        if (window !in windows) return
        if (window.pinned) pin(window, false)
        if (window.screen != 0) {
            if (!window.fills) {
                setZone(window, Zone.FULL)
                return
            }
            window.zone = window.before?.zone
            window.loose = window.before?.loose ?: window.loose
            window.before = null
        } else if (window.before != null) {
            unfill(window)
        } else {
            window.before = remember(window)
            window.pitch = null
            if (!window.fixedPicture) {
                window.width = metrics.view.width.alignDown(2)
                window.height = metrics.view.height.alignDown(2)
            }
        }
        raise(window)
        layOut()
    }

    /** Gives a free [window] that fills the view the size and height back that it had. */
    private fun unfill(window: DeskWindow) {
        val back = window.before ?: return
        window.width = back.width
        window.height = back.height
        window.zoom = back.zoom
        window.pitch = back.pitch
        window.before = null
    }

    /** Gives a free window a picture of [width] × [height] seen [zoom] times larger; a loose one that size. */
    fun setSize(window: W, width: Int, height: Int, zoom: Double = 1.0) {
        if (window !in windows) return
        window.before = null
        if (!window.fixedPicture) {
            window.width = width.coerceIn(MIN_WIDTH, MAX_WIDTH).alignDown(2)
            window.height = height.coerceIn(MIN_HEIGHT, MAX_HEIGHT).alignDown(2)
        }
        if (window.screen != 0) {
            window.zone = null
            window.loose = window.loose?.let { IRect.ofSize(it.left, it.top, window.width, window.height + metrics.title) }
        } else if (window.pinned) {
            fitPinned(window)
        } else {
            window.zoom = zoom
        }
        layOut()
    }

    /** Puts a loose [window] at [frame] of its screen, title bar included. */
    fun setLoose(window: W, frame: IRect) {
        val screen = screenOf(window) ?: return
        val placed = inside(frame, IRect(0, 0, screen.width, screen.height))
        window.zone = null
        window.before = null
        window.loose = placed
        window.width = placed.width
        window.height = placed.height - metrics.title
        layOut()
    }

    // ------------------------------------------------------------ always in view

    /** Keeps [window] in a corner of the view wherever the head turns, or puts it back into the space. */
    fun pin(window: W, on: Boolean) {
        if (window !in windows || window.pinned == on) return
        if (on) {
            if (window.screen != 0) toSpace(window) else if (window.before != null) toggleFill(window)
            window.stood = Triple(window.yaw, window.pitch, window.zoom)
            window.pinned = true
            fitPinned(window)
            val (right, up) = CORNERS.firstOrNull { (right, up) ->
                windows.none { it !== window && it.pinned && !it.minimized && it.yaw * right > 0 && (it.pitch ?: 0.0) * up > 0 }
            } ?: CORNERS[0]
            putInCorner(window, right, up)
        } else {
            val (yaw, pitch) = window.stood ?: Triple(frontYaw, null, 1.0)
            unpin(window)
            setFree(window, yaw)
            window.pitch = pitch
        }
        raise(window)
        layOut()
    }

    /** [window] does not go with the view any more, and is as large again as it was. */
    private fun unpin(window: DeskWindow) {
        if (!window.pinned) return
        window.pinned = false
        window.zoom = window.stood?.third ?: 1.0
        window.stood = null
    }

    /** Sizes a pinned window to a part of the view, whatever its picture is. */
    private fun fitPinned(window: DeskWindow) {
        val wide = metrics.view.width * PINNED_SHARE / window.width.coerceAtLeast(1)
        val high = metrics.view.height * PINNED_SHARE * 1.5 / window.height.coerceAtLeast(1)
        window.zoom = min(wide, high) / metrics.seen
        keepInView(window)
    }

    /** To the right (+1) or left (-1), the top (+1) or bottom (-1) of the view; 0 is the middle. */
    private fun putInCorner(window: DeskWindow, right: Int, up: Int) {
        val (x, high, low) = roomInView(window)
        window.yaw = atan(right * x)
        window.pitch = atan(if (up > 0) high else if (up < 0) -low else 0.0)
    }

    /**
     * How far from the middle a pinned window may be, sideways, up and down, over the distance. The
     * dock would lie before what it is held and closed by, so it stays above that.
     */
    private fun roomInView(window: DeskWindow): Triple<Double, Double, Double> {
        val size = outer(window)
        val scale = window.zoom * metrics.seen
        val x = (metrics.view.width / 2.0 - metrics.margin - size.width * scale / 2) / metrics.focal
        val high = (metrics.view.height / 2.0 - metrics.margin - size.height * scale / 2) / metrics.focal
        val low = (metrics.view.height / 2.0 - dockZone - size.height * scale / 2) / metrics.focal
        return Triple(x.coerceAtLeast(0.0), high.coerceAtLeast(0.0), low.coerceAtLeast(0.0))
    }

    private fun keepInView(window: DeskWindow) {
        val (x, high, low) = roomInView(window)
        window.yaw = atan(tan(window.yaw).coerceIn(-x, x))
        window.pitch = atan(tan(window.pitch ?: 0.0).coerceIn(-low, high))
    }

    /** Puts everything side by side again: screens as they stand, free windows in a row beside them. */
    fun tidy() {
        frontYaw = 0.0
        for (window in windows) if (window.screen == 0 && window.fills) unfill(window)
        val free = row.filter { it.screen == 0 && !it.pinned }
        if (screens.isEmpty()) {
            val yaws = SpaceArranger.row(free.map { place(it).halfWidth * 2 }, metrics.gap)
            free.forEachIndexed { index, window ->
                window.yaw = around(yaws[index])
                window.pitch = null
            }
            layOut()
            return
        }
        // Screens that stand above one another stay so: rows by height, each from left to right.
        val rows = ArrayList<MutableList<DeskScreen>>()
        for (screen in screens.sortedByDescending { it.pitch }) {
            val last = rows.lastOrNull()
            if (last != null && abs(last[0].pitch - screen.pitch) < place(screen).halfHeight) last += screen else rows += mutableListOf(screen)
        }
        val ordered = rows.map { row -> row.sortedBy { it.yaw } }
        val placed = Placing.arrange(ordered.flatten(), ordered.map { it.size }, reach, metrics.gap, 0.0)
        screens = screens.map { old -> placed.first { it.id == old.id } }
        // Free windows out of the way first, then back one by one, each on the side it was on.
        val sides = free.map { it.yaw < 0 }
        for (window in free) window.yaw = FAR_AWAY
        free.forEachIndexed { index, window -> setFree(window, if (sides[index]) -0.01 else 0.01) }
        layOut()
    }

    private fun spread(ratio: Double) {
        fun moved(yaw: Double) = around(frontYaw + (yaw - frontYaw) * ratio)
        screens = screens.map { it.copy(yaw = moved(it.yaw), pitch = (it.pitch * ratio).coerceIn(-MAX_PITCH, MAX_PITCH)) }
        for (window in windows) if (window.screen == 0 && !window.pinned) {
            window.yaw = moved(window.yaw)
            window.pitch = window.pitch?.let { (it * ratio).coerceIn(-MAX_PITCH, MAX_PITCH) }
        }
    }

    // ------------------------------------------------------------ order

    private fun raise(window: W) {
        // What is put away can be changed, but not be in use.
        if (!window.minimized) focused = window
        if (windows.lastOrNull() !== window) {
            windows.remove(window)
            windows += window
        }
    }

    /** Makes [window] the one in use and brings it to the top. Returns false when it was that already. */
    fun focus(window: W): Boolean {
        if (window !in windows || window.minimized) return false
        if (focused === window && windows.last() === window) return false
        raise(window)
        return true
    }

    /** Who is in use once [window] is not: the uppermost on the same screen, else the uppermost of all. */
    private fun heir(window: DeskWindow): W? {
        val rest = windows.filter { it !== window && !it.minimized }
        return rest.lastOrNull { window.screen != 0 && it.screen == window.screen } ?: rest.lastOrNull()
    }

    /** Takes [window] off the desktop. */
    fun remove(window: W) {
        if (window !in windows) return
        if (focused === window) focused = heir(window)
        windows.remove(window)
        layOut()
    }

    fun clear() {
        windows.clear()
        focused = null
        layOut()
    }

    /** Puts [window] into the dock, or takes it out again to where it was. */
    fun setMinimized(window: W, on: Boolean) {
        if (window !in windows || window.minimized == on) return
        if (on && focused === window) focused = heir(window)
        window.minimized = on
        if (!on) {
            // Its screen may have gone in the meantime.
            if (window.screen != 0 && screenOf(window) == null) setFree(window, frontYaw)
            raise(window)
        }
        layOut()
    }

    /** The window used [steps] windows ago, as Alt+Tab goes through them; the ones put away come last. */
    fun recent(steps: Int): W? {
        val order = windows.asReversed().filter { !it.minimized } + windows.asReversed().filter { it.minimized }
        return if (order.isEmpty()) null else order[steps.mod(order.size)]
    }

    /** The window that was used longest ago, for putting away when there are too many. What is pinned is there to be seen, not used. */
    fun idlest(): W? = windows.firstOrNull { !it.minimized && !it.pinned && it !== focused }

    // ------------------------------------------------------------ sent with the keyboard

    /**
     * Sends [window] in a [direction], as on a desktop: to a half or a quarter of its screen, to
     * the next screen, over the whole of it, or into the dock. A free window steps onto the next
     * screen that way, or changes places with its neighbour.
     */
    fun send(window: W, direction: Direction) {
        if (window !in windows) return
        if (window.pinned) {
            // From corner to corner, by way of the middle of a side.
            val right = if (abs(window.yaw) < NEAR_MIDDLE) 0 else sign(window.yaw).toInt()
            val up = window.pitch.let { if (it == null || abs(it) < NEAR_MIDDLE) 0 else sign(it).toInt() }
            when (direction) {
                Direction.LEFT -> putInCorner(window, right - 1 coerce 1, up)
                Direction.RIGHT -> putInCorner(window, right + 1 coerce 1, up)
                Direction.UP -> putInCorner(window, right, up + 1 coerce 1)
                Direction.DOWN -> putInCorner(window, right, up - 1 coerce 1)
            }
            layOut()
            return
        }
        if (window.screen == 0) {
            when (direction) {
                Direction.UP -> if (window.before == null) toggleFill(window)
                Direction.DOWN -> if (window.before != null) toggleFill(window) else setMinimized(window, true)
                Direction.LEFT, Direction.RIGHT -> {
                    val next = beside(window.yaw, direction)
                    val free = row.filter { it.screen == 0 && !it.pinned }
                    val other = free.getOrNull(free.indexOf(window) + if (direction == Direction.LEFT) -1 else 1)
                    if (next != null && (other == null || abs(next.yaw - window.yaw) < abs(other.yaw - window.yaw))) {
                        putOnScreen(window, next.id, Zone.FULL)
                    } else if (other != null) {
                        val yaw = window.yaw
                        window.yaw = other.yaw
                        other.yaw = yaw
                        layOut()
                    }
                }
            }
            return
        }
        when (val step = Zone.moved(window.zone, direction)) {
            is Step.To -> setZone(window, step.zone)
            Step.Loose -> loosen(window)
            Step.Minimize -> setMinimized(window, true)
            Step.NextScreen -> {
                val from = screenOf(window) ?: return
                val next = beside(from.yaw, direction, from.id) ?: return
                putOnScreen(window, next.id, if (direction == Direction.LEFT) Zone.RIGHT else Zone.LEFT)
            }
        }
    }

    /** The screen nearest to direction [yaw] on its left or right. */
    private fun beside(yaw: Double, direction: Direction, except: Int = 0): DeskScreen? = screens
        .filter { it.id != except && if (direction == Direction.LEFT) it.yaw < yaw - 1e-6 else it.yaw > yaw + 1e-6 }
        .minByOrNull { abs(it.yaw - yaw) }

    /** Sends [window] to the next screen, keeping how it lies there; onto the first one when it is free. */
    fun toNextScreen(window: W, step: Int = 1) {
        val ordered = screens.sortedBy { it.yaw }
        val at = ordered.indexOfFirst { it.id == window.screen }
        if (window !in windows || ordered.isEmpty() || (at >= 0 && ordered.size < 2)) return
        window.screen = ordered[if (at < 0) 0 else (at + step).mod(ordered.size)].id
        window.minimized = false
        unpin(window)
        if (at < 0) window.zone = Zone.FULL
        raise(window)
        layOut()
    }

    /** Takes [window] off its screen to stand on its own beside it. */
    fun toSpace(window: W) {
        val screen = screenOf(window) ?: return
        val size = window.before ?: remember(window)
        window.width = size.loose?.width ?: size.width
        window.height = size.loose?.let { it.height - metrics.title } ?: size.height
        setFree(window, screen.yaw)
        raise(window)
        layOut()
    }

    // ------------------------------------------------------------ in the pointer's hand

    /**
     * Takes [window] off its screen into the pointer's hand: it becomes a free window held at
     * ([x], [y]) of the canvas. One that filled a part of the screen, or all of the view, shrinks to
     * a window's size under the pointer first. Returns where on the canvas the held point lies now.
     */
    fun lift(window: W, x: Float, y: Float): Pair<Float, Float> {
        val screen = screenOf(window)
        if (screen == null && !window.fills) return x to y
        val heading = layout.heading(window.slot, x, y)
        val old = window.bounds
        val share = if (old.width > 0) ((x - old.left) / old.width).coerceIn(0.05f, 0.95f) else 0.5f
        if (screen == null) {
            unfill(window)
            return hold(window, heading, share * window.width, window.height + metrics.handle - (old.bottom - y))
        }
        val down = (y - old.top).coerceIn(metrics.title * 0.2f, metrics.title * 0.8f)
        if (window.zone != null) {
            val size = (window.before?.loose ?: window.loose)?.size() ?: Size(old.width * 2 / 3, old.height * 2 / 3)
            window.width = size.width.coerceIn(MIN_WIDTH, screen.width.coerceAtLeast(MIN_WIDTH)).alignDown(2)
            window.height = (size.height - metrics.title).coerceIn(MIN_HEIGHT, screen.height.coerceAtLeast(MIN_HEIGHT)).alignDown(2)
        } else {
            window.width = old.width
            window.height = old.height - metrics.title
        }
        window.lifted = true
        window.screen = 0
        window.zone = null
        window.loose = null
        window.before = null
        window.zoom = screen.zoom
        return hold(window, heading, share * window.width, down)
    }

    /** Brings [window] to the top with the point ([px], [py]) of its frame in direction [heading]; returns that point of the canvas. */
    private fun hold(window: W, heading: Heading, px: Float, py: Float): Pair<Float, Float> {
        aim(window, heading, px, py)
        raise(window)
        layOut()
        val rect = layout.rect(window.slot)
        return (rect.left + px) to (rect.top + py)
    }

    /** Turns a free [window] so that the point ([px], [py]) of its frame is seen in direction [heading]. */
    fun aim(window: DeskWindow, heading: Heading, px: Float, py: Float) {
        val size = outer(window)
        val away = reach / window.zoom
        val aside = (px - size.width / 2.0) / away
        if (window.pinned) {
            // On the view's own wall: where the direction meets it, less how far off the middle it is held.
            val around = (heading.around - viewYaw).coerceIn(-1.3, 1.3)
            val ahead = (cos(around) * cos(viewPitch) + heading.rise * sin(viewPitch)).coerceAtLeast(0.2)
            window.yaw = atan(sin(around) / ahead - aside)
            window.pitch = atan((heading.rise * cos(viewPitch) - cos(around) * sin(viewPitch)) / ahead + (py - size.height / 2.0) / away)
            keepInView(window)
            return
        }
        window.yaw = around(heading.around - atan(aside) + frontYaw)
        val middle = heading.rise * hypot(1.0, aside) + (py - size.height / 2.0) / away
        window.pitch = (atan(middle) - lift).coerceIn(-MAX_PITCH, MAX_PITCH)
    }

    /** The same for a screen. */
    fun aimed(screen: DeskScreen, heading: Heading, px: Float, py: Float): DeskScreen {
        val away = reach / screen.zoom
        val aside = (px - screen.width / 2.0) / away
        val middle = heading.rise * hypot(1.0, aside) + (py - (screen.height + metrics.handle) / 2.0) / away
        return screen.copy(yaw = around(heading.around - atan(aside) + frontYaw), pitch = (atan(middle) - lift).coerceIn(-MAX_PITCH, MAX_PITCH))
    }

    /** Pulls something of [halfWidth] × [halfHeight] at ([yaw], [pitch]) to stand level beside its nearest neighbour, or at eye level, once it is close to that. */
    fun magnet(yaw: Double, pitch: Double, halfWidth: Double, halfHeight: Double, except: Any?): Pair<Double, Double> {
        var level = if (abs(pitch) < MAGNET) 0.0 else pitch
        var aside = yaw
        val near = taken(except).filter { abs(it.pitch - pitch) < it.halfHeight + halfHeight }.minByOrNull { abs(it.yaw - yaw) }
        if (near != null) {
            if (abs(near.pitch - pitch) < MAGNET) level = near.pitch
            val away = near.halfWidth + halfWidth + metrics.gap
            for (at in doubleArrayOf(near.yaw - away, near.yaw + away)) if (abs(at - yaw) < MAGNET) aside = at
        }
        return aside to level
    }

    /** What a window let go in some direction lands on: [zone] of [screen], or loose at ([x], [y]) of it. */
    class Target(val screen: DeskScreen, val zone: Zone?, val x: Float, val y: Float)

    /** The screen in direction [heading] and the part of it that is meant there; null in free space. */
    fun targetAt(heading: Heading): Target? {
        var best: Target? = null
        var area = Long.MAX_VALUE
        for (screen in screens) {
            val index = planeOf(screen)
            if (index < 0) continue
            val (x, y) = layout.pointAt(index, heading) ?: continue
            val rect = screenRect(screen)
            // Of two that overlap the smaller one is the one in front.
            if (!rect.contains(x, y) || rect.width.toLong() * rect.height >= area) continue
            area = rect.width.toLong() * rect.height
            best = Target(screen, Zone.at(x, y, rect, metrics.snap), x - rect.left, y - rect.top)
        }
        return best
    }

    /** A lifted [window] was let go in free space: it stays there, with a handle below it. */
    fun land(window: DeskWindow) {
        if (!window.lifted) return
        // The title bar goes and a handle comes; the picture itself stays where it is seen.
        window.lifted = false
        window.pitch = (window.pitch ?: 0.0) - (metrics.title + metrics.handle) / 2.0 * window.zoom / reach
        layOut()
    }

    // ------------------------------------------------------------ remembered

    /** Where [window] stands, to be put back there by [place]. */
    fun save(window: DeskWindow, app: String, title: String, task: Int = -1): SavedWindow = SavedWindow(
        app = app, title = title, key = window.key, task = task, width = window.width, height = window.height,
        yaw = window.yaw, pitch = window.pitch, zoom = window.zoom,
        restore = window.before?.takeIf { window.screen == 0 }?.let { Size(it.width, it.height) },
        screen = window.screen, zone = window.zone, loose = window.loose ?: window.before?.loose,
        minimized = window.minimized, pinned = window.pinned,
    )

    /** Adds [window] where [saved] says it stood. */
    fun place(window: W, saved: SavedWindow) {
        if (saved.width > 0 && saved.height > 0) {
            window.width = saved.width.coerceIn(MIN_WIDTH, MAX_WIDTH).alignDown(2)
            window.height = saved.height.coerceIn(MIN_HEIGHT, MAX_HEIGHT).alignDown(2)
        } else {
            firstSize(window)
        }
        window.yaw = around(saved.yaw ?: 0.0)
        window.pitch = saved.pitch?.coerceIn(-MAX_PITCH, MAX_PITCH)
        window.zoom = saved.zoom
        window.minimized = saved.minimized
        if (saved.pinned) {
            window.pinned = true
            fitPinned(window)
        } else if (screen(saved.screen) != null) {
            window.screen = saved.screen
            window.zone = saved.zone
            window.loose = saved.loose
            if (saved.zone?.full == true) window.before = remember(window, zone = null)
        } else if (saved.restore != null) {
            window.before = DeskWindow.Before(
                saved.restore.width.coerceIn(MIN_WIDTH, MAX_WIDTH), saved.restore.height.coerceIn(MIN_HEIGHT, MAX_HEIGHT), saved.zoom, saved.pitch, null, null,
            )
        }
        windows += window
        if (!window.minimized) focused = window
        layOut()
    }

    /** Sets up the screens of [workspace]; its windows follow one by one with [place]. */
    fun restore(workspace: Workspace) {
        screens = workspace.screens
        frontYaw = around(workspace.front)
        layOut()
    }

    private fun around(yaw: Double): Double = yaw.coerceIn(-MAX_YAW, MAX_YAW)

    companion object {
        // Keys of the shell's planes, and where those of screens and windows begin.
        const val HOME = 1
        const val DOCK = 2
        const val PANEL = 3
        const val TOAST = 4
        const val SCREENS = 50
        const val WINDOWS = 100

        /** Where pinned windows go, one after the other: to the right or left, up or down. */
        private val CORNERS = listOf(1 to 1, -1 to 1, 1 to -1, -1 to -1)

        /** Things may touch the dock by so much, over the distance. */
        private const val TOUCH = 0.002

        /** The shell's planes the pointer can be on, the uppermost first. */
        private val SHELL_ORDER = intArrayOf(TOAST, PANEL, DOCK, HOME)

        const val MIN_WIDTH = 480
        const val MAX_WIDTH = 3840
        const val MIN_HEIGHT = 300
        const val MAX_HEIGHT = 2160

        /** The smallest a loose window gets on its screen. */
        const val MIN_WINDOW = 420
        val MAX_YAW = Math.toRadians(170.0)
        val MAX_PITCH = Math.toRadians(60.0)
        private const val BEHIND_HOME = 0.92

        // How near the shell's pieces hang, as shares of the windows' distance, and how far the
        // windows step back behind Home. It shows in depth and when the head moves, not in size.
        private const val NEAR_DOCK = 0.86
        private const val NEAR_PANEL = 0.78
        private const val NEAR_PINNED = 0.82
        private const val FAR_BEHIND = 1.18

        /** The part of the view's width a pinned window takes. */
        private const val PINNED_SHARE = 0.3

        /** Closer to the middle of the view than this a pinned window counts as being in it. */
        private val NEAR_MIDDLE = Math.toRadians(2.0)
        private const val FAR_AWAY = 9.0

        /** How close to standing straight beside a neighbour something is pulled there. */
        private val MAGNET = Math.toRadians(1.2)

        /** A new window opens on a screen when the user looks no further than this beyond its edge. */
        private val SCREEN_REACH = Math.toRadians(8.0)
    }
}

private infix fun Int.coerce(limit: Int): Int = coerceIn(-limit, limit)
