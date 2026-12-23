package com.unrealvision.privileged;

import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import com.unrealvision.privileged.IInputSink;
import com.unrealvision.privileged.IPowerKeyListener;
import com.unrealvision.privileged.ITaskWatcher;

/**
 * Operations that need shell (adb) privileges. The implementation runs in a separate process
 * started by Shizuku with uid 2000 (or 0 on rooted devices).
 */
interface IPrivilegedService {
    /** Reserved by Shizuku: asks the service process to exit. */
    void destroy() = 16777114;

    int getVersion() = 1;
    int getUid() = 2;

    /**
     * Hands the service a token owned by the app. When the app process dies the service puts the
     * phone panel back on and keeps the virtual displays, dark, for as long as [keepSession] said.
     */
    void attachClient(IBinder token) = 3;

    /**
     * How to deal with the app's process dying: keep its displays and their apps for
     * [keepSeconds], then close them (with the apps if [closeApps]); [revive]: a session runs,
     * start the app again when it dies. The same time counts for displays parked by the app.
     */
    void keepSession(boolean revive, int keepSeconds, boolean closeApps) = 4;

    /** Creates a virtual display rendering into [surface] (may be null). Returns its id, or -1. */
    int createVirtualDisplay(String name, int width, int height, int dpi, in Surface surface,
            float refreshRate, boolean destroyContentOnRemoval) = 10;
    void setVirtualDisplaySurface(int displayId, in Surface surface) = 11;
    void resizeVirtualDisplay(int displayId, int width, int height, int dpi) = 12;
    void releaseVirtualDisplay(int displayId) = 13;
    void releaseAllVirtualDisplays() = 14;
    /** policy: 0 = keyboard on that display, 1 = keyboard on the phone, 2 = hidden. */
    void setDisplayImePolicy(int displayId, int policy) = 15;
    /** The virtual displays that exist, one line each: id, name, width, height, dpi (tab separated). */
    List<String> listVirtualDisplays() = 16;
    /** Takes a display away; its apps are closed with it, or move to the phone's screen. */
    void closeVirtualDisplay(int displayId, boolean closeApps) = 17;
    /** Turns every display dark (its apps stop, as behind a screen that is off) and keeps it. */
    void parkVirtualDisplays() = 18;

    /** Injected in call order; the events are delivered to [displayId]. */
    oneway void injectMotion(in MotionEvent event, int displayId) = 20;
    oneway void injectKey(in KeyEvent event, int displayId) = 21;
    /**
     * Moves key focus to the top task of [displayId]. Returns false when nothing could be asked
     * of Android; true does not say that it obeyed.
     */
    boolean focusDisplay(int displayId) = 22;

    /** Switches the phone's own panel off or on without putting the device to sleep. */
    boolean setPhonePanelPower(boolean on) = 30;
    boolean isPhonePanelOff() = 31;
    /**
     * The device went to sleep, which hands the panel back to Android: it comes on by itself at
     * wake-up, and must not be powered up by the service any more.
     */
    void forgetPhonePanelOff() = 32;
    /**
     * Takes the phone's power button: a short press switches only the phone's screen. Ends by
     * itself with the app, with the helper and when the glasses stay away. [settingAllowed]: where
     * the button cannot be taken, Android's own setting for it may be replaced for the time being.
     */
    void startPowerKey(IPowerKeyListener listener, boolean settingAllowed) = 33;
    void stopPowerKey(String reason) = 34;
    /** Keeps Android from seeing touches on the phone, for as long as its screen is dark. */
    void lockTouch(boolean on) = 35;
    /** How awake the phone is and what SurfaceFlinger says about the panels; see PanelReport. */
    String panelReport() = 36;
    /**
     * From now on a dark screen keeps its power: the app draws black, and the panel is only
     * switched as far as the button and the touch lock are concerned.
     */
    void keepPanelPowered(boolean on) = 37;

    /** Starts an activity on [displayId] as the shell user. Returns true when it was accepted. */
    boolean startActivityOnDisplay(in Intent intent, int displayId) = 40;
    void forceStopPackage(String packageName) = 41;
    /** Running and recent tasks, one line each as core.workspace.TaskLine writes it. */
    List<String> listTasks() = 42;
    /** Brings a running or recent task to [displayId], with what it was doing. */
    boolean bringTask(int taskId, int displayId) = 43;
    /** Lets the app open the glasses without Android asking, now and every time they are plugged in. */
    boolean allowUsb(in UsbDevice device) = 44;
    /** Tells [watcher] whenever a task came, went, moved or changed; null ends it. */
    oneway void watchTasks(ITaskWatcher watcher) = 45;

    /** Runs a shell command and returns its combined output. */
    String exec(String command) = 50;

    /**
     * Like createVirtualDisplay, on a virtual device whose gyroscope, accelerometer and rotation
     * vectors are fed by sendHeadSample (experimental). Returns the display's id, or -1.
     */
    int createSensorDisplay(String name, int width, int height, int dpi, in Surface surface,
            float refreshRate, boolean destroyContentOnRemoval) = 60;
    /** Orientation in Android's world frame, rates (rad/s) and acceleration (m/s²) of the head. */
    oneway void sendHeadSample(float qx, float qy, float qz, float qw, float gx, float gy, float gz,
            float ax, float ay, float az, long timestampNanos) = 61;
    /** How the last attempt at a sensor display went, for the user. */
    String sensorStatus() = 62;

    /**
     * Reads external mice (1) and gamepads (2) instead of Android and reports them to [sink].
     * 0 or a null sink hands all of them back.
     */
    oneway void readInput(IInputSink sink, int kinds) = 70;
    /** Hands one device to Android and only listens (a game has the gamepad), or takes it back. */
    oneway void setNodeGrabbed(int node, boolean grabbed) = 71;
    /** Android's list of devices changed: look again, in case the folder cannot be watched. */
    oneway void rescanInput() = 72;
}
