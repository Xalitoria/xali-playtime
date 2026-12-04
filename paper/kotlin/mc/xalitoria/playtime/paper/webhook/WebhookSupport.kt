package mc.xalitoria.playtime.paper.webhook

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks.Auth
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks.AuthType
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks.Format
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Structured JSON payload sent to outgoing webhooks. */
@Serializable
data class WebhookPayload(
    val event: String,
    val timestamp: String,
    val server: String = "",
    val playerUuid: String = "",
    val playerName: String = "",
    val amountMillis: Long? = null,
    val totalActiveMillis: Long? = null,
    val count: Int? = null,
    val detail: String = "",
)

/** Result of one outgoing webhook HTTP call. */
data class WebhookReply(val status: Int, val retryAfterMillis: Long = 0L)

/** Pluggable HTTP transport for [WebhookDispatcher] so tests run without external network calls. */
fun interface WebhookTransport {
    suspend fun post(uri: URI, headers: Map<String, String>, body: String, timeoutSeconds: Int): WebhookReply
}

/** Authentication header builder and constant-time verifier shared by outgoing and incoming webhooks. */
object WebhookAuth {
    const val HEADER_SIGNATURE = "X-XaliPlaytime-Signature"
    const val HEADER_TIMESTAMP = "X-XaliPlaytime-Timestamp"
    const val SIGNING_VERSION = "v1"

    /** Computes `sha256=<lowercase hex>` over `"<timestamp>.<payload>"`. */
    fun signHmac(secret: String, timestamp: Long, payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal("$timestamp.$payload".toByteArray(Charsets.UTF_8))
        return "sha256=" + digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Versioned canonical signing string for incoming HTTP requests so HMAC covers the HTTP method,
     * full request target (raw path + raw query), and body.
     */
    fun canonicalRequest(method: String, target: String, body: String): String =
        "$SIGNING_VERSION\n${method.uppercase()}\n$target\n$body"

    /** Produces the HTTP headers required to authenticate an outgoing webhook request. */
    fun headersFor(auth: Auth, body: String, nowMillis: Long = System.currentTimeMillis()): Map<String, String> =
        when (auth.type) {
            AuthType.NONE -> emptyMap()
            AuthType.BEARER -> {
                require(auth.token.isNotBlank()) { "webhooks auth.token is required for bearer authentication" }
                mapOf("Authorization" to "Bearer ${auth.token}")
            }
            AuthType.HEADER -> {
                require(auth.headerName.isNotBlank() && auth.token.isNotBlank()) {
                    "webhooks auth.header-name and auth.token are required for header authentication"
                }
                mapOf(auth.headerName to auth.token)
            }
            AuthType.BASIC -> {
                require(auth.username.isNotBlank() || auth.password.isNotBlank()) {
                    "webhooks auth.username/password are required for basic authentication"
                }
                val encoded = Base64.getEncoder().encodeToString("${auth.username}:${auth.password}".toByteArray(Charsets.UTF_8))
                mapOf("Authorization" to "Basic $encoded")
            }
            AuthType.HMAC_SHA256 -> {
                require(auth.secret.isNotBlank()) { "webhooks auth.secret is required for hmac-sha256 authentication" }
                mapOf(
                    HEADER_TIMESTAMP to nowMillis.toString(),
                    HEADER_SIGNATURE to signHmac(auth.secret, nowMillis, body),
                )
            }
        }

    /**
     * Produces the HTTP headers required to call an incoming webhook endpoint ([method] + [target] + [body]).
     * For [AuthType.HMAC_SHA256], signs [canonicalRequest] under [SIGNING_VERSION].
     */
    fun headersForRequest(
        auth: Auth,
        method: String,
        target: String,
        body: String = "",
        nowMillis: Long = System.currentTimeMillis(),
    ): Map<String, String> = when (auth.type) {
        AuthType.HMAC_SHA256 -> headersFor(auth, canonicalRequest(method, target, body), nowMillis)
        else -> headersFor(auth, body, nowMillis)
    }

    /**
     * Constant-time authentication verification for outgoing-style body-only signatures or non-HMAC schemes.
     * Refuses [AuthType.NONE] or blank secrets so an enabled endpoint is never accidentally unauthenticated.
     */
    fun verify(
        auth: Auth,
        headerLookup: (String) -> String?,
        body: String,
        maxSkewSeconds: Long = 300L,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean = when (auth.type) {
        AuthType.NONE -> false
        AuthType.BEARER -> {
            val expected = auth.token.takeIf { it.isNotBlank() } ?: return false
            val raw = headerLookup("Authorization") ?: return false
            if (!raw.startsWith("Bearer ", ignoreCase = true)) return false
            constantTimeEquals(raw.substring(7).trim(), expected)
        }
        AuthType.HEADER -> {
            val header = auth.headerName.takeIf { it.isNotBlank() } ?: return false
            val expected = auth.token.takeIf { it.isNotBlank() } ?: return false
            val actual = headerLookup(header) ?: return false
            constantTimeEquals(actual.trim(), expected)
        }
        AuthType.BASIC -> {
            if (auth.username.isBlank() && auth.password.isBlank()) return false
            val raw = headerLookup("Authorization") ?: return false
            if (!raw.startsWith("Basic ", ignoreCase = true)) return false
            val expected = Base64.getEncoder().encodeToString("${auth.username}:${auth.password}".toByteArray(Charsets.UTF_8))
            constantTimeEquals(raw.substring(6).trim(), expected)
        }
        AuthType.HMAC_SHA256 -> {
            val secret = auth.secret.takeIf { it.isNotBlank() } ?: return false
            val timestamp = headerLookup(HEADER_TIMESTAMP)?.trim()?.toLongOrNull() ?: return false
            if (kotlin.math.abs(nowMillis - timestamp) > maxSkewSeconds * 1000L) return false
            val signature = headerLookup(HEADER_SIGNATURE)?.trim() ?: return false
            val expected = signHmac(secret, timestamp, body)
            constantTimeEquals(signature.lowercase(), expected)
        }
    }

    /**
     * Constant-time authentication verification for incoming HTTP requests, binding [AuthType.HMAC_SHA256]
     * to [method], full [target] (path + query), and [body] via [canonicalRequest].
     */
    fun verifyRequest(
        auth: Auth,
        headerLookup: (String) -> String?,
        method: String,
        target: String,
        body: String,
        maxSkewSeconds: Long = 300L,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean = when (auth.type) {
        AuthType.HMAC_SHA256 -> verify(auth, headerLookup, canonicalRequest(method, target, body), maxSkewSeconds, nowMillis)
        else -> verify(auth, headerLookup, body, maxSkewSeconds, nowMillis)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
}

/** Standard JDK HttpClient transport for outgoing webhooks. */
class HttpWebhookTransport : WebhookTransport {
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    override suspend fun post(uri: URI, headers: Map<String, String>, body: String, timeoutSeconds: Int): WebhookReply {
        val builder = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(timeoutSeconds.coerceAtLeast(1).toLong()))
            .header("Content-Type", "application/json; charset=utf-8")
            .header("User-Agent", "XaliPlaytime")
            .POST(HttpRequest.BodyPublishers.ofString(body, Charsets.UTF_8))
        for ([name, value] in headers) builder.header(name, value)
        val response = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.discarding()).await()
        val retryAfter = if (response.statusCode() == 429) {
            parseRetryAfterMillis(response.headers().firstValue("Retry-After").orElse(null))
        } else 0L
        return WebhookReply(response.statusCode(), retryAfter)
    }

    companion object {
        /** Parses both RFC 9110 forms of `Retry-After`: delay-seconds (integer/decimal) and HTTP-date (RFC 1123). */
        fun parseRetryAfterMillis(header: String?, nowMillis: Long = System.currentTimeMillis()): Long {
            val raw = header?.trim()?.takeIf { it.isNotEmpty() } ?: return 1_000L
            raw.toDoubleOrNull()?.let { seconds ->
                if (!seconds.isNaN() && !seconds.isInfinite()) {
                    return (seconds * 1_000.0).toLong().coerceAtLeast(0L)
                }
            }
            return runCatching {
                val target = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                (target - nowMillis).coerceAtLeast(0L)
            }.getOrDefault(1_000L)
        }
    }
}

/**
 * Asynchronous outgoing webhook dispatcher with bounded queue, authentication headers, Discord embed formatting,
 * RFC 9110 HTTP 429 cooldown & rate-limit respect, and exponential retry backoff.
 */
class WebhookDispatcher(
    private val config: Webhooks.Outgoing,
    private val scope: CoroutineScope,
    private val logger: Logger,
    private val transport: WebhookTransport = HttpWebhookTransport(),
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val json = Json { encodeDefaults = true }
    private val queue = Channel<WebhookPayload>(QUEUE_CAPACITY)
    private var worker: Job? = null
    private val allowedEvents: Set<String> = config.events.mapTo(HashSet()) { it.trim().lowercase() }
    private val endpointUri: URI? = parseEndpointUri(config.url, config.allowInsecureHttp)

    @Volatile
    private var cooldownUntilMillis: Long = 0L

    val active: Boolean
        get() = config.enabled && endpointUri != null

    fun start() {
        if (!config.enabled) return
        val uri = endpointUri
        if (uri == null) {
            logger.warning(
                "Outgoing webhook is enabled but webhooks.outgoing.url is invalid " +
                    "(must be a valid https:// URI with a host, or http:// when allow-insecure-http is true)",
            )
            return
        }
        worker = scope.launch(Dispatchers.IO) {
            for (payload in queue) sendWithRetry(uri, payload)
        }
    }

    fun emit(
        event: String,
        server: String = "",
        playerUuid: String = "",
        playerName: String = "",
        amountMillis: Long? = null,
        totalActiveMillis: Long? = null,
        count: Int? = null,
        detail: String = "",
    ) {
        if (!active) return
        val normalized = event.lowercase()
        if (allowedEvents.isNotEmpty() && normalized !in allowedEvents) return
        val payload = WebhookPayload(
            event = normalized,
            timestamp = Instant.now().toString(),
            server = server,
            playerUuid = playerUuid,
            playerName = playerName,
            amountMillis = amountMillis,
            totalActiveMillis = totalActiveMillis,
            count = count,
            detail = detail,
        )
        if (queue.trySend(payload).isFailure) {
            logger.warning("Outgoing webhook queue is full; dropped '$normalized' event")
        }
    }

    internal fun serializeBody(payload: WebhookPayload): String = when (config.format) {
        Format.JSON -> json.encodeToString(WebhookPayload.serializer(), payload)
        Format.DISCORD -> buildDiscordEmbed(payload)
    }

    private fun buildDiscordEmbed(payload: WebhookPayload): String {
        val color = when (payload.event) {
            "admin_added", "player_active" -> 0x57F287
            "admin_removed", "player_reset", "server_purged", "player_purged", "inactive_purged" -> 0xED4245
            "admin_set", "player_afk" -> 0xFEE75C
            else -> 0x5865F2
        }
        val title = payload.event.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
        val root = buildJsonObject {
            put("embeds", buildJsonArray {
                add(buildJsonObject {
                    put("title", "XaliPlaytime: $title")
                    put("color", color)
                    put("timestamp", payload.timestamp)
                    put("fields", buildJsonArray {
                        if (payload.playerName.isNotBlank() || payload.playerUuid.isNotBlank()) {
                            add(buildJsonObject {
                                put("name", "Player")
                                put("value", payload.playerName.ifBlank { payload.playerUuid })
                                put("inline", true)
                            })
                        }
                        if (payload.server.isNotBlank()) {
                            add(buildJsonObject {
                                put("name", "Server")
                                put("value", payload.server)
                                put("inline", true)
                            })
                        }
                        if (payload.amountMillis != null) {
                            add(buildJsonObject {
                                put("name", "Amount")
                                put("value", "${payload.amountMillis / 1000L}s")
                                put("inline", true)
                            })
                        }
                        if (payload.totalActiveMillis != null) {
                            add(buildJsonObject {
                                put("name", "Total Active")
                                put("value", "${payload.totalActiveMillis / 1000L}s")
                                put("inline", true)
                            })
                        }
                        if (payload.count != null) {
                            add(buildJsonObject {
                                put("name", "Count")
                                put("value", payload.count.toString())
                                put("inline", true)
                            })
                        }
                        if (payload.detail.isNotBlank()) {
                            add(buildJsonObject {
                                put("name", "Detail")
                                put("value", payload.detail.take(1024))
                                put("inline", false)
                            })
                        }
                    })
                    putJsonObject("footer") { put("text", "XaliPlaytime") }
                })
            })
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    private suspend fun sendWithRetry(uri: URI, payload: WebhookPayload) {
        val nowBefore = clock()
        val cooldownRemaining = if (cooldownUntilMillis > nowBefore) cooldownUntilMillis - nowBefore else 0L
        if (cooldownRemaining > MAX_INLINE_RETRY_WAIT_MILLIS) {
            logger.warning("Outgoing webhook is rate-limited for ${cooldownRemaining / 1000L}s; dropped '${payload.event}'")
            return
        }
        if (cooldownRemaining > 0L) delay(cooldownRemaining)

        val body = serializeBody(payload)
        val attempts = config.maxRetries.coerceIn(0, 10) + 1
        var backoffMs = 500L
        for (attempt in 1..attempts) {
            val headers = try {
                WebhookAuth.headersFor(config.auth, body, clock())
            } catch (e: IllegalArgumentException) {
                logger.warning("Outgoing webhook auth misconfigured: ${e.message}")
                return
            }
            val reply = try {
                transport.post(uri, headers, body, config.timeoutSeconds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == attempts) {
                    logger.warning("Outgoing webhook failed after $attempts attempts (${payload.event}): ${e.message}")
                    return
                }
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(10_000L)
                continue
            }
            when {
                reply.status in 200..299 -> return
                reply.status == 429 -> {
                    val fullRetryAfterMs = reply.retryAfterMillis.coerceAtLeast(MIN_RETRY_AFTER_MILLIS)
                    val now = clock()
                    val deadline = if (Long.MAX_VALUE - now < fullRetryAfterMs) Long.MAX_VALUE else now + fullRetryAfterMs
                    cooldownUntilMillis = maxOf(cooldownUntilMillis, deadline)
                    if (attempt < attempts && fullRetryAfterMs <= MAX_INLINE_RETRY_WAIT_MILLIS) {
                        delay(fullRetryAfterMs)
                    } else {
                        logger.warning(
                            "Outgoing webhook rate-limited (HTTP 429, retry-after=${fullRetryAfterMs}ms) for '${payload.event}'; stopping retries for this event",
                        )
                        return
                    }
                }
                reply.status in 500..599 && attempt < attempts -> {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(10_000L)
                }
                else -> {
                    logger.warning("Outgoing webhook returned HTTP ${reply.status} for '${payload.event}'")
                    return
                }
            }
        }
    }

    override fun close() {
        queue.close()
        worker?.cancel()
    }

    companion object {
        private const val QUEUE_CAPACITY = 256
        private const val MIN_RETRY_AFTER_MILLIS = 50L
        internal const val MAX_INLINE_RETRY_WAIT_MILLIS = 60_000L

        /** Normalizes and parses an outgoing webhook URL once; requires an allowed scheme and a non-blank host. */
        fun parseEndpointUri(url: String, allowHttp: Boolean): URI? {
            val trimmed = url.trim()
            if (trimmed.isEmpty()) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val schemeAllowed = scheme == "https" || (allowHttp && scheme == "http")
            if (!schemeAllowed) return null
            if (uri.host.isNullOrBlank()) return null
            return uri
        }

        fun isValidUrl(url: String, allowHttp: Boolean): Boolean = parseEndpointUri(url, allowHttp) != null
    }
}

/** Incoming authenticated webhook action DTO. */
@Serializable
data class IncomingActionRequest(
    val action: String,
    val player: String = "",
    val duration: String = "",
    val millis: Long? = null,
)

/** Incoming webhook JSON response DTO. */
@Serializable
data class IncomingActionResponse(
    val ok: Boolean,
    val message: String,
)

/** Handler invoked by [IncomingWebhookServer] once authentication and JSON decoding succeed. */
interface IncomingWebhookHandler {
    suspend fun player(player: String): String?
    suspend fun online(includeAll: Boolean): String
    suspend fun leaderboard(scope: String, period: String, limit: Int): String
    suspend fun servers(): String
    suspend fun stats(): String
    suspend fun action(request: IncomingActionRequest): IncomingActionResponse
}

/**
 * Optional incoming authenticated HTTP/1.1 webhook server built directly on JDK's [ServerSocket].
 *
 * Refuses to start with `auth.type == NONE` or empty credentials so an enabled endpoint is always protected.
 * Enforces socket-level per-request deadlines without draining unread bodies on rejection or timeout, runs up to
 * [MAX_WORKERS] concurrent requests with a bounded queue, and binds HMAC signing to method + exact raw target + body.
 */
class IncomingWebhookServer(
    private val config: Webhooks.Incoming,
    private val handler: IncomingWebhookHandler,
    private val logger: Logger,
    private val bodyReadTimeoutMillis: Long = DEFAULT_BODY_READ_TIMEOUT_MILLIS,
) : AutoCloseable {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val running = AtomicBoolean(false)
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var executor: ThreadPoolExecutor? = null

    @Volatile
    private var writeWatchdog: ScheduledExecutorService? = null

    @Volatile
    private var acceptThread: Thread? = null

    val boundPort: Int get() = serverSocket?.localPort ?: -1

    fun start(): Boolean {
        if (!config.enabled) return false
        if (!hasValidAuth(config.auth)) {
            logger.warning("Incoming webhook server is enabled but authentication is not configured (type=${config.auth.type}); refusing to start.")
            return false
        }
        val ss = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName(config.host), config.port), SOCKET_BACKLOG)
        }
        val workerFactory = ThreadFactory { runnable ->
            Thread(runnable, "xaliplaytime-webhook-http").apply { isDaemon = true }
        }
        val pool = ThreadPoolExecutor(
            MAX_WORKERS,
            MAX_WORKERS,
            30L,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(MAX_PENDING_REQUESTS),
            workerFactory,
            ThreadPoolExecutor.AbortPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }

        val watchdog = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "xaliplaytime-webhook-timeout").apply { isDaemon = true }
        }
        val acceptor = Thread({ acceptLoop(ss, pool) }, "xaliplaytime-webhook-accept").apply { isDaemon = true }
        serverSocket = ss
        executor = pool
        writeWatchdog = watchdog
        acceptThread = acceptor
        running.set(true)
        try {
            acceptor.start()
        } catch (e: Throwable) {
            close()
            throw e
        }
        logger.info("Incoming authenticated webhook server listening on ${config.host}:${ss.localPort} (auth=${config.auth.type})")
        return true
    }

    private fun acceptLoop(ss: ServerSocket, pool: ThreadPoolExecutor) {
        while (running.get() && !ss.isClosed) {
            val socket = try {
                ss.accept()
            } catch (_: SocketException) {
                break
            } catch (e: IOException) {
                if (!running.get() || ss.isClosed) break
                logger.warning("Incoming webhook accept error: ${e.message}")
                continue
            }
            try {
                pool.execute { handleConnection(socket) }
            } catch (_: RejectedExecutionException) {
                runCatching {
                    socket.soTimeout = WRITE_TIMEOUT_MILLIS
                    respond(socket, socket.getOutputStream(), 503, errorJson("Server busy"))
                }
                runCatching { socket.close() }
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        activeSockets.add(socket)
        try {
            socket.use { conn ->
                conn.tcpNoDelay = true
                val out = conn.getOutputStream()
                val input = BufferedInputStream(conn.getInputStream(), 8192)
                val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(bodyReadTimeoutMillis.coerceAtLeast(100L))
                try {
                    val requestLine = readLineLimited(input, conn, deadlineNanos, MAX_REQUEST_LINE_BYTES)
                        ?: return
                    val parts = requestLine.split(' ')
                    if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) {
                        return respond(conn, out, 400, errorJson("Malformed HTTP request line"))
                    }
                    val method = parts[0].uppercase()
                    val rawTarget = parts[1].substringBefore('#')
                    val headers = readHeaders(input, conn, deadlineNanos)
                    val target = normalizeTarget(rawTarget)
                        ?: return respond(conn, out, 400, errorJson("Malformed request target"))
                    val qIdx = target.indexOf('?')
                    val path = if (qIdx >= 0) target.substring(0, qIdx) else target
                    val rawQuery = if (qIdx >= 0) target.substring(qIdx + 1) else null

                    when (path) {
                        "/health" -> {
                            if (method != "GET") respond(conn, out, 405, errorJson("Method not allowed"))
                            else respond(conn, out, 200, """{"ok":true,"status":"ok"}""")
                        }
                        "/playtime/player" -> handlePlayer(conn, method, target, rawQuery, headers, out)
                        "/playtime/online" -> handleOnline(conn, method, target, rawQuery, headers, out)
                        "/playtime/leaderboard" -> handleLeaderboard(conn, method, target, rawQuery, headers, out)
                        "/playtime/servers" -> handleServers(conn, method, target, headers, out)
                        "/playtime/stats" -> handleStats(conn, method, target, headers, out)
                        "/playtime/action" -> handleAction(method, target, headers, input, conn, deadlineNanos, out)
                        else -> respond(conn, out, 404, errorJson("Not found"))
                    }
                } catch (_: SocketTimeoutException) {
                    runCatching { conn.soTimeout = WRITE_TIMEOUT_MILLIS }
                    respond(conn, out, 408, errorJson("Request body timeout"))
                } catch (_: PayloadTooLargeException) {
                    runCatching { conn.soTimeout = WRITE_TIMEOUT_MILLIS }
                    respond(conn, out, 413, errorJson("Payload too large"))
                } catch (e: BadRequestException) {
                    runCatching { conn.soTimeout = WRITE_TIMEOUT_MILLIS }
                    respond(conn, out, 400, errorJson(e.message ?: "Bad request"))
                } catch (_: IOException) {
                    // Client disconnected mid-request.
                }
            }
        } finally {
            activeSockets.remove(socket)
        }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> =
        rawQuery.orEmpty().split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else {
                    val decoded = runCatching { URLDecoder.decode(part.substring(idx + 1), Charsets.UTF_8) }.getOrNull()
                        ?: throw BadRequestException("Invalid query encoding")
                    part.substring(0, idx) to decoded
                }
            }
            .toMap()

    private fun handlePlayer(socket: Socket, method: String, target: String, rawQuery: String?, headers: Map<String, List<String>>, out: OutputStream) {
        if (method != "GET") return respond(socket, out, 405, errorJson("Method not allowed"))
        if (!authorize(method, headers, target, "")) return respond(socket, out, 401, errorJson("Unauthorized"))
        val player = parseQuery(rawQuery)["player"]?.trim().orEmpty()
        if (player.isEmpty()) return respond(socket, out, 400, errorJson("Missing 'player' query parameter"))
        val body = runCatching { runBlocking { handler.player(player) } }
            .onFailure { logger.warning("Incoming webhook /playtime/player error: ${it.message}") }
            .getOrElse { return respond(socket, out, 500, errorJson("Internal server error")) }
        if (body == null) respond(socket, out, 404, errorJson("Player not found"))
        else respond(socket, out, 200, body)
    }

    private fun handleOnline(socket: Socket, method: String, target: String, rawQuery: String?, headers: Map<String, List<String>>, out: OutputStream) {
        if (method != "GET") return respond(socket, out, 405, errorJson("Method not allowed"))
        if (!authorize(method, headers, target, "")) return respond(socket, out, 401, errorJson("Unauthorized"))
        val includeAll = parseQuery(rawQuery)["all"]?.equals("true", ignoreCase = true) == true
        val body = runCatching { runBlocking { handler.online(includeAll) } }
            .onFailure { logger.warning("Incoming webhook /playtime/online error: ${it.message}") }
            .getOrElse { return respond(socket, out, 500, errorJson("Internal server error")) }
        respond(socket, out, 200, body)
    }

    private fun handleLeaderboard(socket: Socket, method: String, target: String, rawQuery: String?, headers: Map<String, List<String>>, out: OutputStream) {
        if (method != "GET") return respond(socket, out, 405, errorJson("Method not allowed"))
        if (!authorize(method, headers, target, "")) return respond(socket, out, 401, errorJson("Unauthorized"))
        val params = parseQuery(rawQuery)
        val scope = params["scope"]?.trim()?.ifEmpty { "network" } ?: "network"
        val period = params["period"]?.trim()?.ifEmpty { "all" } ?: "all"
        val limit = (params["limit"]?.toIntOrNull() ?: 10).coerceIn(1, 100)
        val body = runCatching { runBlocking { handler.leaderboard(scope, period, limit) } }
            .onFailure { logger.warning("Incoming webhook /playtime/leaderboard error: ${it.message}") }
            .getOrElse { return respond(socket, out, 500, errorJson("Internal server error")) }
        respond(socket, out, 200, body)
    }

    private fun handleServers(socket: Socket, method: String, target: String, headers: Map<String, List<String>>, out: OutputStream) {
        if (method != "GET") return respond(socket, out, 405, errorJson("Method not allowed"))
        if (!authorize(method, headers, target, "")) return respond(socket, out, 401, errorJson("Unauthorized"))
        val body = runCatching { runBlocking { handler.servers() } }
            .onFailure { logger.warning("Incoming webhook /playtime/servers error: ${it.message}") }
            .getOrElse { return respond(socket, out, 500, errorJson("Internal server error")) }
        respond(socket, out, 200, body)
    }

    private fun handleStats(socket: Socket, method: String, target: String, headers: Map<String, List<String>>, out: OutputStream) {
        if (method != "GET") return respond(socket, out, 405, errorJson("Method not allowed"))
        if (!authorize(method, headers, target, "")) return respond(socket, out, 401, errorJson("Unauthorized"))
        val body = runCatching { runBlocking { handler.stats() } }
            .onFailure { logger.warning("Incoming webhook /playtime/stats error: ${it.message}") }
            .getOrElse { return respond(socket, out, 500, errorJson("Internal server error")) }
        respond(socket, out, 200, body)
    }

    private fun handleAction(
        method: String,
        target: String,
        headers: Map<String, List<String>>,
        input: InputStream,
        socket: Socket,
        deadlineNanos: Long,
        out: OutputStream,
    ) {
        if (method != "POST") return respond(socket, out, 405, errorJson("Method not allowed"))
        // Reject non-HMAC unauthenticated requests before reading any request body bytes.
        if (config.auth.type != AuthType.HMAC_SHA256 && !authorize(method, headers, target, "")) {
            return respond(socket, out, 401, errorJson("Unauthorized"))
        }
        val chunked = isChunked(headers)
        val contentLength = parseContentLength(headers)
        if (contentLength != null && contentLength > MAX_BODY_BYTES) {
            return respond(socket, out, 413, errorJson("Payload too large"))
        }
        if (headers["expect"]?.any { it.equals("100-continue", ignoreCase = true) } == true) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
        val rawBytes = when {
            chunked -> readChunkedBody(input, socket, deadlineNanos)
            contentLength != null -> readFixedBody(input, socket, contentLength.toInt(), deadlineNanos)
            else -> ByteArray(0)
        }
        val body = String(rawBytes, Charsets.UTF_8)
        if (config.auth.type == AuthType.HMAC_SHA256 && !authorize(method, headers, target, body)) {
            return respond(socket, out, 401, errorJson("Unauthorized"))
        }
        val request = try {
            json.decodeFromString(IncomingActionRequest.serializer(), body)
        } catch (e: Exception) {
            return respond(socket, out, 400, errorJson("Invalid JSON: ${e.message}"))
        }
        val result = runCatching { runBlocking { handler.action(request) } }
            .onFailure { logger.warning("Incoming webhook /playtime/action error: ${it.message}") }
            .getOrElse { return respond(socket, out, 500, errorJson("Internal server error")) }
        respond(socket, out, if (result.ok) 200 else 400, json.encodeToString(IncomingActionResponse.serializer(), result))
    }

    private fun normalizeTarget(rawTarget: String): String? {
        if (rawTarget.startsWith('/')) return rawTarget
        val uri = runCatching { URI(rawTarget) }.getOrNull() ?: return null
        val path = uri.rawPath?.takeIf { it.startsWith('/') } ?: return null
        val query = uri.rawQuery
        return if (query == null) path else "$path?$query"
    }

    private fun readHeaders(input: InputStream, socket: Socket, deadlineNanos: Long): Map<String, List<String>> {
        val headers = LinkedHashMap<String, MutableList<String>>()
        var totalBytes = 0
        var count = 0
        while (true) {
            val line = readLineLimited(input, socket, deadlineNanos, MAX_HEADER_LINE_BYTES)
                ?: throw BadRequestException("Unexpected EOF while reading headers")
            if (line.isEmpty()) break
            count++
            totalBytes += line.length + 2
            if (count > MAX_HEADERS || totalBytes > MAX_HEADER_BYTES) {
                throw BadRequestException("Request headers too large")
            }
            val colon = line.indexOf(':')
            if (colon <= 0) throw BadRequestException("Malformed header")
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            headers.computeIfAbsent(name) { mutableListOf() }.add(value)
        }
        return headers
    }

    private fun isChunked(headers: Map<String, List<String>>): Boolean =
        headers["transfer-encoding"].orEmpty().any { header ->
            header.split(',').any { it.trim().equals("chunked", ignoreCase = true) }
        }

    private fun parseContentLength(headers: Map<String, List<String>>): Long? {
        val values = headers["content-length"] ?: return null
        var parsed: Long? = null
        for (raw in values) {
            for (part in raw.split(',')) {
                val n = part.trim().toLongOrNull() ?: throw BadRequestException("Invalid Content-Length")
                if (n < 0L) throw BadRequestException("Invalid Content-Length")
                if (parsed != null && parsed != n) throw BadRequestException("Conflicting Content-Length")
                parsed = n
            }
        }
        return parsed
    }

    private fun readFixedBody(input: InputStream, socket: Socket, length: Int, deadlineNanos: Long): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            applyRemainingTimeout(socket, deadlineNanos)
            val n = input.read(result, offset, length - offset)
            if (n == -1) throw BadRequestException("Truncated request body")
            offset += n
        }
        return result
    }

    private fun readChunkedBody(input: InputStream, socket: Socket, deadlineNanos: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val sizeLine = readLineLimited(input, socket, deadlineNanos, MAX_HEADER_LINE_BYTES)
                ?: throw BadRequestException("Truncated chunked body")
            val sizeHex = sizeLine.substringBefore(';').trim()
            val size = sizeHex.toIntOrNull(16) ?: throw BadRequestException("Invalid chunk size")
            if (size < 0) throw BadRequestException("Invalid chunk size")
            if (size == 0) {
                while (true) {
                    val trailer = readLineLimited(input, socket, deadlineNanos, MAX_HEADER_LINE_BYTES) ?: break
                    if (trailer.isEmpty()) break
                }
                return out.toByteArray()
            }
            if (size > MAX_BODY_BYTES - out.size()) throw PayloadTooLargeException()
            var remaining = size
            while (remaining > 0) {
                applyRemainingTimeout(socket, deadlineNanos)
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n == -1) throw BadRequestException("Truncated chunk data")
                out.write(buf, 0, n)
                remaining -= n
            }
            val crlf = readLineLimited(input, socket, deadlineNanos, 4)
            if (crlf == null || crlf.isNotEmpty()) throw BadRequestException("Malformed chunk terminator")
        }
    }

    private fun readLineLimited(input: InputStream, socket: Socket, deadlineNanos: Long, maxBytes: Int): String? {
        val bytes = ByteArrayOutputStream(128)
        while (true) {
            applyRemainingTimeout(socket, deadlineNanos)
            val b = input.read()
            if (b == -1) return if (bytes.size() == 0) null else bytes.toString(Charsets.ISO_8859_1)
            if (b == '\n'.code) {
                val raw = bytes.toByteArray()
                val len = if (raw.isNotEmpty() && raw[raw.size - 1] == '\r'.code.toByte()) raw.size - 1 else raw.size
                return String(raw, 0, len, Charsets.ISO_8859_1)
            }
            if (bytes.size() >= maxBytes) throw BadRequestException("Line exceeds limit")
            bytes.write(b)
        }
    }

    private fun applyRemainingTimeout(socket: Socket, deadlineNanos: Long) {
        val remainingNanos = deadlineNanos - System.nanoTime()
        if (remainingNanos <= 0L) throw SocketTimeoutException("Request deadline exceeded")
        // Round up to >= 1ms because Socket.soTimeout = 0 means infinite blocking.
        val remainingMs = ((remainingNanos + 999_999L) / 1_000_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        socket.soTimeout = remainingMs
    }

    private fun authorize(method: String, headers: Map<String, List<String>>, target: String, body: String): Boolean =
        WebhookAuth.verifyRequest(
            auth = config.auth,
            headerLookup = { name -> headers[name.lowercase()]?.firstOrNull() },
            method = method,
            target = target,
            body = body,
            maxSkewSeconds = config.maxTimestampSkewSeconds.coerceAtLeast(1L),
        )

    private fun errorJson(message: String): String =
        json.encodeToString(IncomingActionResponse.serializer(), IncomingActionResponse(ok = false, message = message))

    private fun respond(socket: Socket, out: OutputStream, status: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reasonPhrase(status)).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        // Enforce a hard write deadline by closing the socket if a stalled client stops reading.
        val timeoutTask = writeWatchdog?.schedule(
            { runCatching { socket.close() } },
            WRITE_TIMEOUT_MILLIS.toLong(),
            TimeUnit.MILLISECONDS,
        )
        try {
            out.write(header)
            out.write(bytes)
            out.flush()
        } catch (_: IOException) {
            // Client already closed connection or write deadline closed the socket.
        } finally {
            timeoutTask?.cancel(false)
        }
    }

    private fun reasonPhrase(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        408 -> "Request Timeout"
        413 -> "Payload Too Large"
        500 -> "Internal Server Error"
        503 -> "Service Unavailable"
        else -> "Error"
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        // Close all in-flight client sockets so blocked workers unblock immediately on shutdown.
        for (socket in activeSockets) runCatching { socket.close() }
        activeSockets.clear()
        acceptThread?.interrupt()
        acceptThread = null
        writeWatchdog?.shutdownNow()
        writeWatchdog = null
        executor?.shutdownNow()
        executor = null
    }

    private class PayloadTooLargeException : RuntimeException()
    private class BadRequestException(message: String) : RuntimeException(message)

    companion object {
        private const val MAX_BODY_BYTES = 64 * 1024
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_HEADER_LINE_BYTES = 4096
        private const val MAX_REQUEST_LINE_BYTES = 4096
        private const val MAX_HEADERS = 64
        private const val MAX_WORKERS = 4
        private const val MAX_PENDING_REQUESTS = 32
        private const val SOCKET_BACKLOG = 32
        private const val WRITE_TIMEOUT_MILLIS = 5_000
        internal const val DEFAULT_BODY_READ_TIMEOUT_MILLIS = 5_000L

        /** Returns true only when [auth] is a non-NONE scheme with non-blank credentials. */
        fun hasValidAuth(auth: Auth): Boolean = when (auth.type) {
            AuthType.NONE -> false
            AuthType.BEARER -> auth.token.isNotBlank()
            AuthType.HEADER -> auth.headerName.isNotBlank() && auth.token.isNotBlank()
            AuthType.BASIC -> auth.username.isNotBlank() || auth.password.isNotBlank()
            AuthType.HMAC_SHA256 -> auth.secret.isNotBlank()
        }
    }
}
