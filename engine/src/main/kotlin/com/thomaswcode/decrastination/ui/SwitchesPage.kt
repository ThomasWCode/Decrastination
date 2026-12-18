package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.views.SwitchesView

/** The switches' words (D-189, Q210), the phone's and the website's alike. */
object SwitchesPage {
    const val TITLE = "Switches"
    const val SAYS = "Claude, the box and R2: on or off, so nothing more is spent"

    const val CLAUDE = "Claude"
    const val CLAUDE_NOTE = "Off, nothing is sent to Claude, and your PC is given no jobs: the rules do what they can."

    const val BOX = "The box awake"
    const val BOX_NOTE = "Asleep, the box does nothing and answers only here, to be woken: what you change waits on the phone till then. " +
        "Claude's off while it sleeps, whatever its switch says."

    const val R2 = "Copies to R2"
    const val R2_NOTE = "Off, Litestream stops within three minutes. Till it's on again, what changes is copied off the box only by the nightly file " +
        "to B2, and not at all while the box sleeps."

    const val ALL_OFF = "Switch everything off"

    const val RUNNING = "Asking Claude now"
    const val FINISHING = "Let finish: once they're done, nothing more is sent."

    const val ASK_TITLE = "Claude's busy"
    const val ASK_TEXT = "Cut it off stops new calls. Calls already sent are paid for and can still return. " +
        "Your PC checks every ten seconds while connected. Wait for it to confirm the stop. " +
        "A task you requested may have made changes already. Its step history may be incomplete. It won't run again. " +
        "Other jobs can retry once Claude is on. Let it finish allows current work to finish without starting anything new."
    const val CUT = "Cut it off"
    const val FINISH = "Let it finish"
    const val KEEP = "Don't switch"

    /** Said where the switches can't be had. */
    const val UNREACHED = "The box can't be reached: the switches are its own."

    /** What's running, a line each, for the question ([ASK_TEXT]) and the page. */
    fun running(view: SwitchesView): List<String> = view.running.map { it.words }
}
