package com.thomaswcode.decrastination.enrich

import com.anthropic.client.AnthropicClient
import com.anthropic.core.ClientOptions
import com.anthropic.core.JsonValue
import com.anthropic.core.http.Headers
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.UnauthorizedException
import com.thomaswcode.decrastination.Fixtures
import com.thomaswcode.decrastination.core.DaySpend
import com.thomaswcode.decrastination.core.Enrichment
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.FixedClock
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Settings
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.SpendWatch
import com.thomaswcode.decrastination.core.Status
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.data.NoReviewMigration
import com.thomaswcode.decrastination.data.CallRecord
import com.thomaswcode.decrastination.data.ChatMigration
import com.thomaswcode.decrastination.data.DeadlinesMigration
import com.thomaswcode.decrastination.data.EmptyTimetableMigration
import com.thomaswcode.decrastination.data.JsonStore
import com.thomaswcode.decrastination.data.LessonMigration
import com.thomaswcode.decrastination.data.TaskEditMigration
import com.thomaswcode.decrastination.data.ModelState
import com.thomaswcode.decrastination.data.NeedsMigration
import com.thomaswcode.decrastination.data.NoPlanMigration
import com.thomaswcode.decrastination.data.AssistantMigration
import com.thomaswcode.decrastination.data.NoQuietMigration
import com.thomaswcode.decrastination.data.NotSameMigration
import com.thomaswcode.decrastination.data.RuntimeSplit
import com.thomaswcode.decrastination.data.RuntimeState
import com.thomaswcode.decrastination.data.SettingsMigration
import com.thomaswcode.decrastination.data.SpeaksMigration
import com.thomaswcode.decrastination.data.SpeechMigration
import com.thomaswcode.decrastination.data.StepOrderMigration
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.data.TasksMigration
import com.thomaswcode.decrastination.data.TeamsDelayMigration
import com.thomaswcode.decrastination.data.TeamsSkipMigration
import com.thomaswcode.decrastination.data.WeeklyMigration
import com.thomaswcode.decrastination.data.ZoomMigration
import java.io.File
import java.net.UnknownHostException
import java.nio.file.Files
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest

/** Every call to Claude through the gateway (AC-04, AC-05, AC-07), on temporary stores, with a send of its own and alerts that keep a list. */
class ModelGatewayTest {
    private val dir: File = Files.createTempDirectory("gateway").toFile()
    private val clock = FixedClock(Fixtures.at("2026-10-14T18:00"), Fixtures.LONDON)
    private val settings = JsonStore(File(dir, "settings.json"), Settings.serializer(), { Settings(aiEnabled = true, aiKeyActive = true) }, migrations = listOf(SettingsMigration.SETTINGS, ZoomMigration.SETTINGS, SpeechMigration.SETTINGS, NoPlanMigration.SETTINGS, DeadlinesMigration.SETTINGS, NeedsMigration.SETTINGS, SpeaksMigration.SETTINGS, NoQuietMigration.SETTINGS, AssistantMigration.SETTINGS, NoReviewMigration.SETTINGS))
    private val runtime = JsonStore(File(dir, "runtime.json"), RuntimeState.serializer(), ::RuntimeState, migrations = listOf(ChatMigration.RUNTIME, RuntimeSplit.RUNTIME, NotSameMigration.RUNTIME, TeamsSkipMigration.RUNTIME, TeamsDelayMigration.RUNTIME))
    private val model = JsonStore(File(dir, "model.json"), ModelState.serializer(), ::ModelState, migrations = listOf(NoPlanMigration.MODEL, SpeaksMigration.MODEL))
    private val tasks = JsonStore(File(dir, "tasks.json"), TaskState.serializer(), ::TaskState, migrations = listOf(TasksMigration.TASKS, StepOrderMigration.TASKS, WeeklyMigration.TASKS, NotSameMigration.TASKS, EmptyTimetableMigration.TASKS, NoPlanMigration.TASKS, LessonMigration.TASKS, TaskEditMigration.TASKS))
    private var key: String? = "test-key"
    private val alerts = Alerts()
    private val retries = mutableListOf<Long>()
    private val job = SupervisorJob()
    private val gateway = ModelGateway(settings, { key }, model, tasks, clock, alerts, CoroutineScope(job + Dispatchers.Default)) { retries += it }

    private val chat = ModelCalls.OnRecord<String>(ModelEffort.Job.Chat, "A question") { ModelCalls.Usage(1_200, 80, 900, "end_turn") to "used" }

    @Test
    fun `the switches can read a single task while it starts and ends`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val writer = async(Dispatchers.Default) {
            repeat(10_000) {
                gateway.task(ModelEffort.Job.Chat, "One") {
                    if (it == 0) started.complete(Unit)
                }
            }
        }
        started.await()
        while (!writer.isCompleted) assertTrue(gateway.running().size <= 1)
        writer.await()
        assertTrue(gateway.running().isEmpty())
    }

    private suspend fun ask(interactive: Boolean = false, task: TaskItem? = null, send: suspend (Long) -> String = { "an answer" }) =
        gateway.call(interactive, task, chat, cost = { 0.05 to false }, send = send)

    private val keyRejected = UnauthorizedException.builder().headers(Headers.builder().build())
        .body(JsonValue.from(mapOf("type" to "error", "error" to mapOf("type" to "authentication_error", "message" to "invalid x-api-key")))).build()

    @Test
    fun `a key's in use as the settings say, unless the gateway's told it's another's`() = runTest {
        settings.update { it.copy(aiKeyActive = false) }
        assertNull(gateway.claudeKey())
        val boxes = ModelGateway(settings, { key }, model, tasks, clock, alerts, CoroutineScope(job + Dispatchers.Default), keyInUse = { true }) {}
        assertEquals(key, boxes.claudeKey())
        settings.update { it.copy(aiEnabled = false) }
        assertNull(boxes.claudeKey(), "off is off, whoever's key it is")
    }

    @Test
    fun `off, nothing is sent and it says so`() = runTest {
        settings.update { it.copy(aiEnabled = false) }
        var sent = false
        assertEquals(Called.Held(ModelHold.Off), ask { sent = true; "" })
        assertFalse(sent)
        assertNull(gateway.claudeKey())
        assertNull(gateway.client(ModelEffort.Job.Chat))
    }

    @Test
    fun `a call that goes through is counted, its cost kept and put on record`() = runTest {
        val called = ask()
        assertEquals(Called.Answered("an answer"), called)
        assertEquals(0.05, model.value.aiUsage.spentUsd, 1e-9)
        assertEquals(1, model.value.aiUsage.calls)
        val record = model.value.calls.single()
        assertEquals(listOf("Chat", "A question", "high", "used"), listOf(record.job, record.title, record.effort, record.outcome))
        assertEquals(listOf(1_200L, 80L, 900L), listOf(record.inTokens, record.outTokens, record.cacheRead))
        assertEquals(0.05, record.costUsd, 1e-9)
    }

    @Test
    fun `a day's calls are counted, and one that costs far more than a day does is said once (D-188)`() = runTest {
        val dear = suspend { gateway.call(interactive = true, record = chat, cost = { 1.6 to false }) { "an answer" } }
        dear()
        assertEquals(emptyList(), alerts.spends)
        dear()
        assertTrue("\$3.20 today over 2 calls" in alerts.spends.single(), alerts.spends.toString())
        dear()
        assertEquals(1, alerts.spends.size, "once a day")
        assertEquals(listOf(DaySpend("2026-10-14", 4.8, 3)), model.value.days.map { it.copy(usd = Math.round(it.usd * 100) / 100.0) })
        // Nothing's held for it: there's no cap.
        assertEquals(Called.Answered("an answer"), dear())
        clock.time = Fixtures.at("2026-10-15T09:00")
        dear()
        assertEquals(1, alerts.spends.size)
        assertEquals("2026-10-14", model.value.unusual?.day)
    }

    @Test
    fun `a burst of calls within the hour is said however little they cost, the PC's own not among them`() = runTest {
        model.update { it.copy(calls = (1..10).map { i -> CallRecord(clock.time - i, CallRecord.PC_JOB, "the PC's", "", 0, 0, 0, 0, "", "used", 0.0) }) }
        val cheap = suspend { gateway.call(interactive = true, record = chat, cost = { 0.01 to false }) { "an answer" } }
        repeat(SpendWatch.CALLS_AN_HOUR - 1) { cheap() }
        assertEquals(emptyList(), alerts.spends)
        cheap()
        assertTrue("${SpendWatch.CALLS_AN_HOUR} calls to Claude in the last hour" in alerts.spends.single(), alerts.spends.toString())
    }

    @Test
    fun `a failure rests the model by its kind, a background call held through it, one someone waits for asked`() = runTest {
        // No network: no rest, the next try waits for one.
        assertIs<Called.Failed>(ask { throw UnknownHostException("no network") })
        assertNull(model.value.aiUsage.restUntil)
        assertEquals("Network", model.value.aiUsage.lastFailureClass)
        // A failure of no known kind: a quarter of an hour's rest, and the readings asked again after it.
        assertIs<Called.Failed>(ask { throw IllegalStateException("something else") })
        assertEquals(clock.time + 15 * 60_000L, model.value.aiUsage.restUntil)
        assertEquals(listOf(15 * 60_000L + 60_000L), retries)
        assertEquals("failed:unknown", model.value.calls.last().outcome)
        assertEquals(ModelHold.Resting, gateway.hold(interactive = false))
        assertNull(gateway.hold(interactive = true))
        assertIs<Called.Held>(ask(interactive = false))
        assertEquals(Called.Answered("an answer"), ask(interactive = true))
        // It went through: the rest is over.
        assertNull(model.value.aiUsage.restUntil)
        assertTrue(gateway.available())
    }

    @Test
    fun `a key that's rejected is alerted once, holds even what someone waits for, and its alert goes once a call works`() = runTest {
        assertIs<Called.Failed>(ask { throw keyRejected })
        settle()
        assertEquals(KeyProblem.Rejected, model.value.aiUsage.keyProblem)
        assertEquals("Key", model.value.aiUsage.lastFailureClass)
        assertEquals(listOf(KeyProblem.Rejected), alerts.keyProblems)
        // The key is what failed: not even a call someone waits for goes through its rest.
        assertEquals(ModelHold.Resting, gateway.hold(interactive = true))
        // Again, after its rest: said once a stretch, not at each retry.
        clock.time += 2 * 60 * 60_000L
        assertIs<Called.Failed>(ask { throw keyRejected })
        assertEquals(listOf(KeyProblem.Rejected), alerts.keyProblems)
        clock.time += 2 * 60 * 60_000L
        assertEquals(Called.Answered("an answer"), ask())
        assertNull(model.value.aiUsage.keyProblem)
        assertEquals(1, alerts.fixed)
    }

    @Test
    fun `a new key put in isn't held by the last key's failure`() = runTest {
        assertIs<Called.Failed>(ask { throw keyRejected })
        settle()
        assertEquals(ModelHold.Resting, gateway.hold(interactive = true))
        gateway.newKey()
        assertNull(model.value.aiUsage.keyProblem)
        assertNull(gateway.hold(interactive = true))
    }

    @Test
    fun `a key problem that couldn't be shown is shown when the alerts are put right`() = runTest {
        alerts.showing = false
        assertIs<Called.Failed>(ask { throw keyRejected })
        assertTrue(alerts.keyProblems.isEmpty() && model.value.aiUsage.keyAlertDue)
        alerts.showing = true
        gateway.reconcileAlerts()
        settle()
        assertEquals(listOf(KeyProblem.Rejected), alerts.keyProblems)
        assertFalse(model.value.aiUsage.keyAlertDue)
    }

    @Test
    fun `the cap holds a call that could pass it, the calls in flight counted at their dearest`() = runTest {
        settings.update { it.copy(aiMonthlyCapUsd = 2) }
        model.update { it.copy(aiUsage = it.aiUsage.forMonth(AiUsage.monthOf(clock.time, clock.zone())).copy(spentUsd = 2.0 - Pricing.WORST_CALL_USD + 0.01)) }
        assertEquals(ModelHold.Capped, gateway.hold())
        assertEquals(Called.Held(ModelHold.Capped), ask(interactive = true))
        model.update { it.copy(aiUsage = it.aiUsage.copy(spentUsd = 0.0)) }
        // One in flight counts at its dearest: a second beside it would pass $2, so it waits; alone, it goes.
        var second: Called<String>? = null
        assertEquals(Called.Answered("an answer"), ask { second = ask(); "an answer" })
        assertEquals(Called.Held(ModelHold.Capped), second)
        assertEquals(Called.Answered("an answer"), ask())
    }

    @Test
    fun `a task's calls are one, said as running while it goes, and a call alone while it's out (D-189)`() = runTest {
        assertTrue(gateway.running().isEmpty())
        val inside = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        val task = async { gateway.task(ModelEffort.Job.Chat, " Can I   move\nthe essay? ") { inside.complete(Unit); go.await(); ask() } }
        inside.await()
        assertEquals(listOf("Felix's answer: “Can I move the essay?”"), gateway.running().map { it.words })
        go.complete(Unit)
        assertIs<Called.Answered<String>>(task.await())
        assertTrue(gateway.running().isEmpty())
        val out = CompletableDeferred<Unit>()
        val back = CompletableDeferred<String>()
        val alone = async { ask { out.complete(Unit); back.await() } }
        out.await()
        assertEquals(listOf("Felix's answer: “A question”"), gateway.running().map { it.words })
        back.complete("an answer")
        alone.await()
        assertTrue(gateway.running().isEmpty())
        // Its title cut to what the switches have room for.
        val entered = CompletableDeferred<Unit>()
        val leave = CompletableDeferred<Unit>()
        val long = async { gateway.task(ModelEffort.Job.Felix, "x".repeat(100)) { entered.complete(Unit); leave.await() } }
        entered.await()
        assertEquals("A message from Felix: “${"x".repeat(59)}…”", gateway.running().single().words)
        leave.complete(Unit)
        long.await()
    }

    @Test
    fun `switched off with a task let finish, its calls go on to its end and no one else's do, and cut off its next is held (D-189)`() = runTest {
        suspend fun twice(title: String, between: CompletableDeferred<Unit>, next: CompletableDeferred<Unit>) =
            gateway.task(ModelEffort.Job.Chat, title) { ask(); between.complete(Unit); next.await(); ask() }
        val first = CompletableDeferred<Unit>()
        val next = CompletableDeferred<Unit>()
        val finishing = async { twice("One", first, next) }
        first.await()
        gateway.stopping(finish = true)
        settings.update { it.copy(aiEnabled = false) }
        assertTrue(gateway.finishingNow())
        // Another task, or a call alone, is held as Claude's off.
        assertEquals(Called.Held(ModelHold.Off), gateway.task(ModelEffort.Job.Chat, "Two") { ask() })
        assertEquals(Called.Held(ModelHold.Off), ask())
        next.complete(Unit)
        assertIs<Called.Answered<String>>(finishing.await())
        assertFalse(gateway.finishingNow())
        // A rest after a failed call still holds it: let finish is let past Claude's switch alone.
        val resting = CompletableDeferred<Unit>()
        val after = CompletableDeferred<Unit>()
        settings.update { it.copy(aiEnabled = true) }
        val held = async { twice("Three", resting, after) }
        resting.await()
        gateway.stopping(finish = true)
        settings.update { it.copy(aiEnabled = false) }
        model.update { it.copy(aiUsage = it.aiUsage.copy(restUntil = clock.now() + 3_600_000)) }
        after.complete(Unit)
        assertEquals(Called.Held(ModelHold.Resting), held.await())
        model.update { it.copy(aiUsage = it.aiUsage.copy(restUntil = null)) }
        // Cut off: what was running has its next call held.
        settings.update { it.copy(aiEnabled = true) }
        val cutFirst = CompletableDeferred<Unit>()
        val cutNext = CompletableDeferred<Unit>()
        val cut = async { twice("Four", cutFirst, cutNext) }
        cutFirst.await()
        gateway.stopping(finish = false)
        settings.update { it.copy(aiEnabled = false) }
        assertFalse(gateway.finishingNow())
        cutNext.complete(Unit)
        assertEquals(Called.Held(ModelHold.Off), cut.await())
    }

    @Test
    fun `let finish cannot start a further paid request during sleep`() = runTest {
        var asleep = false
        val sleeping = ModelGateway(settings, { key }, model, tasks, clock, alerts, CoroutineScope(job + Dispatchers.Default), asleep = { asleep }) {}
        val result = sleeping.task(ModelEffort.Job.Chat, "One") {
            sleeping.stopping(finish = true)
            asleep = true
            sleeping.call(false, record = chat, cost = { 0.05 to false }) { error("must not send") }
        }
        assertEquals(Called.Held(ModelHold.Off), result)
    }

    @Test
    fun `asleep, the box's Claude is off whatever Settings says (Q211)`() {
        var asleep = true
        val sleeping = ModelGateway(settings, { key }, model, tasks, clock, alerts, CoroutineScope(job + Dispatchers.Default), asleep = { asleep }) {}
        assertNull(sleeping.claudeKey())
        assertEquals(ModelHold.Off, sleeping.hold())
        asleep = false
        assertEquals("test-key", sleeping.claudeKey())
        assertNull(sleeping.hold())
    }

    @Test
    fun `a request the API won't take isn't sent again for that task till it changes`() = runTest {
        val task = TaskItem(id = "teams:a", source = Source.Teams, sourceId = "a", title = "A task", kind = Kind.Homework, firstSeenAt = clock.time, lastSeenAt = clock.time)
        val refused = BadRequestException.builder().headers(Headers.builder().build()).body(JsonValue.from(mapOf("type" to "error", "error" to mapOf("type" to "invalid_request_error", "message" to "no")))).build()
        assertIs<Called.Failed>(ask(task = task) { throw refused })
        assertEquals(mapOf("teams:a" to Enrichments.inputHash(task)), model.value.enrichFailed)
        assertEquals("BadRequest", model.value.aiUsage.lastFailureClass)
    }

    @Test
    fun `one client for every call of a key and an endpoint, with each job's timeout, and another when either changes`() {
        val chat = assertNotNull(gateway.client(ModelEffort.Job.Chat))
        val felix = assertNotNull(gateway.client(ModelEffort.Job.Felix))
        assertSame(chat.underlying(), felix.underlying(), "one client, its connections shared")
        assertEquals(Duration.ofMinutes(3), chat.options().timeout.request())
        assertEquals(Duration.ofMinutes(2), felix.options().timeout.request())
        assertEquals(Duration.ofMinutes(5), gateway.client(ModelEffort.Job.Tidy)!!.options().timeout.request())
        key = "another-key"
        val after = assertNotNull(gateway.client(ModelEffort.Job.Chat))
        assertNotSame(chat.underlying(), after.underlying())
        gateway.endpoint = "http://127.0.0.1:8089"
        val stand = assertNotNull(gateway.client(ModelEffort.Job.Chat))
        assertNotSame(after.underlying(), stand.underlying())
        assertEquals("http://127.0.0.1:8089", stand.options().baseUrl())
        assertSame(stand.underlying(), gateway.client(ModelEffort.Job.Tidy)!!.underlying())
    }

    @Test
    fun `every job has its timeout`() {
        for (job in ModelEffort.Job.entries) assertTrue(ModelEffort.timeout(job) >= Duration.ofMinutes(2), job.name)
    }

    @Test
    fun `a dropped plan is said once for its content, and withdrawn once it goes`() = runTest {
        val read = TaskItem(id = "teams:b", source = Source.Teams, sourceId = "b", title = "A task", kind = Kind.Homework, firstSeenAt = clock.time, lastSeenAt = clock.time)
        val dropped = read.copy(enrichment = Enrichment(Enrichments.inputHash(read), "claude-opus-5-5", clock.time, dropped = "its steps didn't add up"))
        gateway.droppedAlerts(listOf(dropped))
        assertEquals(listOf("teams:b"), alerts.dropped)
        assertEquals(mapOf("teams:b" to Enrichments.inputHash(read)), model.value.droppedAlerted)
        gateway.droppedAlerts(listOf(dropped))
        assertEquals(listOf("teams:b"), alerts.dropped)
        gateway.droppedAlerts(listOf(dropped.copy(status = Status.Done)))
        assertEquals(emptySet(), alerts.standing)
        assertTrue(model.value.droppedAlerted.isEmpty())
    }

    /** The HTTP client under [this] (the SDK wraps it afresh for each job's options, its retries around it): its connections. */
    private fun AnthropicClient.underlying(): Any =
        ClientOptions::class.java.getDeclaredField("originalHttpClient").apply { isAccessible = true }.get(options())

    /** The reconciling and the stores' writes run on the gateway's scope: waited for. */
    private fun settle() = runBlocking { job.children.toList().joinAll() }

    private class Alerts : ModelGateway.Alerts {
        var showing = true
        val keyProblems = mutableListOf<KeyProblem>()
        var fixed = 0
        val dropped = mutableListOf<String>()
        val spends = mutableListOf<String>()
        var standing: Set<String>? = null

        override fun unusualSpend(says: String) {
            spends += says
        }

        override fun keyProblem(problem: KeyProblem): Boolean = showing.also { if (it) keyProblems += problem }
        override fun keyFixed() {
            fixed++
        }
        override fun dropped(task: TaskItem, why: String): Boolean = showing.also { if (it) dropped += task.id }
        override fun withdrawExcept(standing: Set<String>) {
            this.standing = standing
        }
    }
}
