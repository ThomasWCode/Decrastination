package com.thomaswcode.decrastination.ui

import com.thomaswcode.decrastination.views.SwitchesView

/** The switches' words (D-189, Q210), the phone's and the website's alike. */
object SwitchesPage {
    const val TITLE = "Switches"
    const val SAYS = "Claude, the box and R2: on or off, so nothing more is spent"

    const val CLAUDE = "Claude"
    const val CLAUDE_NOTE = "Off, nothing is sent to Claude, and your PC is given no jobs: the rules do what they can."

    const val BOX = "The box awake"
    const val BOX_NOTE = "Sleep pauses sync, cleanup and new Claude calls. The heartbeat continues. " +
        "You can change switches or sign out. Your PC can confirm a stop. Other results wait for wake."

    const val R2 = "Copies to R2"
    const val R2_NOTE = "The host checks this request every minute. Once stopped, only the nightly file can back up changes off the box. " +
        "That needs B2 set up and the box awake."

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
