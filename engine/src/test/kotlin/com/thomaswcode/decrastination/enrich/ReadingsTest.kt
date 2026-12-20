package com.thomaswcode.decrastination.enrich

import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.Fixtures.LONDON
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.SourceValues
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.NoReviewMigration
import com.thomaswcode.decrastination.data.EmptyTimetableMigration
import com.thomaswcode.decrastination.data.ChatMigration
import com.thomaswcode.decrastination.data.DeadlinesMigration
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.LessonMigration
import com.thomaswcode.decrastination.data.TaskEditMigration
import com.thomaswcode.decrastination.data.NoPlanMigration
import com.thomaswcode.decrastination.data.AssistantMigration
import com.thomaswcode.decrastination.data.NoQuietMigration
import com.thomaswcode.decrastination.data.NotSameMigration
import com.thomaswcode.decrastination.data.SettingsMigration
import com.thomaswcode.decrastination.data.ModelState
import com.thomaswcode.decrastination.data.NeedsMigration
import com.thomaswcode.decrastination.data.RuntimeSplit
import com.thomaswcode.decrastination.data.RuntimeState
import com.thomaswcode.decrastination.data.StepOrderMigration
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.SpeaksMigration
import com.thomaswcode.decrastination.data.SpeechMigration
import com.thomaswcode.decrastination.data.WeeklyMigration
import com.thomaswcode.decrastination.data.ZoomMigration
import com.thomaswcode.decrastination.data.TasksMigration
import com.thomaswcode.decrastination.data.TeamsDelayMigration
import com.thomaswcode.decrastination.data.TeamsSkipMigration
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/**
 * The readings' service on temporary stores (docs/plan_v4/architecture.md §The rules), Claude's API a stand-in that
 * counts what it's sent: a reading due while Claude can't be asked is the rules', one read again
 * isn't sent then, and a task whose call the API refused as asked is read by the rules without
 * asking Claude again. The rules and the prompts themselves are `RuleEnricherTest`'s, `ReadingPromptsTest`'s and `ReadingAnswersTest`'s.
 */
class ReadingsTest {
    private val dir: File = Files.createTempDirectory("readings").toFile()
    private val clock = FixedClock(Fixtures.at("2026-10-19T16:00"), LONDON)
    private val tasks = JsonStore(File(dir, "tasks.json"), TaskState.serializer(), ::TaskState, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS))
    private val settings = JsonStore(File(dir, "settings.json"), Settings.serializer(), ::Settings, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS))
    private val runtime = JsonStore(File(dir, "runtime.json"), RuntimeState.serializer(), ::RuntimeState, migrations = listOf(ChatMigration.RUNTIME, RuntimeSplit.RUNTIME, NotSameMigration.RUNTIME, TeamsSkipMigration.RUNTIME, TeamsDelayMigration.RUNTIME))
    private val model = JsonStore(File(dir, "model.json"), ModelState.serializer(), ::ModelState, migrations = listOf(NoPlanMigration.MODEL, SpeaksMigration.MODEL))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server = MockWebServer().apply { start() }

    /** Claude's key, while there is one. */
    @Volatile private var key: String? = null
    private val gateway = ModelGateway(settings, { key }, model, tasks, clock, NoAlerts, scope) {}.also { it.endpoint = server.url("").toString().trimEnd('/') }
    /** Whether the server reads the tasks, the phone keeping in step by commands. */
    @Volatile private var byServer = false
    private val readings = Readings(tasks, model, clock, scope, gateway, profile = { Profile.Block.NONE }, queueQuestion = { _, _, _ -> }, readDecks = {}, byServer = { byServer })

    private val essay = TaskItem(
        id = "teams:essay", source = Source.Teams, sourceId = "essay", title = "Essay", dueAt = Fixtures.at("2026-10-23T09:00"), kind = Kind.Homework,
        detail = "Write about a made-up topic, two pages.", firstSeenAt = clock.time, lastSeenAt = clock.time,
    )

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        server.shutdown()
        dir.deleteRecursively()
    }

    private fun task() = tasks.value.tasks.single()

    @Test
    fun `while Claude can't be asked, a reading due is the rules', and one read again on asking isn't sent`() = runBlocking {
        tasks.update { it.copy(tasks = listOf(essay)) }
        assertFalse(readings.enrichNow())
        assertEquals(RuleEnricher.BY, task().enrichment?.by)
        assertEquals(Readings.ReadAgain.NotNow, readings.readAgain(essay.id))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `once the server reads the tasks, none is read here, by Claude or by the rules`() = runBlocking {
        byServer = true
        tasks.update { it.copy(tasks = listOf(essay)) }
        assertFalse(readings.enrichNow())
        assertNull(task().enrichment)
        byServer = false
        readings.enrichNow()
        assertEquals(RuleEnricher.BY, task().enrichment?.by)
    }

    @Test
    fun `a run that waited for the switch's quiet finds the readings the server's, and reads nothing`() = runBlocking {
        tasks.update { it.copy(tasks = listOf(essay)) }
        // The switch holds the readings' lock as it reads the stores; a run begun meanwhile waits, and the switch is made.
        val held = CompletableDeferred<Unit>()
        val quiet = launch(start = CoroutineStart.UNDISPATCHED) { readings.quiet { held.await(); byServer = true } }
        val run = async(start = CoroutineStart.UNDISPATCHED) { readings.enrichNow() }
        held.complete(Unit)
        quiet.join()
        assertFalse(run.await())
        assertNull(task().enrichment, "not read here, by Claude or by the rules")
    }

    @Test
    fun `a task whose call the API refused as asked is read by the rules, Claude not asked again`() = runBlocking {
        key = "test-key"
        settings.update { it.copy(aiEnabled = true, aiKeyActive = true) }
        tasks.update { it.copy(tasks = listOf(essay)) }
        model.update { it.copy(enrichFailed = mapOf(essay.id to Enrichments.inputHash(essay))) }
        // Claude could be asked: only the refusal keeps the call from being sent.
        assertTrue(gateway.claudeKey() != null && gateway.available(), "Claude can be asked")
        readings.enrichNow()
        assertEquals(RuleEnricher.BY, task().enrichment?.by)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `manual reread uses the display title but a rename alone cannot bypass a remembered bad input`() = runBlocking {
        key = "test-key"
        settings.update { it.copy(aiEnabled = true, aiKeyActive = true) }
        val renamed = essay.copy(title = "Draft the introduction", sourceValues = SourceValues(essay.kind, essay.dueAt, title = essay.title))
        assertEquals(Enrichments.inputHash(essay), Enrichments.inputHash(renamed))
        tasks.update { it.copy(tasks = listOf(renamed)) }
        model.update { it.copy(enrichFailed = mapOf(essay.id to Enrichments.inputHash(essay))) }
        assertEquals(Readings.ReadAgain.NoReading, readings.readAgain(essay.id))
        assertEquals(0, server.requestCount)
        tasks.update { it.copy(tasks = listOf(renamed.copy(detail = "Changed source details"))) }
        server.enqueue(reading())
        assertEquals(Readings.ReadAgain.Read, readings.readAgain(essay.id))
        assertTrue(renamed.title in server.takeRequest().body.readUtf8())
        assertEquals(ReadingPrompts.VERSION, task().enrichment?.promptVersion)
    }

    @Test
    fun `a held or failed call leaves the older prompt version alone`() = runBlocking {
        key = "test-key"
        settings.update { it.copy(aiEnabled = true, aiKeyActive = true) }
        tasks.update { it.copy(tasks = listOf(essay)) }
        server.enqueue(reading())
        readings.enrichNow()
        val old = requireNotNull(task().enrichment).copy(promptVersion = ReadingPrompts.VERSION - 1)
        tasks.update { it.copy(tasks = listOf(it.tasks.single().copy(enrichment = old))) }
        key = null
        assertEquals(Readings.ReadAgain.NotNow, readings.readAgain(essay.id))
        assertEquals(old, task().enrichment)
        key = "test-key"
        server.enqueue(MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json").setBody(
            """{"type":"error","error":{"type":"invalid_request_error","message":"Rejected"}}""",
        ))
        readings.enrichNow()
        assertEquals(2, server.requestCount)
        assertEquals(old, task().enrichment)
    }

    @Test
    fun `two runs at once read an unchanged task once, the second finding it read`() = runBlocking {
        key = "test-key"
        settings.update { it.copy(aiEnabled = true, aiKeyActive = true) }
        tasks.update { it.copy(tasks = listOf(essay)) }
        // Each answer held till a second request comes, or two seconds: two runs reading it at once would both be sent.
        val both = CountDownLatch(2)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                both.countDown()
                both.await(2, TimeUnit.SECONDS)
                return reading()
            }
        }
        listOf(async(Dispatchers.Default) { readings.enrichNow() }, async(Dispatchers.Default) { readings.enrichNow() }).awaitAll()
        assertEquals(1, server.requestCount)
        assertEquals(1, model.value.aiUsage.calls)
        assertEquals(ClaudeEnricher.MODEL, task().enrichment?.by)
    }

    @Test
    fun `one character too little for repairs leaves the run allowance and both records for real requests`() = runBlocking {
        key = "test-key"
        settings.update { it.copy(aiEnabled = true, aiKeyActive = true) }
        val count = Readings.MAX_MODEL_CALLS
        tasks.update { it.copy(tasks = List(count) { i -> essay.copy(id = "teams:$i", sourceId = "$i") }) }
        val complaint = "The steps add up to 30 minutes, not the 200 effortMin gives"
        val length = Pricing.MAX_INPUT_CHARS - ClaudeEnricher.MIN_REPAIR_ROOM - ReadingPrompts.repair(complaint).length
        val job = Enrichments.Job.Assignment
        assertEquals(ClaudeEnricher.MIN_REPAIR_ROOM, ClaudeEnricher.repairRoom(essay, job, Enricher.Repair("a".repeat(length), complaint)))
        assertNull(ClaudeEnricher.repairRoom(essay, job, Enricher.Repair("a".repeat(length + 1), complaint)))
        repeat(count) { server.enqueue(reading(length + 1)) }
        readings.enrichNow()
        assertEquals(count, server.requestCount)
        assertTrue(tasks.value.tasks.all { it.enrichment?.dropped?.startsWith("the steps add up") == true })
        assertEquals(count, model.value.aiUsage.calls)
        assertEquals(count, model.value.days.single().calls)
        assertEquals(count, model.value.calls.size)
    }

    /** Claude's reading of the essay. An oversized invalid answer tests the repair boundary. */
    private fun reading(badLength: Int? = null): MockResponse {
        val text = """{"subSteps":[{"title":"Write the essay","minutes":30,"ankiSections":[],"from":null,"due":null,"where":"anywhere","anyOrder":false}],"effortMin":30,"ankiSections":[],"testDate":null,"question":null,"reason":"","summary":""}"""
        val answer = if (badLength == null) text else text.replace("\"effortMin\":30", "\"effortMin\":200").dropLast(1).padEnd(badLength - 1) + "}"
        val body = JsonObject(
            mapOf(
                "id" to JsonPrimitive("msg_test"), "type" to JsonPrimitive("message"), "role" to JsonPrimitive("assistant"), "model" to JsonPrimitive(ClaudeEnricher.MODEL),
                "content" to JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(answer))))),
                "stop_reason" to JsonPrimitive("end_turn"), "stop_sequence" to JsonNull,
                "usage" to JsonObject(mapOf("input_tokens" to JsonPrimitive(1_200), "output_tokens" to JsonPrimitive(80))),
            ),
        )
        return MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString())
    }

    private object NoAlerts : ModelGateway.Alerts {
        override fun keyProblem(problem: KeyProblem): Boolean = false
        override fun keyFixed() = Unit
        override fun dropped(task: TaskItem, why: String): Boolean = false
        override fun withdrawExcept(standing: Set<String>) = Unit
    }
}
