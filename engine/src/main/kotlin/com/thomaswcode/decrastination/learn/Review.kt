package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.data.MemoryTidyRecord
import com.thomaswcode.decrastination.data.WeeklyReview
import java.time.LocalDate
import java.time.ZoneId

/**
 * The week's record's pure parts (docs/spec/learning.md; [Learning.review] makes it): whether a week has had its
 * record, and the tidy of what's remembered in words.
 */
object Review {
    /**
     * Whether [week] has had its record: one marked with it made on its Sunday or after, or (before records were
     * marked) one since [lastCheckIn]. By the week, so moving the check-in later doesn't bring a second; one made
     * before its Sunday (a review of the week so far, before 7.0.0) isn't the week's, so Sunday's still comes.
     */
    fun reviewed(reviews: List<WeeklyReview>, week: String, lastCheckIn: Long, zone: ZoneId): Boolean {
        val sunday = LocalDate.parse(week).plusDays(6).atStartOfDay(zone).toInstant().toEpochMilli()
        return reviews.any { (it.week == week && it.at >= sunday) || (it.week == null && it.at >= lastCheckIn) }
    }

    /** The tidy in the review's words. */
    fun tidyLine(tidy: MemoryTidyRecord): String = "Felix tidied what he remembers: ${tidy.before.size} facts into ${tidy.after.size}."
}
