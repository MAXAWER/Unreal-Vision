package com.unrealvision.privileged;

/** What becomes of the phone's power button while the helper looks after it. */
oneway interface IPowerKeyListener {
    /**
     * [event] is one of PowerKey's names; [dark] counts only for "panel", which says that the
     * button switched the phone's screen. [text] is for the journal.
     */
    void onPowerKey(String event, boolean dark, String text);
}
