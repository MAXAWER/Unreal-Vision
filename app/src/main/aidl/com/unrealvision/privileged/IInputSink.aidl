package com.unrealvision.privileged;

/** Where the helper sends what mice and gamepads report. Implemented by the app. */
oneway interface IInputSink {
    /**
     * A device is being read; [getevent] describes it in getevent's own lines. [grabbed]: Android
     * hears nothing of it. Sent again under the same number when only that has changed.
     */
    void attached(int node, String getevent, boolean grabbed);
    void detached(int node);
    /** One report of the device: pairs of (type << 16 | code) and value. */
    void frame(int node, long timeNanos, in int[] idsAndValues);
    /** Reports were lost; whatever was held down may not be any more. */
    void dropped(int node);
    /** Something worth a line in the journal the user can copy. */
    void journal(String line);
}
