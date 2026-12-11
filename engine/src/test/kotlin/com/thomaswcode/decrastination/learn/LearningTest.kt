package com.thomaswcode.decrastination.learn

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.block.Focus
import com.thomaswcode.decrastination.core.Fact
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Memories
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.CompletionRecord
import com.thomaswcode.decrastination.data.MemoryTidyRecord
import com.thomaswcode.decrastination.data.SecretCipher
import com.thomaswcode.decrastination.data.Stores
import com.thomaswcode.decrastination.data.WeeklyReview
import com.thomaswcode.decrastination.enrich.KeyProblem
import com.thomaswcode.decrastination.enrich.MemoryTidy
import com.thomaswcode.decrastination.enrich.ModelGateway
import com.thomaswcode.decrastination.enrich.Pricing
import com.thomaswcode.decrastination.enrich.Profile
import java.nio.file.Files
import java.time.LocalDate
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

/**
 * What's learned from the log, through the Learning service on temporary stores (docs/plan_v4/architecture.md §The rules):
 * the week's review from a fixed log, its change and its tidy put back, the week's summary from
 * its input (Claude's API a stand-in), and the week's check-in and a completion's answer on record.
 * The pure rules are `LearnTest`'s and `StatsTest`'s.
 */
class LearningTest {
    private val dir = Files.createTempDirectory("learning").toFile()

    /** A Sunday evening, after the check-in's time. */
    private val clock = FixedClock(Fixtures.at("2026-10-18T21:00"), LONDON)
    private val stores = Stores(dir, Reverse, { clock.now() })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server = MockWebServer().apply { start() }

    /** Claude's key, while there is one. */
    @Volatile private var key: String? = null
    private val gateway = ModelGateway(stores.settings, { key }, stores.model, stores.tasks, clock, NoAlerts, scope) {}.also { it.endpoint = server.url("").toString().trimEnd('/') }

    /** Run part-way through a review, for a test to hold one there. */
    @Volatile private var midReview: suspend () -> Unit = {}

    /** Whether the server makes the week's review, the phone keeping in step by commands. */
    @Volatile private var byServer = false

    private val learning = Learning(
        stores.log, stores.learning, stores.settings, stores.memory, clock, gateway,
        resets = { 0 },
        profile = { _, _ -> Profile.Block.NONE },
        // By the tasks alone: what the chat's acts hold and the sources' reads are Conversation's.
        forgetExpired = { now ->
            midReview()
            stores.memory.update { Memories.expired(it, stores.tasks.value.tasks.associateBy { t -> t.id }, now) }
        },
        byServer = { byServer },
        noteWeek = { week, now -> notes += week to now },
    )

    /** Felix's note on the week as it was asked for: the week's Monday, and when. */
    private val notes: MutableList<Pair<LocalDate, Long>> = Collections.synchronizedList(mutableListOf())

    private val week = Daily.checkInWeek(clock.now(), LONDON, stores.settings.value.checkInMin)

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        server.shutdown()
        dir.deleteRecursively()
    }

    /** A piece of homework done this week, as the log keeps it: [estimate] minutes planned, [worked] worked. */
    private fun done(id: String, estimate: Int, worked: Int, at: String) = CompletionRecord(
        taskId = "teams:$id", title = id, source = Source.Teams, kind = Kind.Homework, className = "12Ma",
        estimateMin = estimate, workedMin = worked, firstSeenAt = Fixtures.at("2026-10-12T09:00"), doneAt = Fixtures.at(at),
    )

    @Test
    fun `the week's record from a fixed log learns the pace afresh, keeps what changed and the week's totals, and says nothing in the chat`() = runBlocking {
        stores.log.update { it.copy(completions = listOf(done("a", 30, 45, "2026-10-14T18:00").copy(assessment = Calibrator.HARDER), done("b", 40, 60, "2026-10-15T18:00"), done("c", 20, 30, "2026-10-16T18:00"))) }
        val learned = Calibrator.learn(stores.log.value, stores.learning.value.calibration)
        learning.review(ifDue = false)
        assertEquals(learned.calibration, stores.learning.value.calibration)
        val review = stores.log.value.reviews.single()
        assertEquals(week, review.week)
        assertEquals(learned.changes, review.lines)
        assertTrue(stores.chat.value.messages.isEmpty())
        assertTrue(stores.log.value.weeks.any { it.week == week }, "the week's totals kept")
        // Felix's note on it asked for once it's kept (D-176), by the stand-in here.
        assertEquals(listOf(LocalDate.parse(week) to clock.now()), notes)
        // Had its review: the evening's, if due, makes no second, nor a second note.
        learning.review(ifDue = true)
        assertEquals(1, stores.log.value.reviews.size)
        assertEquals(1, notes.size)
    }

    @Test
    fun `once the server makes the week's review, none's made here, its review reaching the phone as it pulls`() = runBlocking {
        byServer = true
        learning.review(ifDue = false)
        assertTrue(stores.log.value.reviews.isEmpty())
        assertTrue(notes.isEmpty(), "the server's note, not the phone's")
        byServer = false
        learning.review(ifDue = false)
        assertEquals(1, stores.log.value.reviews.size)
    }

    @Test
    fun `a review that waited for the switch's quiet finds it the server's and makes none`() = runBlocking {
        val held = CompletableDeferred<Unit>()
        // The switch holds the review's lock as it reads the stores; a review begun meanwhile waits, and the switch is made.
        val quiet = launch(start = CoroutineStart.UNDISPATCHED) { learning.quiet { held.await(); byServer = true } }
        val review = launch(start = CoroutineStart.UNDISPATCHED) { learning.review(ifDue = false) }
        held.complete(Unit)
        joinAll(quiet, review)
        assertTrue(stores.log.value.reviews.isEmpty(), "none made here: it's the server's")
    }

    @Test
    fun `two reviews at once are the one, the second waiting and finding it's been made`() = runBlocking {
        val inside = CompletableDeferred<Unit>()
        val letGo = CompletableDeferred<Unit>()
        midReview = {
            midReview = {}
            inside.complete(Unit)
            letGo.await()
        }
        val first = launch(Dispatchers.Default) { learning.review(ifDue = true) }
        inside.await()
        val second = launch(Dispatchers.Default) { learning.review(ifDue = true) }
        // Long enough for a second that didn't wait to be past the check, as nothing's on record yet.
        delay(300)
        letGo.complete(Unit)
        joinAll(first, second)
        assertEquals(1, stores.log.value.reviews.size)
    }

    @Test
    fun `a week's tidy is undone while what's remembered is as it left it`() = runBlocking {
        val review = WeeklyReview(clock.now(), listOf("A made-up note."))
        stores.log.update { it.copy(reviews = listOf(review)) }
        // The tidy: put back while what's remembered is as it left it.
        val before = listOf(Fact("school", "Takes the bus", 1L), Fact("school", "Takes the bus at 8", 2L))
        val after = listOf(Fact("school", "Takes the bus at 8", 3L))
        stores.memory.update { it.copy(facts = after) }
        val tidied = review.copy(at = review.at + 2, memoryTidy = MemoryTidyRecord(before, after))
        stores.log.update { it.copy(reviews = it.reviews + tidied) }
        assertEquals("What's remembered is back as it was before the tidy.", learning.undoTidy(tidied.at))
        assertEquals(before, stores.memory.value.facts)
        assertEquals("What's remembered has changed since: left as it is.", learning.undoTidy(tidied.at))
        assertEquals("That review tidied nothing.", learning.undoTidy(review.at))
    }

    @Test
    fun `a check-in's moment can't reach past now and trim what the log keeps`() = runBlocking {
        val kept = done("a", 30, 45, "2026-10-14T18:00")
        stores.log.update { it.copy(completions = listOf(kept)) }
        assertTrue(learning.recordCheckIn(CheckIn(week, clock.now(), 4, "", "", "", ""), clock.now() + 3_650L * 86_400_000L))
        assertEquals(listOf(kept), stores.log.value.completions)
    }

    @Test
    fun `the tidy lets go of what's run out first, and isn't asked for while what it may rewrite has room`() = runBlocking {
        key = "test-key"
        stores.settings.update { it.copy(aiEnabled = true, aiKeyActive = true) }
        val day = 24 * 3_600_000L
        // A long fact past its until, beside plain ones past their share of the room only while it's there.
        val gone = Fact("cold", "x".repeat(3_996), clock.now() - 2 * day, until = clock.now() - day)
        val plain = (1..6).map { Fact("topic $it", "x".repeat(300), clock.now() - (7 - it) * day) }
        assertTrue(MemoryTidy.due(plain + gone))
        assertFalse(MemoryTidy.due(plain))
        stores.memory.update { it.copy(facts = plain + gone) }
        // An answer waits, so a call made would tidy.
        answers("""{"facts":[{"topic":"all","text":"short"}]}""")
        assertNull(learning.tidyMemory(clock.now()))
        assertEquals(plain, stores.memory.value.facts)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the week's check-in is kept once, from wherever it's asked, and a completion's answer on its completion`() = runBlocking {
        val checkIn = CheckIn(week, clock.now(), 4, "made-up", "", "", "")
        assertTrue(learning.recordCheckIn(checkIn))
        assertFalse(learning.recordCheckIn(checkIn.copy(feel = 2)))
        assertEquals(listOf(checkIn), stores.log.value.checkIns)
        val record = done("a", 30, 45, "2026-10-14T18:00")
        stores.log.update { it.copy(completions = listOf(record)) }
        learning.recordAssessment(record.taskId, record.doneAt, Calibrator.HARDER, note = " took longer ")
        val answered = stores.log.value.completions.single()
        assertEquals(Calibrator.HARDER, answered.assessment)
        assertEquals("took longer", answered.note)
    }

    /** Claude's next answer from the stand-in: a message whose text is [text]. */
    private fun answers(text: String) {
        val body = JsonObject(
            mapOf(
                "id" to JsonPrimitive("msg_test"),
                "type" to JsonPrimitive("message"),
                "role" to JsonPrimitive("assistant"),
                "model" to JsonPrimitive("claude-opus-5-5"),
                "content" to JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(text))))),
                "stop_reason" to JsonPrimitive("end_turn"),
                "stop_sequence" to JsonNull,
                "usage" to JsonObject(mapOf("input_tokens" to JsonPrimitive(1_200), "output_tokens" to JsonPrimitive(80))),
            ),
        )
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString()))
    }

    private object NoAlerts : ModelGateway.Alerts {
        override fun keyProblem(problem: KeyProblem): Boolean = false
        override fun keyFixed() = Unit
        override fun dropped(task: TaskItem, why: String): Boolean = false
        override fun withdrawExcept(standing: Set<String>) = Unit
    }

    /** A cipher for the secrets that only reverses the bytes: no keystore on a PC. */
    private object Reverse : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(sealed: ByteArray) = sealed.reversedArray()
    }
}
