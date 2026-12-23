package com.unrealvision.session

import android.os.SystemClock
import com.unrealvision.Prefs
import com.unrealvision.Stabilization
import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.desk.Desk
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.DeskScreen
import com.unrealvision.core.desk.DeskShape
import com.unrealvision.core.desk.Direction
import com.unrealvision.core.desk.Placing
import com.unrealvision.core.desk.ShellState
import com.unrealvision.core.desk.Zone
import com.unrealvision.core.input.PointerButton
import com.unrealvision.core.layout.Heading
import com.unrealvision.core.layout.Hold
import com.unrealvision.core.layout.SpaceArranger
import com.unrealvision.core.layout.SpaceLayout
import com.unrealvision.core.motion.GestureVelocity
import com.unrealvision.input.CursorEngine
import com.unrealvision.scene.GlassesScene
import com.unrealvision.scene.Grip
import com.unrealvision.scene.VdWindow
import com.unrealvision.scene.WindowController
import com.unrealvision.shell.HomeView
import com.unrealvision.ui.AppRepository
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.tan

/**
 * Runs the desktop on the glasses: what the shell shows, which way the space is turned, what the
 * pointer is over and what it holds. Where things may stand is the business of
 * [com.unrealvision.core.desk.Desk]; here the user's wishes are turned into calls to it.
 */
class Desktop(
    private val prefs: Prefs,
    private val windows: WindowController,
    private val space: SpaceController,
    private val engine: CursorEngine,
    private val host: Host,
) {
    interface Host {
        /** The scene is on the glasses, in front: the pointer is on the desktop. */
        val inScene: Boolean
        val scene: GlassesScene?

        /** Brings the scene onto the glasses, or to the front there. */
        fun showScene()

        /** The head is what points. */
        val headPointing: Boolean

        /** Something others show may have changed. */
        fun onDesktopChanged()

        /** The user turned to [window]; its app may have to be woken. */
        fun onWindowWanted(window: VdWindow)

        fun say(text: String)
    }

    private val desk = windows.desk
    private val pointer = windows.pointer
    private val shell: ShellState get() = windows.shell

    val homeShown: Boolean get() = shell.home
    val overviewShown: Boolean get() = shell.overview
    val panelShown: Boolean get() = shell.panel

    /** What the open panel is about: a window, a screen by its id, or neither: the control centre. */
    var menuWindow: VdWindow? = null
        private set
    var menuScreen = 0
        private set

    /** The window chosen so far while Alt+Tab goes through them. */
    var choice: VdWindow? = null
        private set
    private var choiceSteps = 0

    // ------------------------------------------------------------ in step with everything

    private var syncing = false
    private var again = false

    /** Windows, screens or the shell changed: brings what is seen in line with them. */
    fun onWindowsChanged() {
        if (syncing) {
            again = true
            return
        }
        syncing = true
        try {
            var rounds = 0
            do {
                again = false
                menuWindow?.let { if (it !in windows.windows) closePanel() }
                if (menuScreen != 0 && desk.screen(menuScreen) == null) closePanel()
                // With nothing there to look at Home is where the next app comes from.
                if (!shell.home && !canHideHome) windows.shell = shell.copy(home = true, overview = false)
                windows.shell = shell.copy(dockHidden = dockShouldHide())
                host.scene?.syncShell()
            } while (again && ++rounds < MOST_ROUNDS)
            host.scene?.onWindowsChanged()
        } finally {
            syncing = false
        }
        // While something is pulled about nobody else needs to know every step.
        if (held == null) host.onDesktopChanged()
    }

    /** The planes were laid out anew: the pointer stays where it points, and drawing goes on from there. */
    fun onSpaceChanged(before: SpaceLayout) {
        // What was closed or put away in the hand's grip is not there to be moved any more.
        if (held?.gone == true) letGo()
        pointer.follow(before, held != null || engine.pressed)
        configure()
        space.refresh(desk)
        host.scene?.show(space.picture)
        syncPointer()
    }

    /** Fits the space's behaviour to the settings and to what stands in it. */
    fun configure() = space.configure(windows.space, windows.displaySize, host.headPointing)

    private fun shell(next: ShellState) {
        engine.cancelGestures()
        windows.shell = next
        // Nothing may have changed for the layout while a panel shows something else now.
        onWindowsChanged()
    }

    // ------------------------------------------------------------ the pointer

    /** Moves the engine's cursor to where the pointer is. */
    private fun syncPointer() {
        if (host.inScene && (engine.x != pointer.x || engine.y != pointer.y)) engine.placeAt(pointer.x, pointer.y)
    }

    /**
     * Where a cursor moved from ([fromX], [fromY]) towards ([toX], [toY]) ends up; see
     * [CursorEngine.Host.constrainCursor].
     */
    fun constrain(fromX: Float, fromY: Float, toX: Float, toY: Float, out: FloatArray): Boolean {
        if (!host.inScene) return false
        if (held != null) {
            carry(toX - fromX, toY - fromY)
        } else if (fromX == toX && fromY == toY) {
            // Placed, not pushed.
            if (toX != pointer.x || toY != pointer.y) pointer.put(toX, toY)
        } else {
            val on = pointer.plane
            pointer.push(toX, toY, engine.pressed)
            pushed = true
            val past = if (shell.dockHidden && !engine.pressed && pointer.plane == on && pointer.over) toY - pointer.y else 0f
            pull = if (past > 0) pull + past else 0f
        }
        out[0] = pointer.x
        out[1] = pointer.y
        return true
    }

    /** How far the pointer was pushed against the lower edge of what it is on, where the dock is that stepped aside. */
    private var pull = 0f

    /** The dock was called from an edge that may be above it, and stays while the pointer is there. */
    private var called = false

    private var overKey = -1

    /** What the pointer is over is being pressed. */
    private var pressing = false

    /** The user pushed the pointer since the last frame. */
    private var pushed = false

    /** The pointer was moved: what it is over may have changed. */
    fun onPointerMoved() {
        if (!host.inScene) return
        // Let go beyond the edge of what was pressed, or behind something else, it is not on that any more.
        if (pressing && !engine.pressed) {
            pressing = false
            settlePointer()
        }
        pressing = engine.pressed
        if (held != null) return
        val key = pointer.key
        if (key != overKey) {
            overKey = key
            // Without the head to turn the view, it goes where the pointer goes.
            if (!space.stabilizing && key >= Desk.SCREENS) showInView(pointer.plane)
        }
        moveDock()
    }

    /** What is wider or higher than the view is seen by pushing the pointer along it, while there is no head to look with. */
    private fun lookAlong() {
        val moved = pushed
        pushed = false
        val hold = windows.space.planes.getOrNull(pointer.plane)?.hold ?: return
        if (space.stabilizing || hold == Hold.VIEW) return
        val at = pointer.heading
        if (hold == Hold.SHELL) space.nod = 0.0 else nodTo(at)
        if (moved && pointer.over && hold == Hold.SPACE) turnBy(SpaceArranger.turnToShow(at.around, SIGHT, halfView))
    }

    /** Up and down the view goes only as far as it takes to see [aim], and is level again as soon as that is seen from there. */
    private fun nodTo(aim: Heading) {
        space.nod = SpaceArranger.turnToShow(atan2(aim.rise, cos(aim.around)), SIGHT, halfHeight)
    }

    /**
     * The button is about to go down. Returns true when that is used up here: beside an open
     * panel it closes that and does nothing else, and in the air there is nothing to press.
     */
    fun press(): Boolean {
        if (!host.inScene) return false
        settlePointer()
        val key = pointer.key
        if (shell.panel && key != Desk.PANEL && key != Desk.DOCK && key != Desk.TOAST) {
            hidePanel()
            return true
        }
        if (key >= 0) return false
        if (shell.overview) toggleOverview()
        return true
    }

    /**
     * Another button than the first: apps have menus of their own for it, what is ours
     * has the window's or the screen's. True when it was used up here.
     */
    fun pressOther(button: PointerButton): Boolean {
        settlePointer()
        val x = pointer.x
        val y = pointer.y
        if (pointer.key < Desk.SCREENS || shell.overview) return true
        val window = desk.windowAt(x, y)
        if (window != null && desk.contentRect(window).contains(x, y)) return false
        if (button == PointerButton.SECONDARY) {
            if (window != null) openWindowMenu(window) else desk.screenOnPlane(pointer.plane)?.let { openScreenMenu(it.id) }
        }
        return true
    }

    /** What is about to be pressed is what is seen under the pointer, though the head turned since that was moved. */
    private fun settlePointer() {
        if (held != null || engine.pressed) return
        pointer.settle()
        syncPointer()
    }

    /** There is something under the pointer that can be pointed at. */
    val pointing: Boolean get() = pointer.over

    /** Puts the pointer onto what is in front: Home, or the window in use. */
    fun pointAtFront() {
        val window = windows.focused
        val rect = when {
            shell.home -> windows.planeRect(windows.shellPlane(Desk.HOME))
            window != null && window.slot >= 0 -> desk.contentRect(window)
            else -> desk.screens.minByOrNull { abs(it.yaw - desk.frontYaw) }?.let { desk.screenRect(it) }
                ?: windows.planeRect(windows.shellPlane(Desk.DOCK))
        }
        pointer.put(rect.centerX.toFloat(), rect.centerY.toFloat())
        // An open panel may be before it.
        pointer.settle()
        overKey = pointer.key
        syncPointer()
    }

    /** Puts the pointer onto what the user looks at, when it was left somewhere out of sight. */
    fun fetchPointer() {
        if (!host.inScene || !space.stabilizing || held != null || engine.pressed) return
        if (space.visible(windows.space, pointer.plane) || space.facing < 0) return
        val rect = windows.planeRect(space.facing)
        val aim = windows.space.spotSeen(space.facing, space.gaze)
        pointer.put(space.facing, aim?.first ?: rect.centerX.toFloat(), aim?.second ?: rect.centerY.toFloat())
        syncPointer()
    }

    /** The head points at ([x], [y]) of plane [plane]. */
    fun gaze(plane: Int, x: Float, y: Float) {
        if (held != null) {
            followGaze()
            return
        }
        // What is pressed keeps the pointer, also when the head looks past its edge at something else.
        val beyond = if (engine.pressed && plane != pointer.plane) windows.space.spotSeen(pointer.plane, space.gaze) else null
        if (beyond != null) pointer.push(beyond.first, beyond.second, pressed = true) else pointer.put(plane, x, y)
        // A look past the lower edge is what a push against it is.
        val past = windows.space.spotSeen(plane, space.gaze)?.let { it.second > windows.space.rect(plane).bottom } == true
        if (shell.dockHidden && desk.callsDock(if (past) -1 else plane, space.gaze)) callDock()
        engine.moveTo(pointer.x, pointer.y)
    }

    // ------------------------------------------------------------ what is shown

    /** There is something behind Home to go back to. */
    val canHideHome: Boolean get() = windows.windows.any { !it.minimized } || desk.screens.isNotEmpty()

    fun showHome(on: Boolean) {
        val next = on || !canHideHome
        if (shell.home == next && !shell.overview && !shell.panel) return
        closePanel()
        shell(shell.copy(home = next, overview = false, panel = false))
        pointAtFront()
    }

    /** Home, opened on [tab]. */
    fun openHome(tab: HomeView.Tab) {
        HomeView.openNext(tab)
        closePanel()
        shell(shell.copy(home = true, overview = false, panel = false))
        if (!host.inScene) host.showScene() else host.scene?.syncHome()
        pointAtFront()
    }

    fun toggleOverview() {
        if (windows.windows.size < 2 && !shell.overview) return
        choice = null
        closePanel()
        shell(shell.copy(overview = !shell.overview, home = false, panel = false))
        pointAtFront()
    }

    fun toggleControls() {
        val open = !(shell.panel && menuWindow == null && menuScreen == 0)
        menuWindow = null
        menuScreen = 0
        shell(shell.copy(panel = open))
    }

    fun openWindowMenu(window: VdWindow) {
        if (window !in windows.windows) return
        windows.focus(window)
        menuScreen = 0
        menuWindow = window
        openPanel()
    }

    fun openScreenMenu(id: Int) {
        if (desk.screen(id) == null) return
        menuWindow = null
        menuScreen = id
        openPanel()
    }

    private fun openPanel() {
        shell(shell.copy(panel = true))
        val rect = windows.planeRect(windows.shellPlane(Desk.PANEL))
        pointer.put(rect.centerX.toFloat(), rect.top + rect.height * 0.3f)
        syncPointer()
    }

    private fun closePanel() {
        menuWindow = null
        menuScreen = 0
        if (shell.panel) windows.shell = shell.copy(panel = false)
    }

    fun hidePanel() {
        if (!shell.panel) return
        closePanel()
        engine.cancelGestures()
        // The pointer does not stay behind where the panel was.
        if (!pointer.over) pointAtFront()
    }

    /**
     * The dock leaves its place to what reaches down there, a large window or one that fills the
     * view, until the pointer goes to the lower edge or is pushed against it; then it stays until
     * the pointer is above it.
     */
    private fun dockShouldHide(): Boolean = when {
        shell.home || shell.overview || shell.panel -> false
        windows.windows.all { it.minimized } -> false
        // What is put down there is not taken out of the hand by the dock.
        held != null -> desk.dockInTheWay
        pointer.key == Desk.DOCK || called && atLowerEdge -> false
        else -> desk.dockInTheWay && !desk.callsDock(pointer.plane, pointer.heading)
    }

    /** The pointer is as far down as what it is on goes, or almost. */
    private val atLowerEdge: Boolean get() = windows.space.rect(pointer.plane).bottom - pointer.y < desk.metrics.margin

    private fun callDock() {
        called = true
        windows.shell = shell.copy(dockHidden = false)
    }

    private fun moveDock() {
        if (pointer.key != Desk.DOCK && !atLowerEdge) called = false
        val hide = dockShouldHide()
        if (shell.dockHidden != hide) windows.shell = shell.copy(dockHidden = hide)
    }

    // ------------------------------------------------------------ turning

    /** Straight ahead is what the head looks at now, and the window in use stands there. */
    fun recenter() {
        space.recenter()
        val window = windows.focused
        if (!shell.home && window != null && !window.pinned) {
            turnTo(desk.screenOf(window)?.yaw ?: window.yaw)
        } else if (desk.screens.isNotEmpty() || windows.windows.isNotEmpty()) {
            turnTo(0.0)
        }
        pointAtFront()
    }

    /** Turns the space until direction [yaw] of it lies where the user looks. */
    private fun turnTo(yaw: Double) {
        val target = yaw - if (space.stabilizing) space.lookYaw else 0.0
        if (desk.frontYaw == target) return
        windows.change(commit = false) {
            frontYaw = target
            layOut()
        }
    }

    /** Turns the space only as far as it takes to have plane [index] wholly in view. */
    private fun showInView(index: Int) {
        if (shell.home || shell.overview) return
        val layout = windows.space
        if (index !in 0 until layout.count || layout.planes[index].attached) return
        turnBy(SpaceArranger.turnToShow(layout.relativeYaw(index), layout.halfWidth(index), halfView))
    }

    /** Half of what is seen from side to side, as an angle. */
    private val halfView: Double get() = atan(windows.displaySize.width / 2.0 / windows.space.focal)

    /** The same from top to bottom. */
    private val halfHeight: Double get() = atan(windows.displaySize.height / 2.0 / windows.space.focal)

    private fun turnBy(turn: Double) {
        if (turn == 0.0) return
        windows.change(commit = false) {
            frontYaw += turn
            layOut()
        }
    }

    /** Makes sure the user sees [window]: turns it into view, or tells where it is when things stand still. */
    private fun present(window: VdWindow) {
        if (window.pinned) return
        val index = desk.planeOf(window)
        val yaw = desk.screenOf(window)?.yaw ?: window.yaw
        if (space.stabilizing) {
            if (space.visible(windows.space, index)) return
            if (prefs.stabilization == Stabilization.FIXED) {
                val side = if (yaw - desk.frontYaw - space.lookYaw > 0) "справа" else "слева"
                host.say("«${window.title}» $side от вас")
                return
            }
        }
        turnTo(yaw)
    }

    fun turnToScreen(id: Int) {
        desk.screen(id)?.let { turnTo(it.yaw) }
    }

    /** Looks at the screen or window on the left (-1) or right (+1) of what is in view. */
    fun look(step: Int) {
        val now = desk.frontYaw + if (space.stabilizing) space.lookYaw else 0.0
        val places = (desk.screens.map { it.yaw } + windows.windows.filter { it.screen == 0 && !it.minimized && !it.pinned }.map { it.yaw })
            .filter { if (step > 0) it > now + NEXT_ANGLE else it < now - NEXT_ANGLE }
        val next = (if (step > 0) places.minOrNull() else places.maxOrNull()) ?: return
        turnTo(next)
        val window = windows.windows.lastOrNull { !it.minimized && !it.pinned && (desk.screenOf(it)?.yaw ?: it.yaw) == next }
        if (window != null) windows.focus(window)
        pointAtFront()
    }

    // ------------------------------------------------------------ windows

    /** Where the user looks, for what is opened there. */
    val lookYaw: Double get() = if (space.stabilizing) space.lookYaw else 0.0
    val lookPitch: Double get() = if (space.stabilizing) space.lookPitch else 0.0

    /** Goes to [window]: takes it out of the dock, to the top and into view. */
    fun activate(window: VdWindow) {
        if (window !in windows.windows) return
        choice = null
        windows.change {
            if (window.minimized) setMinimized(window, false)
            focus(window)
        }
        closePanel()
        shell(shell.copy(home = false, overview = false, panel = false))
        host.onWindowWanted(window)
        present(window)
        pointAtFront()
    }

    /** A click in the dock: goes to the window, or puts it away when it is the one in use. */
    fun toggle(window: VdWindow) {
        if (window === windows.focused && !window.minimized && !shell.home && !shell.overview) minimize(window) else activate(window)
    }

    fun minimize(window: VdWindow) {
        windows.change { setMinimized(window, true) }
        if (shell.home) pointAtFront()
    }

    /** [window] fills the view or its screen, or takes its size again. */
    fun toggleFill(window: VdWindow) {
        windows.change { toggleFill(window) }
        if (window.screen == 0) turnTo(window.yaw)
        pointAtFront()
    }

    fun togglePin(window: VdWindow) {
        windows.change { pin(window, !window.pinned) }
        pointAtFront()
    }

    fun setZone(window: VdWindow, zone: Zone) = windows.change { setZone(window, zone) }

    fun setSize(window: VdWindow, width: Int, height: Int, zoom: Double = 1.0) {
        windows.change { setSize(window, width, height, zoom) }
        if (window.screen == 0) turnTo(window.yaw)
    }

    /** Sends [window] in a [direction], as Win and an arrow key do. */
    fun send(window: VdWindow, direction: Direction) {
        windows.change { send(window, direction) }
        if (window in windows.windows && !window.minimized) present(window)
        pointAtFront()
    }

    fun toNextScreen(window: VdWindow, step: Int = 1) {
        windows.change { toNextScreen(window, step) }
        present(window)
        pointAtFront()
    }

    fun toSpace(window: VdWindow) {
        windows.change { toSpace(window) }
        present(window)
        pointAtFront()
    }

    fun tidy() {
        windows.change { tidy() }
        windows.focused?.let { present(it) }
    }

    /** The next (+1) or previous (-1) window by last use, at once. */
    fun step(direction: Int) {
        desk.recent(direction)?.let { activate(it) }
    }

    /** Alt+Tab: shows all windows and moves the choice on; [commitChoice] takes it. */
    fun stepChoice(direction: Int) {
        if (windows.windows.size < 2) return
        if (choice == null) choiceSteps = 0
        choiceSteps += direction
        choice = desk.recent(choiceSteps)
        if (!shell.overview) shell(shell.copy(overview = true, home = false, panel = false)) else host.scene?.onWindowsChanged()
    }

    fun commitChoice() {
        val window = choice ?: return
        activate(window)
    }

    // ------------------------------------------------------------ screens

    fun apply(preset: DeskPreset) {
        windows.change {
            frontYaw = 0.0
            apply(preset)
        }
        prefs.screensOffered = true
        // Everything stands around the front now, so that is where to look.
        if (space.stabilizing) space.recenter()
        if (shell.home && canHideHome) showHome(false) else pointAtFront()
    }

    fun addScreen() {
        val added = windows.change { addScreen(lookYaw) }
        prefs.screensOffered = true
        if (added == null) host.say("Экранов может быть не больше ${DeskScreen.MAX}") else turnTo(added.yaw)
    }

    fun removeScreen(id: Int) = windows.change { removeScreen(id) }

    fun reshape(id: Int, size: Size) {
        val screen = desk.screen(id) ?: return
        windows.change { resize(screen.resized(size)) }
    }

    /**
     * What the dock shows, from left to right: the packages of the apps that are kept there, open or
     * not, and the other open windows in the order they were opened.
     */
    val dock: Pair<List<String>, List<VdWindow>>
        get() {
            val kept = prefs.dockApps.ifEmpty { prefs.recentApps.take(4) }.filter { AppRepository.find(it) != null }.take(DOCK_KEPT)
            return kept to windows.windows.filter { it.packageName !in kept && (it.remote || it.packageName != null) }.sortedBy { it.key }
        }

    fun keepInDock(packageName: String, keep: Boolean) {
        // The first choice starts from what the dock showed by itself.
        val now = prefs.dockApps.ifEmpty { prefs.recentApps.take(4) }
        prefs.dockApps = if (keep) now + packageName else now.filter { it != packageName }
    }

    // ------------------------------------------------------------ in the pointer's hand

    /** A window or a screen while the pointer's button holds it. */
    private inner class Held(val window: VdWindow?, val screen: DeskScreen?, val grip: Grip) {
        val scale = windows.space.planes[pointer.plane].scale / windows.space.focal

        /** Where the pointer aims, and how far that is from where it took hold, in pixels of the thing. */
        val from = pointer.heading
        var aim = from
        val dx: Float get() = ((aim.around - from.around) / scale).toFloat()
        val dy: Float get() = ((from.rise - aim.rise) / scale).toFloat()

        /** The spot of the thing it is held at, from its upper left corner. */
        var px = 0f
        var py = 0f
        val frame: IRect = window?.bounds ?: screen?.let { desk.screenRect(it) } ?: IRect(0, 0, 0, 0)
        val loose = window?.let { desk.frameOnScreen(it) }
        val corner = windows.space.heading(pointer.plane, frame.left.toFloat(), frame.top.toFloat())
        val zone = window?.zone
        val gaze = space.gaze
        var moved = false
        var changed = false
        val around = GestureVelocity()
        val rise = GestureVelocity()

        /** It is moved about in the view, not in the space. */
        val pinned: Boolean get() = window?.pinned == true

        /** It is not on the desktop any more, or out of sight. */
        val gone: Boolean get() = if (window != null) window !in windows.windows || window.minimized else screen != null && desk.screen(screen.id) == null

        init {
            px = pointer.x - frame.left
            py = pointer.y - frame.top
        }
    }

    private var held: Held? = null
    val holding: Boolean get() = held != null

    fun holdWindow(window: VdWindow, grip: Grip) {
        if (window !in windows.windows) return
        windows.focus(window)
        // A finger that scrolls or only taps there takes hold of nothing.
        if (!engine.pressed) return
        held = Held(window, null, grip)
        if (grip == Grip.MOVE && window.screen == 0) space.heldPlane = Desk.WINDOWS + window.key
    }

    fun holdScreen(id: Int, grip: Grip) {
        val screen = desk.screen(id) ?: return
        if (!engine.pressed) return
        held = Held(null, screen, grip)
        if (grip == Grip.MOVE) space.heldPlane = Desk.SCREENS + id
    }

    /** The pointer was pushed by ([dx], [dy]) while it holds something: noted, and carried out with the next frame. */
    private fun carry(dx: Float, dy: Float) {
        val h = held ?: return
        if (dx == 0f && dy == 0f) return
        var around = h.aim.around + dx * h.scale
        var rise = h.aim.rise - dy * h.scale
        if (h.grip == Grip.MOVE && !space.stabilizing) {
            // Nobody can look after what is carried out of the picture: the view goes along, except with what is pinned to it.
            around = around.coerceIn(minOf(-halfView, h.aim.around), maxOf(halfView, h.aim.around))
            val low = tan(if (h.pinned) space.nod - halfHeight else -Desk.MAX_PITCH) * cos(around)
            val high = tan(if (h.pinned) space.nod + halfHeight else Desk.MAX_PITCH) * cos(around)
            rise = rise.coerceIn(minOf(low, h.aim.rise), maxOf(high, h.aim.rise))
        }
        h.aim = Heading(around, rise)
        h.changed = true
    }

    private fun followGaze() {
        val h = held ?: return
        val gaze = space.gaze
        val aim = Heading(h.from.around + gaze.around - h.gaze.around, h.from.rise + gaze.rise - h.gaze.rise)
        if (aim == h.aim) return
        h.aim = aim
        h.changed = true
    }

    /** Which way the dock stood when it was last asked whether it is in the way. */
    private var dockAt = 0.0

    /** Lets what is held follow the pointer; once per frame, [dt] seconds after the last. */
    fun frame(dt: Double = 0.0) {
        if (pull > DOCK_PULL) {
            pull = 0f
            callDock()
        }
        if (abs(desk.shellYaw - dockAt) > DOCK_TURN) {
            // It went along with the head, and stands before something else now.
            dockAt = desk.shellYaw
            moveDock()
        }
        val h = held ?: return lookAlong()
        if (h.moved && h.grip == Grip.MOVE && !h.pinned && !space.stabilizing) {
            turnAlong(h, dt)
            nodTo(h.aim)
        }
        if (!h.changed) return
        h.changed = false
        val now = SystemClock.uptimeMillis()
        h.around.add(now, h.aim.around)
        h.rise.add(now, h.aim.rise)
        if (!h.moved) {
            // A hand is never quite still when it presses.
            if (hypot(h.dx, h.dy) < SLOP_DP * windows.uiDensity) return
            h.moved = true
        }
        if (h.window != null) pull(h, h.window) else h.screen?.let { pull(h, it) }
        syncPointer()
    }

    /** Without the head to turn the view, it goes along when something is carried to its edge. */
    private fun turnAlong(h: Held, dt: Double) {
        val over = abs(h.aim.around) - halfView * EDGE_SHARE
        if (over <= 0) return
        val turn = kotlin.math.sign(h.aim.around) * (over * EDGE_PULL).coerceAtMost(EDGE_SPEED) * dt
        if (abs(desk.frontYaw + turn) > Desk.MAX_YAW) return
        desk.frontYaw += turn
        // The hand stays where it is seen; the space moves under it.
        h.changed = true
    }

    private fun pull(h: Held, window: VdWindow) {
        when {
            h.grip == Grip.MOVE -> {
                windows.change(commit = false) {
                    if (window.screen != 0 || window.fills) {
                        val (x, y) = lift(window, pointer.x, pointer.y)
                        val frame = layout.rect(window.slot)
                        h.px = x - frame.left
                        h.py = y - frame.top
                        space.heldPlane = Desk.WINDOWS + window.key
                    }
                    aim(window, h.aim, h.px, h.py)
                    layOut()
                }
                host.scene?.showSnap(window, if (window.pinned) null else desk.targetAt(h.aim))
                pointer.put(window.slot, window.bounds.left + h.px, window.bounds.top + h.py)
            }
            window.screen == 0 -> {
                windows.change(commit = false) {
                    setSize(window, h.frame.width + h.dx.toInt(), h.frame.height - metrics.handle + h.dy.toInt(), window.zoom)
                    // The upper left corner stays where it is.
                    if (!window.pinned) aim(window, h.corner, 0f, 0f)
                    layOut()
                }
                pointer.put(window.slot, window.bounds.right - (h.frame.width - h.px), window.bounds.bottom - (h.frame.height - h.py))
            }
            h.zone != null -> {
                val screen = desk.screenOf(window) ?: return
                val side = when (h.grip) {
                    Grip.LEFT -> Direction.LEFT to h.zone.left + h.dx / screen.width
                    Grip.RIGHT -> Direction.RIGHT to h.zone.right + h.dx / screen.width
                    Grip.TOP -> Direction.UP to h.zone.top + h.dy / screen.height
                    else -> Direction.DOWN to h.zone.bottom + h.dy / screen.height
                }
                windows.change(commit = false) { moveDivider(window, side.first, side.second) }
                followEdge(h, window)
            }
            h.loose != null -> {
                val dx = h.dx.toInt()
                val dy = h.dy.toInt()
                val left = h.grip == Grip.LEFT || h.grip == Grip.LEFT_CORNER
                val right = h.grip == Grip.RIGHT || h.grip == Grip.CORNER
                val low = h.grip != Grip.LEFT && h.grip != Grip.RIGHT
                val start = h.loose
                windows.change(commit = false) {
                    setLoose(
                        window,
                        IRect(
                            if (left) (start.left + dx).coerceAtMost(start.right - Desk.MIN_WINDOW) else start.left, start.top,
                            if (right) (start.right + dx).coerceAtLeast(start.left + Desk.MIN_WINDOW) else start.right,
                            if (low) start.bottom + dy else start.bottom,
                        ),
                    )
                }
                followEdge(h, window)
            }
        }
    }

    /** The pointer stays as far from the edge it pulls as it was. */
    private fun followEdge(h: Held, window: VdWindow) {
        val b = window.bounds
        val x = when (h.grip) {
            Grip.LEFT, Grip.LEFT_CORNER -> b.left + h.px
            Grip.RIGHT, Grip.CORNER -> b.right - (h.frame.width - h.px)
            else -> b.left + h.px
        }
        val y = when (h.grip) {
            Grip.TOP -> b.top + h.py
            Grip.BOTTOM, Grip.CORNER, Grip.LEFT_CORNER -> b.bottom - (h.frame.height - h.py)
            else -> b.top + h.py
        }
        pointer.put(window.slot, x, y)
    }

    private fun pull(h: Held, from: DeskScreen) {
        val screen = desk.screen(from.id) ?: return
        if (h.grip == Grip.MOVE) {
            windows.change(commit = false) { change(aimed(screen, h.aim, h.px, h.py)) }
            val plane = desk.planeOf(screen)
            val rect = windows.planeRect(plane)
            pointer.put(plane, rect.left + h.px, rect.top + h.py)
            return
        }
        val wanted = DeskShape.snap(Size(from.width + h.dx.toInt(), from.height + h.dy.toInt()), (SHAPE_REACH_DP * windows.uiDensity).toInt())
        windows.change(commit = false) { change(aimed(screen.resized(wanted), h.corner, 0f, 0f)) }
        val plane = desk.planeOf(screen)
        val rect = windows.planeRect(plane)
        pointer.put(plane, rect.right - (h.frame.width - h.px), rect.bottom - (h.frame.height + desk.metrics.handle - h.py))
    }

    private fun letGo() {
        held = null
        space.heldPlane = -1
        host.scene?.showSnap(null, null)
    }

    /** Lets go of what is held; returns whether it was moved at all. */
    fun drop(): Boolean {
        val h = held ?: return false
        h.changed = true
        frame()
        letGo()
        if (!h.moved) return false
        if (h.grip == Grip.MOVE) {
            // Thrown, it lands where it was going, and close to a neighbour neatly beside that.
            val now = SystemClock.uptimeMillis()
            val throwX = GestureVelocity.glide(h.around.velocity(now)).coerceIn(-THROW, THROW)
            val throwY = GestureVelocity.glide(h.rise.velocity(now)).coerceIn(-THROW, THROW)
            val window = h.window
            val screen = h.screen?.let { desk.screen(it.id) }
            windows.change {
                if (window != null && !window.pinned) {
                    val target = targetAt(h.aim)
                    if (target != null) {
                        putOnScreen(window, target.screen.id, target.zone, target.x, target.y, h.px, h.py)
                    } else {
                        land(window)
                        val away = metrics.focal / metrics.seen / window.zoom
                        val (yaw, pitch) = magnet(
                            window.yaw + throwX, (window.pitch ?: 0.0) + throwY,
                            Placing.angle(window.width.toDouble(), away) / 2, Placing.angle(window.height + metrics.handle.toDouble(), away) / 2, window,
                        )
                        window.yaw = yaw.coerceIn(-Desk.MAX_YAW, Desk.MAX_YAW)
                        window.pitch = pitch.coerceIn(-Desk.MAX_PITCH, Desk.MAX_PITCH)
                    }
                } else if (screen != null) {
                    val away = metrics.focal / metrics.seen / screen.zoom
                    val (yaw, pitch) = magnet(
                        screen.yaw + throwX, screen.pitch + throwY,
                        Placing.angle(screen.width.toDouble(), away) / 2, Placing.angle(screen.height + metrics.handle.toDouble(), away) / 2, screen,
                    )
                    change(screen.copy(yaw = yaw.coerceIn(-Desk.MAX_YAW, Desk.MAX_YAW), pitch = pitch.coerceIn(-Desk.MAX_PITCH, Desk.MAX_PITCH)))
                }
                layOut()
            }
        } else {
            windows.settle()
        }
        host.onDesktopChanged()
        return true
    }

    private companion object {
        /** So often the shell may change itself while it is brought in line. */
        const val MOST_ROUNDS = 4

        /** As many kept apps as the dock has room for. */
        const val DOCK_KEPT = 6

        /** The pointer's tremble while a button is pressed, dp. */
        const val SLOP_DP = 3f
        const val SHAPE_REACH_DP = 14f

        // Where in the half view turning begins while something is carried, and how fast it gets.
        const val EDGE_SHARE = 0.72
        const val EDGE_PULL = 6.0
        const val EDGE_SPEED = 0.9

        /** A push against the lower edge that means the dock and not only what is at that edge, pixels. */
        const val DOCK_PULL = 60f

        /** After so much of a turn the dock is asked anew whether it is in the way, radians. */
        const val DOCK_TURN = 0.03

        /** This much around the pointer stays in the picture, radians. */
        val SIGHT = Math.toRadians(0.4)

        /** The furthest a thing lands from where it was let go. */
        val THROW = Math.toRadians(8.0)
        val NEXT_ANGLE = Math.toRadians(4.0)
    }
}
