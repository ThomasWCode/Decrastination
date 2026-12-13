package com.thomaswcode.decrastination.core

import java.util.Locale
import kotlinx.serialization.Serializable

/** What one day's calls to Claude came to, by its date (`YYYY-MM-DD`). */
@Serializable
data class DaySpend(val day: String, val usd: Double = 0.0, val calls: Int = 0)

/**
 * Whether a day's spend on Claude looks wrong (D-188): there's no monthly cap, so something going round in circles is told by its
 * cost. A day is unusual past [TIMES] what a day usually comes to, and [LEAST_USD] at least, so a cheap week doesn't make an
 * ordinary day look like a fault; or with more calls in an hour than a whole reading of the tasks again takes. Pure.
 */
object SpendWatch {
    const val LEAST_USD = 3.0
    const val TIMES = 3.0
    const val CALLS_AN_HOUR = 70

    /** The days kept, to know what's usual by. */
    const val DAYS = 28

    /** [days] with a call of [usd] on [day] counted, the latest [DAYS] kept. */
    fun counted(days: List<DaySpend>, day: String, usd: Double): List<DaySpend> {
        val today = days.firstOrNull { it.day == day } ?: DaySpend(day)
        return (days.filterNot { it.day == day } + today.copy(usd = today.usd + usd, calls = today.calls + 1)).sortedBy { it.day }.takeLast(DAYS)
    }

    /** What a day usually comes to: the middle one of those before [day] that had any calls. */
    fun usual(days: List<DaySpend>, day: String): Double =
        days.filter { it.day < day && it.calls > 0 }.map { it.usd }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }

    /** What's unusual about [day], in words, given how many calls the last hour had; null where nothing is. */
    fun unusual(days: List<DaySpend>, day: String, callsLastHour: Int): String? {
        val today = days.firstOrNull { it.day == day } ?: return null
        val usual = usual(days, day)
        val usd = "%.2f".format(Locale.UK, today.usd)
        return when {
            callsLastHour >= CALLS_AN_HOUR -> "$callsLastHour calls to Claude in the last hour, \$$usd so far today. Something may be going round in circles."
            today.usd >= maxOf(LEAST_USD, usual * TIMES) ->
                "Claude has cost \$$usd today over ${today.calls} calls" + (if (usual > 0) ", where a day usually comes to \$${"%.2f".format(Locale.UK, usual)}" else "") + ". Something may be going round in circles."
            else -> null
        }
    }
}
