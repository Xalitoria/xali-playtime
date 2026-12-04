import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks.Auth
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks.AuthType
import mc.xalitoria.playtime.paper.data.config.MainConfig.Webhooks.Format
import mc.xalitoria.playtime.paper.webhook.HttpWebhookTransport
import mc.xalitoria.playtime.paper.webhook.IncomingActionRequest
import mc.xalitoria.playtime.paper.webhook.IncomingActionResponse
import mc.xalitoria.playtime.paper.webhook.IncomingWebhookHandler
import mc.xalitoria.playtime.paper.webhook.IncomingWebhookServer
import mc.xalitoria.playtime.paper.webhook.WebhookAuth
import mc.xalitoria.playtime.paper.webhook.WebhookDispatcher
import mc.xalitoria.playtime.paper.webhook.WebhookPayload
import mc.xalitoria.playtime.paper.webhook.WebhookReply
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebhookTest {
    private val logger = Logger.getLogger("XaliPlaytime-WebhookTest")
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `auth schemes build and verify headers in constant time and reject NONE`() {
        val body = """{"event":"admin_added"}"""
        val now = 1_700_000_000_000L

        assertFalse(WebhookAuth.verify(Auth(type = AuthType.NONE), { null }, body))

        val bearer = Auth(type = AuthType.BEARER, token = "tok-123")
        val bearerHeaders = WebhookAuth.headersFor(bearer, body, now)
        assertEquals("Bearer tok-123", bearerHeaders["Authorization"])
        assertTrue(WebhookAuth.verify(bearer, { bearerHeaders[it] }, body))
        assertFalse(WebhookAuth.verify(bearer, { "Bearer wrong" }, body))

        val header = Auth(type = AuthType.HEADER, headerName = "X-Api-Key", token = "secret-key")
        val headerHeaders = WebhookAuth.headersFor(header, body, now)
        assertEquals("secret-key", headerHeaders["X-Api-Key"])
        assertTrue(WebhookAuth.verify(header, { headerHeaders[it] }, body))
        assertFalse(WebhookAuth.verify(header, { "wrong" }, body))

        val basic = Auth(type = AuthType.BASIC, username = "admin", password = "pw!")
        val basicHeaders = WebhookAuth.headersFor(basic, body, now)
        assertTrue(basicHeaders["Authorization"]!!.startsWith("Basic "))
        assertTrue(WebhookAuth.verify(basic, { basicHeaders[it] }, body))
        assertFalse(WebhookAuth.verify(basic, { "Basic invalid" }, body))

        val hmac = Auth(type = AuthType.HMAC_SHA256, secret = "s3cr3t")
        val hmacHeaders = WebhookAuth.headersForRequest(hmac, "POST", "/playtime/action?x=1", body, now)
        assertTrue(WebhookAuth.verifyRequest(hmac, { hmacHeaders[it] }, "POST", "/playtime/action?x=1", body, 300, now))
        // Different query string, method, body, or expired timestamp must fail.
        assertFalse(WebhookAuth.verifyRequest(hmac, { hmacHeaders[it] }, "GET", "/playtime/action?x=1", body, 300, now))
        assertFalse(WebhookAuth.verifyRequest(hmac, { hmacHeaders[it] }, "POST", "/playtime/action?x=2", body, 300, now))
        assertFalse(WebhookAuth.verifyRequest(hmac, { hmacHeaders[it] }, "POST", "/playtime/action?x=1", "{}", 300, now))
        assertFalse(WebhookAuth.verifyRequest(hmac, { hmacHeaders[it] }, "POST", "/playtime/action?x=1", body, 60, now + 120_000L))

        assertFailsWith<IllegalArgumentException> { WebhookAuth.headersFor(Auth(type = AuthType.BEARER, token = ""), body) }
        assertFalse("s3cr3t" in hmac.toString(), "Auth.toString must redact secrets")
    }

    @Test
    fun `outgoing dispatcher formats JSON and Discord embeds, filters events, retries 5xx, and respects 429`() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val attempts = AtomicInteger(0)
            val captured = CopyOnWriteArrayList<Pair<Map<String, String>, String>>()
            val dispatcher = WebhookDispatcher(
                config = Webhooks.Outgoing(
                    enabled = true,
                    url = "https://hooks.example.com/playtime",
                    format = Format.JSON,
                    auth = Auth(type = AuthType.BEARER, token = "top-secret"),
                    events = listOf("admin_added"),
                    maxRetries = 2,
                ),
                scope = scope,
                logger = logger,
                transport = { _, headers, body, _ ->
                    captured.add(headers to body)
                    when (attempts.incrementAndGet()) {
                        1 -> WebhookReply(500)
                        2 -> WebhookReply(429, retryAfterMillis = 50L)
                        else -> WebhookReply(204)
                    }
                },
            )
            dispatcher.start()
            dispatcher.emit(event = "player_afk", playerName = "Alice") // filtered out
            dispatcher.emit(event = "admin_added", server = "survival", playerName = "Alice", amountMillis = 60_000L, totalActiveMillis = 120_000L)

            val deadline = System.currentTimeMillis() + 5_000L
            while (attempts.get() < 3 && System.currentTimeMillis() < deadline) delay(25L)
            assertEquals(3, attempts.get())
            assertEquals("Bearer top-secret", captured.last().first["Authorization"])
            val obj = json.parseToJsonElement(captured.last().second).jsonObject
            assertEquals("admin_added", obj["event"]!!.jsonPrimitive.content)
            assertEquals("Alice", obj["playerName"]!!.jsonPrimitive.content)

            // Discord embed formatting check.
            val discord = WebhookDispatcher(
                config = Webhooks.Outgoing(enabled = true, url = "https://discord.com/api/webhooks/1/a", format = Format.DISCORD),
                scope = scope,
                logger = logger,
            )
            val embedBody = discord.serializeBody(
                WebhookPayload(
                    event = "player_reset",
                    timestamp = Instant.now().toString(),
                    server = "survival",
                    playerName = "Bob",
                    detail = "Console reset",
                ),
            )
            val embeds = json.parseToJsonElement(embedBody).jsonObject["embeds"]!!.jsonArray
            assertEquals(1, embeds.size)
            assertEquals("XaliPlaytime: Player reset", embeds[0].jsonObject["title"]!!.jsonPrimitive.content)

            // Retry-After parsing (seconds + HTTP-date).
            val fixedNow = 1_700_000_000_000L
            assertEquals(2500L, HttpWebhookTransport.parseRetryAfterMillis("2.5", fixedNow))
            val futureDate = DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(fixedNow + 10_000L))
            assertEquals(10_000L, HttpWebhookTransport.parseRetryAfterMillis(futureDate, fixedNow))

            dispatcher.close()
            discord.close()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `incoming webhook server refuses NONE auth and serves authenticated GET and POST endpoints`() {
        val dummyHandler = object : IncomingWebhookHandler {
            override suspend fun player(player: String) = if (player == "Alice") """{"name":"Alice","activeMillis":60000}""" else null
            override suspend fun online(includeAll: Boolean) = """{"includeAll":$includeAll,"count":${if (includeAll) 2 else 1}}"""
            override suspend fun leaderboard(scope: String, period: String, limit: Int) = """{"scope":"$scope","period":"$period","limit":$limit}"""
            override suspend fun servers() = """{"servers":[{"server":"survival","displayName":"Survival"}]}"""
            override suspend fun stats() = """{"players":5}"""
            override suspend fun action(request: IncomingActionRequest) = IncomingActionResponse(true, "did ${request.action} for ${request.player}")
        }

        // Refuses NONE auth.
        val insecure = IncomingWebhookServer(
            Webhooks.Incoming(enabled = true, host = "127.0.0.1", port = 0, auth = Auth(type = AuthType.NONE)),
            dummyHandler,
            logger,
        )
        assertFalse(insecure.start())

        // Start with HMAC-SHA256 on ephemeral port.
        val hmacAuth = Auth(type = AuthType.HMAC_SHA256, secret = "webhook-hmac-secret")
        val server = IncomingWebhookServer(
            Webhooks.Incoming(enabled = true, host = "127.0.0.1", port = 0, auth = hmacAuth),
            dummyHandler,
            logger,
        )
        assertTrue(server.start())
        val client = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build()
        val reqTimeout = java.time.Duration.ofSeconds(5)
        try {
            val base = "http://127.0.0.1:${server.boundPort}"

            // /health works without auth.
            val health = client.send(HttpRequest.newBuilder(URI("$base/health")).timeout(reqTimeout).GET().build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(200, health.statusCode())
            assertTrue("ok" in health.body())

            // Unauthorized request rejected.
            val unauth = client.send(HttpRequest.newBuilder(URI("$base/playtime/stats")).timeout(reqTimeout).GET().build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(401, unauth.statusCode())

            // Signed GET endpoints.
            fun signedGet(target: String): HttpResponse<String> {
                val headers = WebhookAuth.headersForRequest(hmacAuth, "GET", target)
                val req = HttpRequest.newBuilder(URI("$base$target")).timeout(reqTimeout).GET()
                headers.forEach { [k, v] -> req.header(k, v) }
                return client.send(req.build(), HttpResponse.BodyHandlers.ofString())
            }

            assertEquals(200, signedGet("/playtime/player?player=Alice").statusCode())
            assertEquals(404, signedGet("/playtime/player?player=Ghost").statusCode())
            assertEquals(400, signedGet("/playtime/player").statusCode())

            val onlineVisible = signedGet("/playtime/online")
            assertEquals(200, onlineVisible.statusCode())
            assertTrue("\"includeAll\":false" in onlineVisible.body())

            val onlineAll = signedGet("/playtime/online?all=true")
            assertEquals(200, onlineAll.statusCode())
            assertTrue("\"includeAll\":true" in onlineAll.body())

            val lb = signedGet("/playtime/leaderboard?scope=server&period=week&limit=5")
            assertEquals(200, lb.statusCode())
            assertTrue("\"scope\":\"server\"" in lb.body() && "\"period\":\"week\"" in lb.body())

            assertEquals(200, signedGet("/playtime/servers").statusCode())
            assertEquals(200, signedGet("/playtime/stats").statusCode())
            assertEquals(404, signedGet("/unknown").statusCode())

            // Signed POST /playtime/action.
            val actionBody = """{"action":"add","player":"Alice","duration":"30m"}"""
            val postHeaders = WebhookAuth.headersForRequest(hmacAuth, "POST", "/playtime/action", actionBody)
            val postReq = HttpRequest.newBuilder(URI("$base/playtime/action"))
                .timeout(reqTimeout)
                .POST(HttpRequest.BodyPublishers.ofString(actionBody))
            postHeaders.forEach { [k, v] -> postReq.header(k, v) }
            val postRes = client.send(postReq.build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(200, postRes.statusCode())
            assertTrue("did add for Alice" in postRes.body())

            // Chunked Transfer-Encoding works cleanly over raw socket.
            val chunkBody = """{"action":"save"}"""
            val chunkHeaders = WebhookAuth.headersForRequest(hmacAuth, "POST", "/playtime/action", chunkBody)
            Socket("127.0.0.1", server.boundPort).use { sock ->
                sock.soTimeout = 5_000
                val raw = buildString {
                    append("POST /playtime/action HTTP/1.1\r\n")
                    append("Host: 127.0.0.1\r\n")
                    append("Transfer-Encoding: chunked\r\n")
                    chunkHeaders.forEach { [k, v] -> append("$k: $v\r\n") }
                    append("\r\n")
                    append(chunkBody.toByteArray().size.toString(16)).append("\r\n")
                    append(chunkBody).append("\r\n")
                    append("0\r\n\r\n")
                }
                sock.getOutputStream().write(raw.toByteArray(Charsets.UTF_8))
                sock.getOutputStream().flush()
                val response = sock.getInputStream().readAllBytes().toString(Charsets.UTF_8)
                assertTrue(response.startsWith("HTTP/1.1 200 OK"), response)
                assertTrue("did save" in response, response)
            }
        } finally {
            server.close()
        }
    }
}
