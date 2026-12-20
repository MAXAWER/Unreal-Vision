package com.unrealvision.privileged;

import android.content.Intent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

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
     * phone panel back on, releases its virtual displays and exits.
     */
    void attachClient(IBinder token) = 3;

    /** Creates a virtual display rendering into [surface] (may be null). Returns its id, or -1. */
    int createVirtualDisplay(String name, int width, int height, int dpi, in Surface surface,
            float refreshRate, boolean destroyContentOnRemoval) = 10;
    void setVirtualDisplaySurface(int displayId, in Surface surface) = 11;
    void resizeVirtualDisplay(int displayId, int width, int height, int dpi) = 12;
    void releaseVirtualDisplay(int displayId) = 13;
    void releaseAllVirtualDisplays() = 14;
    /** policy: 0 = keyboard on that display, 1 = keyboard on the phone, 2 = hidden. */
    void setDisplayImePolicy(int displayId, int policy) = 15;

    /** Injected in call order; the events are delivered to [displayId]. */
    oneway void injectMotion(in MotionEvent event, int displayId) = 20;
    oneway void injectKey(in KeyEvent event, int displayId) = 21;
    /**
     * Moves key focus to the top task of [displayId]. Returns false when this Android version
     * offers no way to do that from here.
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

    /** Starts an activity on [displayId] as the shell user. Returns true when it was accepted. */
    boolean startActivityOnDisplay(in Intent intent, int displayId) = 40;
    void forceStopPackage(String packageName) = 41;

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
}
