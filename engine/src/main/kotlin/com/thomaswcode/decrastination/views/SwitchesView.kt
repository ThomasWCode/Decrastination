package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.enrich.Running
import com.thomaswcode.decrastination.data.RestoreControls
import kotlinx.serialization.Serializable

/**
 * The switches (D-189, Q210), as the server has them: Claude on or off (Settings' own), the box awake or asleep (Q211), Litestream's
 * copy to R2 on or off; what's asking Claude now ([running]): the server's calls and tasks, and the PC's job; whether some of it's
 * being let finish ([finishing]). [ask]: the change asked for wasn't made, as something's running: it's asked again, with your word
 * on what's running ([SwitchesChange.running]).
 */
@Serializable
data class SwitchesView(
    val claude: Boolean,
    val asleep: Boolean,
    val r2: Boolean,
    val running: List<Running> = emptyList(),
    val finishing: Boolean = false,
    val ask: Boolean = false,
    val problem: String? = null,
    val r2Status: String? = null,
)

/**
 * A change to the switches (D-189): each that's given, set. One that stops Claude (Claude off, or the box put to sleep) while
 * something's asking it is made only with [running]: [CUT], nothing more of it sent and the PC's job stopped; or [FINISH].
 */
@Serializable
data class SwitchesChange(
    val claude: Boolean? = null,
    val asleep: Boolean? = null,
    val r2: Boolean? = null,
    val running: String? = null,
    val restore: RestoreControls? = null,
) {
    companion object {
        /** The PC must confirm the stop. Only ordinary work waits for Claude again. */
        const val CUT = "cut"

        /** What's running let finish: its calls go on to its end, and nothing new starts. */
        const val FINISH = "finish"

        /** Everything off at once. */
        val ALL_OFF = SwitchesChange(claude = false, asleep = true, r2 = false)
    }
}
