package dev.jdlocal.server

import dev.jdlocal.demo.InMemoryGateway
import dev.jdlocal.jdownloader.UpdateService
import dev.jdlocal.jdownloader.UpdateStatus
import dev.jdlocal.jdownloader.ConnectionInfo
import dev.jdlocal.jdownloader.ConnectionService
import dev.jdlocal.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class LocalWebServerTest {
    private lateinit var server: LocalWebServer
    private val client = HttpClient.newHttpClient()
    private lateinit var origin: String
    private val updateService = FakeUpdateService()
    private val connectionService = FakeConnectionService()

    @BeforeEach fun start() {
        server = LocalWebServer(InMemoryGateway(), 0, updateService = updateService, connectionService = connectionService).also(LocalWebServer::start)
        origin = "http://127.0.0.1:${server.boundPort}"
    }

    @AfterEach fun stop() = server.close()

    @Test fun `serves the web app and health endpoint`() {
        val page = get("/")
        assertEquals(200, page.statusCode())
        assertContains(page.body(), "JD Local")
        assertContains(page.headers().firstValue("Content-Security-Policy").orElse(""), "default-src 'self'")

        val health = get("/api/v1/health")
        assertEquals(200, health.statusCode())
        assertContains(health.body(), "\"auth\":false")
    }

    @Test fun `runs an add link and LinkGrabber flow end to end`() {
        val added = post("/api/v1/links", """{"links":"https://example.test/archive.zip","packageName":"Test package"}""")
        assertEquals(202, added.statusCode())
        assertContains(added.body(), "\"accepted\":true")

        val snapshot = get("/api/v1/snapshot?view=linkgrabber")
        assertEquals(200, snapshot.statusCode())
        assertContains(snapshot.body(), "Test package")
        assertContains(snapshot.body(), "archive.zip")
    }

    @Test fun `blocks cross origin writes and non-json requests`() {
        val foreign = post("/api/v1/controller", """{"action":"pause"}""", "https://evil.example")
        assertEquals(403, foreign.statusCode())

        val devOrigin = post("/api/v1/controller", """{"action":"pause"}""", "http://localhost:5173")
        assertEquals(200, devOrigin.statusCode())
        assertEquals("http://localhost:5173", devOrigin.headers().firstValue("Access-Control-Allow-Origin").orElse(null))

        val preflight = HttpRequest.newBuilder(URI.create(origin + "/api/v1/controller"))
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .header("Origin", "http://localhost:5173")
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "content-type")
            .build()
        assertEquals(204, client.send(preflight, HttpResponse.BodyHandlers.ofString()).statusCode())

        val request = HttpRequest.newBuilder(URI.create("$origin/api/v1/controller"))
            .POST(HttpRequest.BodyPublishers.ofString("action=pause"))
            .header("Content-Type", "text/plain")
            .build()
        assertEquals(400, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
    }

    @Test fun `allows explicitly configured reverse proxy origin`() {
        server.close()
        server = LocalWebServer(
            InMemoryGateway(), 0,
            allowedOrigins = setOf("https://web.example.com"),
        ).also(LocalWebServer::start)
        origin = "http://127.0.0.1:${server.boundPort}"

        val response = post("/api/v1/controller", """{"action":"pause"}""", "https://web.example.com")
        assertEquals(200, response.statusCode())
        assertEquals("https://web.example.com", response.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
    }

    @Test fun `reports system details and delegates update actions`() {
        val details = get("/api/v1/system")
        assertEquals(200, details.statusCode())
        assertContains(details.body(), "\"host\":\"127.0.0.1\"")
        assertContains(details.body(), "\"jdRevision\":12345")

        assertEquals(202, post("/api/v1/update", """{"action":"check"}""").statusCode())
        assertEquals(false, updateService.lastInteractive)
        assertEquals(202, post("/api/v1/update", """{"action":"open"}""").statusCode())
        assertEquals(true, updateService.lastInteractive)
    }

    @Test fun `queues archive extraction and manages proxy connections`() {
        val extraction = post("/api/v1/archive", """{"packageIds":[2],"linkIds":[],"password":"secret"}""")
        assertEquals(202, extraction.statusCode())
        assertContains(extraction.body(), "\"archives\":1")

        val connections = get("/api/v1/connections")
        assertEquals(200, connections.statusCode())
        assertContains(connections.body(), "proxy.test")

        assertEquals(200, post("/api/v1/connections", """{"action":"disable","id":0}""").statusCode())
        assertEquals(false, connectionService.items.first().enabled)
        assertEquals(200, post("/api/v1/connections", """{"action":"add","type":"SOCKS5","host":"new.proxy","port":1080}""").statusCode())
        assertEquals("new.proxy", connectionService.items.last().host)
        assertEquals(200, post("/api/v1/connections", """{"action":"priority","id":1,"priority":1}""").statusCode())
        assertEquals("new.proxy", connectionService.items.first().host)
        assertEquals(200, post("/api/v1/connections", """{"action":"edit","id":0,"type":"HTTP","host":"edited.proxy","port":9090}""").statusCode())
        assertEquals("edited.proxy", connectionService.items.first().host)

        val settings = get("/api/v1/settings")
        assertEquals(200, settings.statusCode())
        assertContains(settings.body(), "\"downloadFolder\":\"/downloads\"")
        assertContains(settings.body(), "\"scheduler\"")
        assertEquals(200, post("/api/v1/settings", """{"section":"scheduler","action":"add","name":"Morning","scheduleAction":"START_DOWNLOAD","hour":8,"minute":15}""").statusCode())
        val scheduled = get("/api/v1/settings")
        val scheduleId = Regex("\"id\":(\\d+)").find(scheduled.body())!!.groupValues[1]
        assertEquals(200, post("/api/v1/settings", """{"section":"scheduler","action":"edit","id":$scheduleId,"name":"Edited morning","scheduleAction":"STOP_DOWNLOAD","timeType":"SPECIFICDAYS","timestamp":1700000000,"days":["MONDAY"],"intervalHour":0,"intervalMinute":0}""").statusCode())
        assertContains(get("/api/v1/settings").body(), "Edited morning")

        assertEquals(200, post("/api/v1/settings", """{"section":"accounts","action":"add","host":"example.com","username":"first","password":"secret"}""").statusCode())
        val accountState = get("/api/v1/settings").body()
        val accountsSection = Json.parseObject(accountState)["accounts"] as Map<*, *>
        val firstAccount = (accountsSection["accounts"] as List<*>).first() as Map<*, *>
        val accountId = (firstAccount["id"] as Number).toLong()
        assertEquals(200, post("/api/v1/settings", """{"section":"accounts","action":"edit","id":$accountId,"username":"updated","password":""}""").statusCode())
        assertEquals(200, post("/api/v1/settings", """{"section":"accounts","action":"check","id":$accountId}""").statusCode())
        assertContains(get("/api/v1/settings").body(), "\"username\":\"updated\"")
        assertContains(get("/api/v1/settings").body(), "\"valid\":true")
    }

    private fun get(path: String): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create(origin + path)).GET().build(), HttpResponse.BodyHandlers.ofString()
    )

    private fun post(path: String, body: String, requestOrigin: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create(origin + path))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/json")
        if (requestOrigin != null) builder.header("Origin", requestOrigin)
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private class FakeUpdateService : UpdateService {
        var lastInteractive: Boolean? = null
        override fun status() = UpdateStatus(false, false, true, 12345, 678)
        override fun check(interactive: Boolean) { lastInteractive = interactive }
    }

    private class FakeConnectionService : ConnectionService {
        val items = mutableListOf(ConnectionInfo(0, 1, "HTTP", "proxy.test", 8080, "", true, 0))
        override fun list() = items.mapIndexed { index, item -> item.copy(id = index, priority = index + 1) }
        override fun add(type: String, host: String, port: Int, username: String?, password: String?) {
            items += ConnectionInfo(items.size, items.size + 1, type, host, port, username.orEmpty(), true, 0)
        }
        override fun edit(id: Int, type: String, host: String, port: Int, username: String?, password: String?) {
            items[id] = items[id].copy(type = type, host = host, port = port, username = username.orEmpty())
        }
        override fun setEnabled(id: Int, enabled: Boolean) { items[id] = items[id].copy(enabled = enabled) }
        override fun setPriority(id: Int, priority: Int) {
            val item = items.removeAt(id)
            items.add(priority - 1, item)
        }
        override fun remove(id: Int) { items.removeAt(id) }
    }
}
