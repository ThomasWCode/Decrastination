package com.thomaswcode.decrastination.server

import com.thomaswcode.decrastination.block.Photos
import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.data.Backups
import com.thomaswcode.decrastination.data.BackupService
import com.thomaswcode.decrastination.data.ImportResult
import com.thomaswcode.decrastination.data.RestoreControls
import com.thomaswcode.decrastination.messages.HeardBatch
import com.thomaswcode.decrastination.messages.MessageBatch
import com.thomaswcode.decrastination.messages.MessagesWire
import com.thomaswcode.decrastination.ports.Log
import com.thomaswcode.decrastination.sync.DeviceClaim
import com.thomaswcode.decrastination.sync.Protocol
import com.thomaswcode.decrastination.sync.ServiceKeys
import com.thomaswcode.decrastination.sync.PushId
import com.thomaswcode.decrastination.sync.SeedBatch
import com.thomaswcode.decrastination.sync.SwitchSeed
import com.thomaswcode.decrastination.sync.protocol.CommandBatch
import com.thomaswcode.decrastination.sync.protocol.ResetData
import com.thomaswcode.decrastination.ui.BackupPage
import com.thomaswcode.decrastination.views.Asked
import com.thomaswcode.decrastination.views.CheckInAsk
import com.thomaswcode.decrastination.views.CopyAsk
import com.thomaswcode.decrastination.views.SwitchesChange
import com.thomaswcode.decrastination.views.TaskAsk
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.http.content.LocalFileContent
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.contentLength
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.sse.SSE
import io.ktor.server.sse.heartbeat
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import io.ktor.util.AttributeKey
import io.ktor.util.cio.ChannelWriteException
import io.ktor.utils.io.jvm.javaio.toInputStream
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.onSubscription
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** What the routes need beside the graph. */
class Web(val graph: ServerGraph, val github: GitHub, val sessions: Sessions, val secure: Boolean = true, val testing: Boolean = false)

/** Who's asking: the website, signed in, or a device by its token, a phone or the PC's worker (D-177). */
sealed interface Client {
    data object Website : Client

    data class Phone(val id: String) : Client

    /** The PC's worker: it takes the queue's jobs and answers them, and nothing else is its to ask. */
    data class Worker(val id: String) : Client

    companion object {
        /** What the commands' record calls the website. */
        const val WEBSITE = "web"
    }
}

private val CLIENT = AttributeKey<Client>("client")
private val ApplicationCall.client: Client get() = attributes[CLIENT]

/** A problem, as a client reads it. */
@Serializable
private data class Problem(val error: String)

/** What a phone or the website is told while the box is asleep (Q211): all it answers is the switches, to be woken. */
const val ASLEEP = "The box is asleep: wake it in Settings, Switches"

@Serializable
private data class Me(val signedIn: Boolean)

@Serializable
private data class StoreOut(val name: String, val version: Int, val revision: Long, val json: JsonElement)

/** What the PC's worker says each minute: whether it's running a job already, so is given no other. */
@Serializable
private data class WorkerPoll(val busy: Boolean = false, val current: String? = null)

/** What it's answered: a job to run, or none. */
@Serializable
private data class WorkerPolled(val job: WorkJob? = null, val stop: String? = null, val stopClaim: String? = null)

@Serializable
private data class StopCheck(val worker: String, val since: Long, val stoppedAndChecked: Boolean = false)

/** Which credentials the server holds, by name: never a value. */
@Serializable
private data class Credentials(val held: Set<String>)

@Serializable
private data class StateOut(val revision: Long, val stores: List<StoreOut>, val mode: String, val letGo: Map<String, Long> = emptyMap(), val keys: ServiceKeys? = null)

/** More than a page shrunk to what's sent ever comes to. */
private const val MAX_PHOTO_BYTES = 4 * 1024 * 1024L

/** How long a browser keeps a chat photo it's fetched (6.8.0): a week, as its name is always the same photo. */
private const val PHOTO_CACHE_S = 7 * 24 * 3_600

/** Whether [bytes] starts as a JPEG does. */
private fun isJpeg(bytes: ByteArray) = bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()

/** Where the PC's worker asks: the only routes its token opens. */
private const val WORKER_ROUTES = "/api/worker/"

/** The switches' route, the one a phone or the website is answered at while the box is asleep (Q211). */
private const val SWITCHES_ROUTE = "/api/switches"

/** Asleep (Q211), a phone or the website is answered only at the switches, so it can be woken: the rest is refused, and waits on the phone. */
private suspend fun refusedAsleep(web: Web, call: ApplicationCall): Boolean {
    if (!web.graph.switches.asleep || call.request.path() == SWITCHES_ROUTE) return false
    call.respond(HttpStatusCode.ServiceUnavailable, Problem(ASLEEP))
    return true
}

/** More than a job's answer ever comes to: a read of the school's mail is some tens of kilobytes. */
private const val MAX_ANSWER_BYTES = 2 * 1024 * 1024L

private const val SESSION = "__Host-session"
private const val OAUTH = "__Host-oauth"

/** What a seed's told once the server's gone over. */
private const val TAKES_COMMANDS = "The server takes commands now"

/** The same cookies under a plain name, over plain HTTP on a PC, where the browser refuses a `__Host-` one. */
private fun cookie(web: Web, name: String) = if (web.secure) name else name.removePrefix("__Host-")

private val AUTH_LIMIT = RateLimitName("auth")

/** Under the minute most proxies give up on a quiet connection at. */
private val HEARTBEAT = 25.seconds
private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** A branch of the routes that adds nothing to their path: `route("")` would be its parent, and what's installed there would hold for the open routes too. */
private object SignedInSelector : RouteSelector() {
    override suspend fun evaluate(context: RoutingResolveContext, segmentIndex: Int): RouteSelectorEvaluation = RouteSelectorEvaluation.Transparent
}

/** Every route but the few that are open needs a client: a session, or a device's token (W-3, W-16). */
private fun signedIn(graph: ServerGraph, web: Web? = null) = createRouteScopedPlugin("SignedIn") {
    onCall { call ->
        val bearer = call.request.header(HttpHeaders.Authorization)?.removePrefix("Bearer ")?.trim()
        val device = graph.devices.check(bearer, seen = !graph.switches.asleep && !graph.recovering)
        when {
            web == null && device?.kind != Devices.PHONE -> call.respond(HttpStatusCode.Forbidden, Problem("Only the paired phone can recover the server"))
            // A worker's token passes for a phone's nowhere: only the queue's routes are its own, which are no part of what a phone speaks.
            device != null && device.kind == Devices.WORKER -> {
                if (!call.request.path().startsWith(WORKER_ROUTES)) {
                    call.respond(HttpStatusCode.Forbidden, Problem("That isn't the PC's worker's to ask"))
                    return@onCall
                }
                // A sleeping box polls for stops only. An ordinary reply is deferred by ServerGraph.answered.
                val path = call.request.path()
                if (graph.switches.asleep && path != "${WORKER_ROUTES}poll" && !path.startsWith("${WORKER_ROUTES}jobs/")) {
                    call.respond(HttpStatusCode.ServiceUnavailable, Problem(ASLEEP))
                    return@onCall
                }
                call.attributes.put(CLIENT, Client.Worker(device.id))
            }
            device != null -> {
                // A client behind what the server speaks is told so, and carries on from what it holds till it's installed (W-16).
                val protocol = call.request.header(Protocol.HEADER)?.toIntOrNull()
                if (protocol == null || protocol > Protocol.VERSION || protocol < Protocol.VERSION - 1) {
                    call.respond(HttpStatusCode.Conflict, Problem("This client speaks protocol $protocol and the server ${Protocol.VERSION}"))
                    return@onCall
                }
                call.attributes.put(CLIENT, Client.Phone(device.id))
                if (web != null && refusedAsleep(web, call)) return@onCall
            }
            web != null && web.sessions.check(call.session(web), renew = !graph.switches.asleep || call.request.path() == SWITCHES_ROUTE) -> {
                // A cross-site form can't send this header: what changes something needs it.
                if (call.request.httpMethod != HttpMethod.Get && call.request.header("X-Requested-With") == null) {
                    call.respond(HttpStatusCode.Forbidden, Problem("Missing X-Requested-With"))
                    return@onCall
                }
                if (refusedAsleep(web, call)) return@onCall
                // Its use keeps it good here too, or the browser would let it go a month from signing in, however often it's used.
                call.setCookie(web, SESSION, call.session(web).orEmpty(), (Sessions.LIFE_MS / 1000).toInt())
                call.attributes.put(CLIENT, Client.Website)
            }
            else -> call.respond(HttpStatusCode.Unauthorized, Problem("Sign in first"))
        }
    }
}

/**
 * A file put in Files (D-191) from this request's body, named by `name` and of the type it says, from [from]: its length said first and
 * held to, [FileStore.MAX_FILE] at most. The file as a message names it, or null where it was refused, the answer made.
 */
private suspend fun ApplicationCall.putFile(graph: ServerGraph, from: String): ChatFile? {
    val length = request.contentLength()
    if (length == null || length > FileStore.MAX_FILE) {
        respond(HttpStatusCode.PayloadTooLarge, Problem("A file is ${FileStore.MAX_FILE_WORDS} at most"))
        return null
    }
    val name = request.queryParameters["name"].orEmpty()
    val type = request.header(HttpHeaders.ContentType)?.substringBefore(';')?.trim()
    return try {
        withContext(Dispatchers.IO) { receiveChannel().toInputStream().use { graph.files.put(name, type, from, length, it) } }.file
    } catch (refused: FileStore.Refused) {
        respond(HttpStatusCode.BadRequest, Problem(refused.message.orEmpty()))
        null
    }
}

/**
 * File [id] sent whole as a download, under its own name, never kept by a cache on the way. *Delete after downloading* (D-191) is the
 * client's `DELETE` once its copy is whole, as only it knows that.
 */
private suspend fun ApplicationCall.sendFile(graph: ServerGraph, id: String) {
    val kept = graph.files.kept(id)
    val file = graph.files.file(id)
    if (kept == null || file == null) return respond(HttpStatusCode.NotFound, Problem("That file's gone"))
    response.header(HttpHeaders.CacheControl, "no-store")
    response.header(HttpHeaders.ContentDisposition, attachment(kept.name))
    respond(LocalFileContent(file, runCatching { ContentType.parse(kept.type) }.getOrDefault(ContentType.Application.OctetStream)))
}

/** A download's Content-Disposition for [name]: plain where it's plain, and in full by RFC 6266's `filename*`. */
private fun attachment(name: String): String {
    val plain = name.map { if (it.code in 0x20..0x7e && it != '"' && it != '\\') it else '_' }.joinToString("")
    return "attachment; filename=\"$plain\"; filename*=UTF-8''" + URLEncoder.encode(name, Charsets.UTF_8).replace("+", "%20")
}

/** The session a request came with. */
private fun ApplicationCall.session(web: Web): String? = request.cookies[cookie(web, SESSION)]

/** The zone a phone says with each exchange, read before anything's applied or answered: a day is the owner's wherever they are. */
private fun ApplicationCall.heardZone(graph: ServerGraph) {
    if (client is Client.Phone) request.header(Protocol.ZONE_HEADER)?.let(graph.serverClock::setZone)
}

/** Whether a body is past [most] by what it says it is, or doesn't say. */
private fun ApplicationCall.tooLong(most: Long): Boolean = request.contentLength().let { it == null || it > most }

private fun ApplicationCall.setCookie(web: Web, name: String, value: String, maxAge: Int) {
    response.cookies.append(
        Cookie(cookie(web, name), value, CookieEncoding.RAW, maxAge = maxAge, path = "/", secure = web.secure, httpOnly = true, extensions = mapOf("SameSite" to "Lax")),
    )
}

private fun Application.apiFormats() {
    install(ContentNegotiation) { json(json) }
    install(XForwardedHeaders)
    install(SSE)
    install(StatusPages) {
        // A client gone mid-answer failed nothing: it's how an event stream ends, each page left closing one, heard at the next write.
        exception<ChannelWriteException> { _, _ -> }
        exception<Throwable> { call, cause ->
            // Never what a store held, nor a header: the kind of failure and where, not its message.
            Log.w(Log.TAG, "A request failed: ${cause::class.simpleName} at ${cause.stackTrace.firstOrNull { it.className.startsWith("com.thomaswcode") } ?: cause.stackTrace.firstOrNull()}")
            call.respond(HttpStatusCode.InternalServerError, Problem("Something went wrong"))
        }
    }
}

/** The isolated restore sees the phone's seed, the photos it needs and the switch. No pulls, commands, sign-in or worker routes. */
internal fun Application.recoveryApi(graph: ServerGraph) {
    check(graph.recovering)
    apiFormats()
    routing {
        route("/api") {
            get("/version") { call.respond(graph.version()) }
            createChild(SignedInSelector).apply {
                install(signedIn(graph))
                seedRoutes(graph)
            }
        }
    }
}

/** The whole API (docs/spec/server.md §The API). A route turns a request into a call on the graph; none writes a store. */
fun Application.api(web: Web) {
    check(!web.graph.recovering)
    apiFormats()
    install(RateLimit) {
        register(AUTH_LIMIT) {
            rateLimiter(limit = 10, refillPeriod = 1.minutes)
            requestKey { it.request.origin.remoteHost }
        }
    }
    routing {
        route("/api") {
            get("/health") { call.respondText("ok") }
            get("/version") { call.respond(web.graph.version()) }

            rateLimit(AUTH_LIMIT) {
                get("/auth/github") {
                    val state = Tokens.random()
                    val verifier = Tokens.random()
                    call.setCookie(web, OAUTH, "$state.$verifier", 600)
                    call.respondRedirect(web.github.authorizeUrl(state, Tokens.challenge(verifier)))
                }
                get("/auth/callback") {
                    val saved = call.request.cookies[cookie(web, OAUTH)]?.split(".")
                    val state = call.request.queryParameters["state"]
                    val code = call.request.queryParameters["code"]
                    call.setCookie(web, OAUTH, "", 0)
                    if (saved?.size != 2 || state == null || code == null || !Tokens.same(state, saved[0])) {
                        call.respond(HttpStatusCode.BadRequest, Problem("That sign-in didn't start here"))
                        return@get
                    }
                    if (!web.sessions.allows(web.github.userId(code, saved[1]))) {
                        call.respond(HttpStatusCode.Forbidden, Problem("This site is for one account"))
                        return@get
                    }
                    call.setCookie(web, SESSION, web.sessions.start(), (Sessions.LIFE_MS / 1000).toInt())
                    call.respondRedirect("/")
                }
                post("/devices/claim") {
                    if (refusedAsleep(web, call)) return@post
                    val token = web.graph.devices.claim(call.receive<DeviceClaim>())
                    if (token == null) call.respond(HttpStatusCode.Forbidden, Problem("That code isn't right, or it's run out")) else call.respond(token)
                }
                if (web.testing) {
                    // A test's sign-in (the server run with DECRASTINATION_TEST): never in production, where `Main` refuses it.
                    post("/test/signin") {
                        call.setCookie(web, SESSION, web.sessions.start(), 3600)
                        call.respond(Me(true))
                    }
                    post("/test/commands") {
                        web.graph.commandsForATest()
                        call.respond(HttpStatusCode.NoContent)
                    }
                }
            }

            get("/me") { call.respond(Me(web.sessions.check(call.session(web), renew = !web.graph.switches.asleep))) }
            post("/auth/logout") {
                if (call.request.header("X-Requested-With") == null) {
                    call.respond(HttpStatusCode.Forbidden, Problem("Missing X-Requested-With"))
                    return@post
                }
                web.sessions.end(call.session(web))
                call.setCookie(web, SESSION, "", 0)
                call.respond(Me(false))
            }

            createChild(SignedInSelector).apply {
                install(signedIn(web.graph, web))
                signedInRoutes(web)
            }
        }
    }
}

private fun Route.seedRoutes(graph: ServerGraph) {
    post("/stores/seed") {
        val phone = call.client as? Client.Phone ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only a phone seeds"))
        if (graph.mode == ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem(TAKES_COMMANDS))
        // Asked again as it's kept: the switch may have been made while this waited for its body or its turn.
        graph.seed(call.receive<SeedBatch>(), phone.id)?.let { call.respond(it) } ?: call.respond(HttpStatusCode.Conflict, Problem(TAKES_COMMANDS))
    }
    // The phone's last whole seed, the switch made in its transaction (D-141); its answer said again for the same id, in either mode.
    post("/stores/switch") {
        val phone = call.client as? Client.Phone ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only a phone seeds"))
        when (val switched = graph.switchOver(call.receive<SwitchSeed>(), phone.id)) {
            is ServerGraph.Switched.Over -> call.respond(switched.answer)
            is ServerGraph.Switched.Refused -> call.respond(HttpStatusCode.Conflict, Problem(switched.why))
        }
    }
    // A task's photo, a phone's, sent ahead of the command that keeps it, so the server's reading of the task has it (D-148).
    post("/task-photos/{hash}") {
        if (call.client !is Client.Phone) return@post call.respond(HttpStatusCode.Forbidden, Problem("A task's photo comes from the phone"))
        val hash = call.parameters["hash"].orEmpty()
        if (!Photos.HASH.matches(hash)) return@post call.respond(HttpStatusCode.BadRequest, Problem("That isn't a photo's hash"))
        val length = call.request.contentLength()
        if (length == null || length > MAX_PHOTO_BYTES) return@post call.respond(HttpStatusCode.PayloadTooLarge, Problem("That photo's too big"))
        val jpeg = call.receive<ByteArray>()
        if (!isJpeg(jpeg)) return@post call.respond(HttpStatusCode.UnsupportedMediaType, Problem("That isn't a JPEG"))
        if (!graph.keepTaskPhoto(hash, jpeg)) return@post call.respond(HttpStatusCode.BadRequest, Problem("That photo isn't the one its hash names"))
        call.respond(HttpStatusCode.NoContent)
    }
    // A photo for a message of yours (6.8.0), from the phone or the website, sent ahead of the message that names it; and fetched back, so
    // each shows the other's. Its hash, its size and that it's a JPEG checked, as a task's photo's are.
    post("/chat-photos/{hash}") {
        val hash = call.parameters["hash"].orEmpty()
        if (!Photos.HASH.matches(hash)) return@post call.respond(HttpStatusCode.BadRequest, Problem("That isn't a photo's hash"))
        val length = call.request.contentLength()
        if (length == null || length > MAX_PHOTO_BYTES) return@post call.respond(HttpStatusCode.PayloadTooLarge, Problem("That photo's too big"))
        val jpeg = call.receive<ByteArray>()
        if (!isJpeg(jpeg)) return@post call.respond(HttpStatusCode.UnsupportedMediaType, Problem("That isn't a JPEG"))
        if (!graph.keepChatPhoto(hash, jpeg)) return@post call.respond(HttpStatusCode.BadRequest, Problem("That photo isn't the one its hash names"))
        call.respond(HttpStatusCode.NoContent)
    }
}

/** A separate route for a phone that needs its revision checked: an older server would ignore a new header on /commands. */
private suspend fun ApplicationCall.commands(graph: ServerGraph, minimum: Long) {
    if (graph.db.currentRevision() < minimum) return respond(HttpStatusCode.PreconditionFailed, Problem("The server is behind this phone"))
    heardZone(graph)
    // Mirror mode's writer is the phone, by its seeds: a command now would be undone by the next one.
    if (graph.mode != ServerGraph.COMMANDS) return respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
    if (tooLong(Protocol.MAX_COMMANDS_BYTES.toLong())) return respond(HttpStatusCode.PayloadTooLarge, Problem("Those commands are too big"))
    val device = (client as? Client.Phone)?.id ?: Client.WEBSITE
    val batch = receive<CommandBatch>()
    // Receipt ids stay after the payload goes. Only take short ids, even from an older client.
    if (batch.commands.any { it.id.isBlank() || it.id.length > 128 }) return respond(HttpStatusCode.BadRequest, Problem("Invalid command id"))
    // An earlier phone could queue a reset even when its local copy failed. Only a prepared reset can be taken.
    if (client is Client.Phone && batch.commands.any { it.action is ResetData && it.id != request.header(Protocol.PREPARED_RESET) }) {
        return respond(HttpStatusCode.Conflict, Problem("This reset needs checking on an updated phone before it can be sent."))
    }
    try {
        respond(graph.applier.apply(batch, device, minimum, graph.clock.now() - SqliteBackend.COMMANDS_MS))
    } catch (_: CommandApplier.Behind) {
        respond(HttpStatusCode.PreconditionFailed, Problem("The server is behind this phone"))
    } catch (_: CommandApplier.Unknown) {
        respond(HttpStatusCode.Conflict, Problem("An old command has no receipt. Check what happened before letting it go."))
    }
}

private fun Route.signedInRoutes(web: Web) {
    val graph = web.graph
    seedRoutes(graph)
    post("/devices/pair") {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("A device is paired from the website"))
        // A phone's, unless the page asks for the PC's worker's (D-177): what a device is, is given at its pairing.
        call.respond(graph.devices.pair(if (call.request.queryParameters["kind"] == Devices.WORKER) Devices.WORKER else Devices.PHONE))
    }
    get("/devices") {
        if (call.client !is Client.Website) return@get call.respond(HttpStatusCode.Forbidden, Problem("What's paired is the website's to see"))
        call.respond(graph.devices.list())
    }
    get("/devices/stops") {
        if (call.client !is Client.Website) return@get call.respond(HttpStatusCode.Forbidden, Problem("Check stopped jobs on the website"))
        call.respond(graph.revokedStops())
    }
    post("/devices/stops/{job}") {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("Confirm a stop on the website"))
        val check = call.receive<StopCheck>()
        if (!check.stoppedAndChecked) return@post call.respond(HttpStatusCode.BadRequest, Problem("Check every process has stopped and inspect the effects first"))
        if (!graph.confirmRevokedStop(call.parameters["job"].orEmpty(), check.worker, check.since)) {
            return@post call.respond(HttpStatusCode.Conflict, Problem("This run is no longer waiting for confirmation"))
        }
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/devices/{id}") {
        if (call.client !is Client.Website) return@delete call.respond(HttpStatusCode.Forbidden, Problem("A device is revoked from the website"))
        graph.devices.revoke(call.parameters["id"].orEmpty())
        call.respond(HttpStatusCode.NoContent)
    }
    // Where Firebase reaches this phone (W-18): kept in either mode, so it's there when the server applies commands.
    post("/devices/push") {
        val phone = call.client as? Client.Phone ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only a phone is told through Firebase"))
        if (!graph.phones.keep(phone.id, call.receive<PushId>().fid)) return@post call.respond(HttpStatusCode.BadRequest, Problem("That isn't a Firebase Installation ID"))
        call.respond(HttpStatusCode.NoContent)
    }
    // This phone told now, whatever the mode: how it finds out it can be told at once.
    post("/devices/push/test") {
        val phone = call.client as? Client.Phone ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only a phone is told through Firebase"))
        call.respond(graph.phones.test(phone.id, graph.db.currentRevision()))
    }

    // The PC's worker saying it's there, each minute, and taking a job if one waits and it's free (D-177): none while the server mirrors.
    post("/worker/poll") {
        val worker = call.client as? Client.Worker ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only the PC's worker takes jobs"))
        val poll = call.receive<WorkerPoll>()
        val stop = graph.stopFor(worker.id, poll.current)
        // An unrelated result that can't be delivered must never hold up a stop.
        val job = if (stop == null) graph.polled(worker.id, poll.busy || poll.current != null) else null
        call.respond(WorkerPolled(job, stop, stop?.let { graph.queue.claim(worker.id) }))
    }

    // The switches (D-189): read and changed by a phone or the website, the box asleep too, as they're how it's woken (Q211).
    get("/switches") { call.respond(graph.switchesView()) }
    post("/switches") { call.respond(graph.switch(call.receive<SwitchesChange>())) }
    // A job's answer, taken in as the server's own run of it would be: a 404 for one that's no longer the worker's.
    post("/worker/jobs/{id}") {
        val worker = call.client as? Client.Worker ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only the PC's worker answers jobs"))
        val length = call.request.contentLength()
        if (length == null || length > MAX_ANSWER_BYTES) return@post call.respond(HttpStatusCode.PayloadTooLarge, Problem("That answer's too big"))
        try {
            if (!graph.answered(call.parameters["id"].orEmpty(), worker.id, call.receive<WorkAnswer>())) return@post call.respond(HttpStatusCode.NotFound, Problem("That job isn't this worker's to answer"))
        } catch (_: ServerGraph.DeferAnswer) {
            return@post call.respond(HttpStatusCode.ServiceUnavailable, Problem(ASLEEP))
        }
        call.respond(HttpStatusCode.NoContent)
    }
    // What a job on your PC asks of you (D-190): put to you on the phone and the website, its id what the worker waits on; and how it stands.
    post("/worker/asks") {
        val worker = call.client as? Client.Worker ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only the PC's worker asks for its jobs"))
        val ask = call.receive<WorkerAsk>()
        val id = graph.pc.ask(worker.id, ask) ?: return@post if (!graph.pc.canShow(ask)) {
            call.respond(HttpStatusCode.BadRequest, Problem("The whole action must fit on the card. Use up to 40 characters for the tool and 4,000 for the detail."))
        } else {
            call.respond(HttpStatusCode.NotFound, Problem("That job isn't this worker's"))
        }
        call.respond(WorkerAsked(id, "waiting"))
    }
    post("/worker/asks/{id}") {
        val worker = call.client as? Client.Worker ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only the PC's worker asks for its jobs"))
        val id = call.parameters["id"].orEmpty()
        call.respond(WorkerAsked(id, graph.pc.asked(worker.id, id)))
    }
    // A file from the PC to you, and one from Files to the PC (D-191), while it runs a job on your PC.
    post("/worker/files") {
        val worker = call.client as? Client.Worker ?: return@post call.respond(HttpStatusCode.Forbidden, Problem("Only the PC's worker sends its files here"))
        if (graph.queue.taken(call.request.queryParameters["job"].orEmpty(), worker.id)?.kind != PcWork.PC) return@post call.respond(HttpStatusCode.NotFound, Problem("That job isn't this worker's"))
        call.respond(call.putFile(graph, FileStore.FROM_PC) ?: return@post)
    }
    get("/worker/files/{id}") {
        val worker = call.client as? Client.Worker ?: return@get call.respond(HttpStatusCode.Forbidden, Problem("Only the PC's worker fetches its files here"))
        if (graph.queue.taken(call.request.queryParameters["job"].orEmpty(), worker.id)?.kind != PcWork.PC) return@get call.respond(HttpStatusCode.NotFound, Problem("That job isn't this worker's"))
        call.sendFile(graph, call.parameters["id"].orEmpty())
    }

    get("/state") {
        call.heardZone(graph)
        val since = call.request.queryParameters["since"]?.toLongOrNull() ?: 0
        val state = graph.state(since)
        call.respond(StateOut(state.revision, state.stores.map { StoreOut(it.name, it.version, it.revision, json.parseToJsonElement(it.text)) }, graph.mode, state.letGo, graph.serviceKeys()))
    }
    sse("/events") {
        // The heartbeat lets a dropped connection be seen, from either end; a comment, so a client hears nothing new in it.
        heartbeat {
            period = HEARTBEAT
            event = ServerSentEvent(comments = "still here")
        }
        // The revision it's at first: a client knows it's connected, and one that's reconnected catches what it missed.
        coroutineScope {
            val updates = launch {
                graph.revisions.onSubscription { emit(graph.db.currentRevision()) }.collect {
                    if (!graph.switches.asleep) send(ServerSentEvent(data = it.toString(), event = "revision"))
                }
            }
            graph.switches.awaitSleep()
            updates.cancel()
        }
    }

    post("/commands") { call.commands(graph, 0) }
    for (path in listOf("/commands/checked", "/commands/checked-tasks")) post(path) {
        val minimum = call.request.header(Protocol.MIN_REVISION)?.toLongOrNull()?.takeIf { it >= 0 }
            ?: return@post call.respond(HttpStatusCode.BadRequest, Problem("A minimum revision is required"))
        call.commands(graph, minimum)
    }

    // Asked again at your word, outside any command: a call mustn't hold the state's write lock.
    post("/chat/try-again") {
        if (graph.mode != ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
        graph.tryAgain()
        call.respond(HttpStatusCode.NoContent)
    }

    // WhatsApp's messages, the phone's to fill (D-181), in either mode, as they're no store: what's held, by days where it's asked; days
    // each taken whole, and what was heard live. By what a body says it is first, as the photos' routes are.
    get("/messages") {
        if (call.client !is Client.Phone) return@get call.respond(HttpStatusCode.Forbidden, Problem("WhatsApp's messages are the phone's to send"))
        call.respond(graph.messages.held())
    }
    get("/messages/days") {
        if (call.client !is Client.Phone) return@get call.respond(HttpStatusCode.Forbidden, Problem("WhatsApp's messages are the phone's to send"))
        call.respond(graph.messages.days())
    }
    for (path in listOf("/messages/days", "/messages/merge")) post(path) {
        if (call.client !is Client.Phone) return@post call.respond(HttpStatusCode.Forbidden, Problem("WhatsApp's messages are the phone's to send"))
        if (call.tooLong(MessagesWire.MAX_BYTES)) return@post call.respond(HttpStatusCode.PayloadTooLarge, Problem("That's too many messages at once"))
        call.respond(graph.messages.take(call.receive<MessageBatch>(), merge = path == "/messages/merge"))
    }
    // A reset on the phone: by the phone itself, as one mirroring sends no command.
    post("/messages/clear") {
        if (call.client !is Client.Phone) return@post call.respond(HttpStatusCode.Forbidden, Problem("WhatsApp's messages are the phone's to send"))
        graph.messages.clear()
        call.respond(graph.messages.held())
    }
    post("/messages/heard") {
        if (call.client !is Client.Phone) return@post call.respond(HttpStatusCode.Forbidden, Problem("WhatsApp's messages are the phone's to send"))
        if (call.tooLong(MessagesWire.MAX_BYTES)) return@post call.respond(HttpStatusCode.PayloadTooLarge, Problem("That's too many messages at once"))
        call.respond(graph.messages.hear(call.receive<HeardBatch>().messages))
    }

    get("/credentials") {
        if (call.client !is Client.Website) return@get call.respond(HttpStatusCode.Forbidden, Problem("Credentials are the website's"))
        call.respond(Credentials(graph.credentials()))
    }
    post("/credentials") {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("Credentials are the website's"))
        graph.setCredentials(call.receive<Map<String, String>>())
        call.respond(Credentials(graph.credentials()))
    }

    get("/views/work") { call.respond(graph.work()) }
    get("/views/chat") {
        call.respond(graph.chat(call.request.queryParameters["earlier"]?.toIntOrNull() ?: 0, call.request.queryParameters["reach"]))
    }
    get("/views/notices") { call.respond(graph.notices()) }
    get("/views/stats") { call.respond(graph.stats(call.request.queryParameters["period"])) }
    get("/views/week") { call.respond(graph.week()) }
    get("/views/reviews") { call.respond(graph.reviews()) }
    post("/week/check-in") {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("The website's form"))
        if (graph.mode != ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
        call.respond(graph.checkIn(call.receive<CheckInAsk>()))
    }
    get("/record.zip") {
        if (call.client !is Client.Website) return@get call.respond(HttpStatusCode.Forbidden, Problem("The website's download"))
        // Never kept by a cache on the way: it's the whole record.
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"decrastination-record.zip\"")
        call.respondBytes(graph.record(), ContentType.Application.Zip)
    }
    post("/push/subscription") {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("A browser asks for itself"))
        if (graph.mode != ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
        if (!graph.pushes.on) return@post call.respond(HttpStatusCode.Conflict, Problem("The box has no keys for that"))
        if (!graph.pushes.keep(call.receive<PushSubscription>(), Tokens.hash(call.session(web).orEmpty()))) return@post call.respond(HttpStatusCode.BadRequest, Problem("That isn't a push service's address"))
        call.respond(HttpStatusCode.NoContent)
    }
    post("/push/channels") {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("A browser asks for itself"))
        call.respond(PushChannels(graph.pushes.channels(call.receive<PushEndpoint>().endpoint)))
    }
    post("/push/forget") {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("A browser asks for itself"))
        graph.pushes.forget(call.receive<PushEndpoint>().endpoint)
        call.respond(HttpStatusCode.NoContent)
    }
    get("/views/backup") { call.respond(graph.backupView()) }
    get("/views/setup") { call.respond(graph.setup()) }
    get("/backup") {
        if (call.client !is Client.Website) return@get call.respond(HttpStatusCode.Forbidden, Problem("The website's download"))
        val backup = graph.backup() ?: return@get call.respond(HttpStatusCode.Conflict, Problem("It's more than Import reads, so it couldn't be restored"))
        // Never kept by a cache on the way: it's all the app keeps.
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"${graph.backupName()}\"")
        call.respondText(backup, ContentType.Application.Json)
    }
    // The website's, and a phone's: an Import on the phone alone would go at its next pull.
    // A new client never submits a backup to an older server that would change the spending controls immediately.
    for (path in listOf("/backup/import", "/backup/import/keep-controls")) post(path) {
        if (graph.mode != ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
        // By what it says it is first, so nothing that size is read: nothing in front of this limits a body.
        val length = call.request.contentLength()
        if (length == null || length > Backups.MAX_BYTES) return@post call.respond(HttpStatusCode.PayloadTooLarge, Problem(BackupPage.TOO_BIG))
        val by = (call.client as? Client.Phone)?.id ?: Client.WEBSITE
        var preview: RestoreControls? = null
        val said = graph.importBackup(call.receive<ByteArray>().decodeToString(), by) { preview = it }
        if (path == "/backup/import") call.respond(Asked(true, said))
        else call.respond(ImportResult(true, said, preview.takeIf { said.startsWith(BackupService.RESTORED) }))
    }
    for (path in listOf("/backup/copy", "/backup/copy/keep-controls")) post(path) {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("A backup's taken in from the website"))
        if (graph.mode != ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
        var preview: RestoreControls? = null
        val said = graph.restoreCopy(call.receive<CopyAsk>().name) { preview = it }
        if (path == "/backup/copy") call.respond(Asked(true, said))
        else call.respond(ImportResult(true, said, preview.takeIf { said.startsWith(BackupService.RESTORED) }))
    }
    // The website's, and a phone's once it sends commands, as Claude's the server's to ask then (D-142).
    post("/photos/tasks") {
        if (graph.mode != ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
        // By what it says it is first, so nothing that size is read: nothing in front of this limits a body.
        val length = call.request.contentLength()
        if (length == null || length > MAX_PHOTO_BYTES) return@post call.respond(HttpStatusCode.PayloadTooLarge, Problem("That photo's too big"))
        val jpeg = call.receive<ByteArray>()
        if (!isJpeg(jpeg)) return@post call.respond(HttpStatusCode.UnsupportedMediaType, Problem("That isn't a JPEG"))
        graph.readPhoto(jpeg)?.let { call.respond(it) } ?: call.respond(HttpStatusCode.Conflict, Problem("A photo is being read already"))
    }
    get("/chat-photos/{hash}") {
        val hash = call.parameters["hash"].orEmpty()
        val jpeg = hash.takeIf(Photos.HASH::matches)?.let(graph::chatPhoto) ?: return@get call.respond(HttpStatusCode.NotFound, Problem("That photo's gone"))
        // The same name is always the same photo, so the browser keeps it; for this account alone.
        call.response.header(HttpHeaders.CacheControl, "private, max-age=$PHOTO_CACHE_S")
        call.respondBytes(jpeg, ContentType.Image.JPEG)
    }
    // Files (D-191): what's kept, a file put there by you, downloaded (and let go then, where asked) and deleted. Never a worker's: its own are above.
    get("/files") {
        if (call.client is Client.Worker) return@get call.respond(HttpStatusCode.Forbidden, Problem("Files are yours"))
        call.respond(graph.filesView())
    }
    post("/files") {
        if (call.client is Client.Worker) return@post call.respond(HttpStatusCode.Forbidden, Problem("Files are yours"))
        call.respond(call.putFile(graph, FileStore.FROM_YOU) ?: return@post)
    }
    get("/files/{id}") {
        if (call.client is Client.Worker) return@get call.respond(HttpStatusCode.Forbidden, Problem("Files are yours"))
        call.sendFile(graph, call.parameters["id"].orEmpty())
    }
    delete("/files/{id}") {
        if (call.client is Client.Worker) return@delete call.respond(HttpStatusCode.Forbidden, Problem("Files are yours"))
        if (!graph.files.delete(call.parameters["id"].orEmpty())) return@delete call.respond(HttpStatusCode.NotFound, Problem("That file's gone"))
        call.respond(HttpStatusCode.NoContent)
    }
    get("/views/settings") { call.respond(graph.settings()) }
    get("/views/task/{id}") {
        val view = graph.task(call.parameters["id"].orEmpty()) ?: return@get call.respond(HttpStatusCode.NotFound, Problem("That task isn't here"))
        call.respond(view)
    }
    // A phone's Read again once it sends commands, as Claude's the server's to ask then (D-142): the reading's begun, not waited for.
    post("/tasks/{id}/read-again") {
        if (graph.mode != ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
        call.respond(graph.readAgain(call.parameters["id"].orEmpty()))
    }
    post("/tasks/{id}/ask") {
        if (call.client !is Client.Website) return@post call.respond(HttpStatusCode.Forbidden, Problem("A task is asked of from the website"))
        if (graph.mode != ServerGraph.COMMANDS) return@post call.respond(HttpStatusCode.Conflict, Problem("The server is mirroring the phone"))
        call.respond(graph.ask(call.parameters["id"].orEmpty(), call.receive<TaskAsk>()))
    }
}
