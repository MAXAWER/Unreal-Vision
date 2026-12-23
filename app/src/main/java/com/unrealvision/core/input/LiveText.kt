package com.unrealvision.core.input

/**
 * Text that is typed on the phone and appears in a window on the glasses while it is typed. The
 * window only knows "erase one" and "add this", so what the phone's keyboard did to its own field
 * (a correction, a word completed) is told in these two.
 */
class LiveText {
    /** What the window has got so far. */
    var sent = ""
        private set

    /** [erase] characters go from the end, then [add] is put there. */
    data class Edit(val erase: Int, val add: String) {
        val isNothing: Boolean get() = erase == 0 && add.isEmpty()
    }

    /** What brings the window from what it has to [text]. */
    fun change(text: String): Edit {
        var same = 0
        val most = minOf(sent.length, text.length)
        while (same < most && sent[same] == text[same]) same++
        // A picture made of two halves is erased as one, so it is not cut in the middle.
        if (same > 0 && Character.isHighSurrogate(text.getOrElse(same - 1) { ' ' })) same--
        val gone = sent.substring(same)
        sent = text
        return Edit(gone.codePointCount(0, gone.length), text.substring(same))
    }

    /** The window has been given something else, a line's end for one: a new text begins. */
    fun clear() {
        sent = ""
    }

    companion object {
        /**
         * Whether to pass on what was typed at once, or to wait for a moment: a whole word goes
         * over in one piece, letter by letter would be as many pieces.
         */
        fun endsWord(text: String): Boolean = text.isEmpty() || !text.last().isLetterOrDigit()
    }
}
