package com.thomaswcode.decrastination.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.jsonObject

class NoReviewMigrationTest {
    private fun check(migration: Migration, before: String, expected: String) {
        val once = migration.apply(JsonStore.json.parseToJsonElement(before).jsonObject)
        assertEquals(JsonStore.json.parseToJsonElement(expected), once)
        assertEquals(once, migration.apply(once))
    }

    @Test
    fun `an unfinished question retires without clearing messages or assessments`() {
        check(
            NoReviewMigration.CHAT,
            """{"version":22,"messages":[{"kind":"CheckIn"}],"felix":{"checkInDraft":{"step":1},"assessLater":[{}]}}""",
            """{"version":23,"messages":[{"kind":"CheckIn"}],"felix":{"assessLater":[{}]}}""",
        )
        check(NoReviewMigration.SETTINGS, """{"version":10,"checkInMin":1110,"briefingWeekdayMin":450}""", """{"version":11,"briefingWeekdayMin":450}""")
        check(NoReviewMigration.LOG, """{"version":7,"reviews":[{}],"checkIns":[{}]}""", """{"version":8,"reviews":[{}],"checkIns":[{}]}""")
    }

    @Test
    fun `retired commands and times leave the queue without losing other edits`() {
        check(
            NoReviewMigration.OUTBOX,
            """{"version":8,"commands":[
                {"id":"done","action":{"type":"RecordCheckIn","checkIn":{"feel":3}}},
                {"action":{"type":"EndCheckInFlow"}},
                {"action":{"type":"ChangeSettings","fields":{"checkInMin":1110}}},
                {"id":"other","action":{"type":"ChangeSettings","fields":{"checkInMin":1110,"briefingWeekdayMin":450}}},
                {"action":{"type":"ReadChat","now":1}}
            ]}""",
            """{"version":9,"commands":[
                {"id":"done","action":{"type":"RecordCheckIn","checkIn":{"feel":3}}},
                {"id":"other","action":{"type":"ChangeSettings","fields":{"briefingWeekdayMin":450}}},
                {"action":{"type":"ReadChat","now":1}}
            ]}""",
        )
    }
}
