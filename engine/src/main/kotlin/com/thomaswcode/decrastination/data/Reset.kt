package com.thomaswcode.decrastination.data

import kotlinx.serialization.Serializable

/** What can be reset (LR-08), and what each takes. */
@Serializable
enum class Reset(val title: String, val takes: String) {
    Stats("Stats", "the record of what got done (completions, focus sessions, what you told Felix of your pace, weekly totals, memory tidies and past reviews and check-ins), and what the app learned from it"),
    Calibration("What the app has learned", "how long your work takes, learned afresh from now"),
    Memories("What Felix remembers", "his facts about you and how you'd have him behave, and your lines for the profile"),
    Chat("The chat and Felix's history", "the chat's messages, Felix's messages and what he was waiting to say, and his notes and reminders"),
    Instructions("Your changes", "every change of yours, in use or not"),
    Messages("WhatsApp's messages", "every message held here and on the server, never those in WhatsApp. While the app reads WhatsApp, its next read fills them in again: switch that off first (Settings → Sources) to be rid of them"),
    Everything("Everything learned", "all of these"),
}
