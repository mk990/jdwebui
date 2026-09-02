package dev.jdlocal.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.jdlocal.domain.*
import dev.jdlocal.json.*
import dev.jdlocal.jdownloader.JDownloaderUpdateService
import dev.jdlocal.jdownloader.UpdateService
import dev.jdlocal.jdownloader.ConnectionService
import dev.jdlocal.jdownloader.JDownloaderConnectionService
import dev.jdlocal.jdownloader.InMemorySettingsService
import dev.jdlocal.jdownloader.SettingsService
import dev.jdlocal.jdownloader.AccountService
import dev.jdlocal.jdownloader.InMemoryAccountService
import java.io.Closeable
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class LocalWebServer(
    private val gateway: JDownloaderGateway,
    private val port: Int = DEFAULT_PORT,
    private val bindHost: String = DEFAULT_HOST,
    private val updateService: UpdateService = JDownloaderUpdateService(),
    private val connectionService: ConnectionService = JDownloaderConnectionService(),
    private val settingsService: SettingsService = InMemorySettingsService(bindHost, port),
    private val accountService: AccountService = InMemoryAccountService(),
    private val allowedOrigins: Set<String> = parseOrigins(System.getenv("JDLOCAL_ALLOWED_ORIGINS")),
) : Closeable {
    private var server: HttpServer? = null

    val boundPort: Int get() = server?.address?.port ?: error("Server is not running")

    @Synchronized
    fun start() {
        check(server == null) { "Server is already running" }
        require(bindHost.isNotBlank()) { "Bind host must not be empty" }
        require(port in 0..65535) { "Port must be between 0 and 65535" }
        val instance = HttpServer.create(InetSocketAddress(InetAddress.getByName(bindHost), port), 32)
        instance.createContext("/", ::handle)
        instance.executor = Executors.newCachedThreadPool { task ->
            Thread(task, "jd-local-webui-http").apply { isDaemon = true }
        }
        instance.start()
        server = instance
    }

    @Synchronized
    override fun close() {
        server?.stop(1)
        server = null
    }

    private fun handle(exchange: HttpExchange) {
        try {
            secure(exchange)
            if (exchange.requestMethod == "OPTIONS") {
                exchange.sendResponseHeaders(204, -1)
                return
            }
            when {
                exchange.requestMethod == "GET" && exchange.requestURI.path == "/api/v1/health" ->
                    exchange.json(200, mapOf("ok" to true, "service" to "jd-local-webui", "auth" to false))

                exchange.requestMethod == "GET" && exchange.requestURI.path == "/api/v1/system" ->
                    exchange.json(200, mapOf(
                        "endpoint" to mapOf("host" to bindHost, "port" to boundPort),
                        "update" to updateService.status(),
                    ))

                exchange.requestMethod == "POST" && exchange.requestURI.path == "/api/v1/update" -> {
                    val action = exchange.jsonBody().string("action").orEmpty()
                    require(action == "check" || action == "open") { "Unsupported update action" }
                    updateService.check(interactive = action == "open")
                    exchange.json(202, mapOf("accepted" to true, "interactive" to (action == "open")))
                }

                exchange.requestMethod == "GET" && exchange.requestURI.path == "/api/v1/settings" -> {
                    val general = settingsService.general()
                    val archive = settingsService.archive()
                    val scheduler = settingsService.scheduler()
                    val accounts = accountService.state()
                    exchange.json(200, mapOf(
                        "general" to mapOf(
                            "bindHost" to general.bindHost, "port" to general.port,
                            "downloadFolder" to general.downloadFolder, "maxDownloads" to general.maxDownloads,
                            "maxChunks" to general.maxChunks, "speedLimitEnabled" to general.speedLimitEnabled,
                            "speedLimitKiB" to general.speedLimitKiB, "useAccounts" to general.useAccounts,
                            "hashCheck" to general.hashCheck,
                        ),
                        "archive" to mapOf(
                            "available" to archive.available, "customPathEnabled" to archive.customPathEnabled,
                            "customPath" to archive.customPath, "subPathEnabled" to archive.subPathEnabled,
                            "subPath" to archive.subPath, "deepExtraction" to archive.deepExtraction,
                            "askForPasswords" to archive.askForPasswords, "deleteArchiveLinks" to archive.deleteArchiveLinks,
                            "deleteArchiveFiles" to archive.deleteArchiveFiles, "ifFileExists" to archive.ifFileExists,
                            "passwordCount" to archive.passwordCount,
                        ),
                        "scheduler" to mapOf(
                            "available" to scheduler.available, "enabled" to scheduler.enabled,
                            "entries" to scheduler.entries.map { entry -> mapOf(
                                "id" to entry.id, "name" to entry.name, "enabled" to entry.enabled,
                                "action" to entry.action, "actionId" to entry.actionId, "timeType" to entry.timeType,
                                "timestamp" to entry.timestamp, "days" to entry.days,
                                "intervalHour" to entry.intervalHour, "intervalMinute" to entry.intervalMinute,
                            ) },
                        ),
                        "accounts" to mapOf(
                            "available" to accounts.available,
                            "accounts" to accounts.accounts.map { account -> mapOf(
                                "id" to account.id, "host" to account.host, "username" to account.username,
                                "enabled" to account.enabled, "valid" to account.valid, "checking" to account.checking,
                                "temporaryDisabled" to account.temporaryDisabled, "status" to account.status,
                                "error" to account.error, "accountType" to account.accountType,
                                "trafficLeft" to account.trafficLeft, "trafficMax" to account.trafficMax,
                                "unlimitedTraffic" to account.unlimitedTraffic, "validUntil" to account.validUntil,
                            ) },
                        ),
                    ))
                }

                exchange.requestMethod == "POST" && exchange.requestURI.path == "/api/v1/settings" -> {
                    val body = exchange.jsonBody()
                    when (body.string("section")) {
                        "general" -> settingsService.updateGeneral(dev.jdlocal.jdownloader.GeneralConfig(
                            bindHost = body.string("bindHost").orEmpty(),
                            port = (body["port"] as? Number)?.toInt() ?: 0,
                            downloadFolder = body.string("downloadFolder").orEmpty(),
                            maxDownloads = (body["maxDownloads"] as? Number)?.toInt() ?: 0,
                            maxChunks = (body["maxChunks"] as? Number)?.toInt() ?: 0,
                            speedLimitEnabled = body.boolean("speedLimitEnabled"),
                            speedLimitKiB = (body["speedLimitKiB"] as? Number)?.toInt() ?: 0,
                            useAccounts = body.boolean("useAccounts"), hashCheck = body.boolean("hashCheck"),
                        ))
                        "archive" -> settingsService.updateArchive(dev.jdlocal.jdownloader.ArchiveConfig(
                            available = true,
                            customPathEnabled = body.boolean("customPathEnabled"), customPath = body.string("customPath").orEmpty(),
                            subPathEnabled = body.boolean("subPathEnabled"), subPath = body.string("subPath").orEmpty(),
                            deepExtraction = body.boolean("deepExtraction"), askForPasswords = body.boolean("askForPasswords"),
                            deleteArchiveLinks = body.boolean("deleteArchiveLinks"),
                            deleteArchiveFiles = body.string("deleteArchiveFiles").orEmpty(),
                            ifFileExists = body.string("ifFileExists").orEmpty(),
                        ), body.string("password"))
                        "scheduler" -> when (body.string("action")) {
                            "enable", "disable" -> settingsService.setSchedulerEnabled(body.string("action") == "enable")
                            "add" -> settingsService.addDailySchedule(
                                body.string("name").orEmpty(), body.string("scheduleAction").orEmpty(),
                                (body["hour"] as? Number)?.toInt() ?: -1, (body["minute"] as? Number)?.toInt() ?: -1,
                            )
                            "edit" -> settingsService.editSchedule(
                                (body["id"] as? Number)?.toLong() ?: -1, body.string("name").orEmpty(),
                                body.string("scheduleAction").orEmpty(), body.string("timeType").orEmpty(),
                                (body["timestamp"] as? Number)?.toLong() ?: 0,
                                (body["days"] as? List<*>)?.mapNotNull { it as? String }.orEmpty(),
                                (body["intervalHour"] as? Number)?.toInt() ?: 0,
                                (body["intervalMinute"] as? Number)?.toInt() ?: 0,
                            )
                            "enable-entry", "disable-entry" -> settingsService.setScheduleEnabled(
                                (body["id"] as? Number)?.toLong() ?: -1, body.string("action") == "enable-entry",
                            )
                            "remove" -> settingsService.removeSchedule((body["id"] as? Number)?.toLong() ?: -1)
                            else -> throw IllegalArgumentException("Unsupported scheduler action")
                        }
                        "accounts" -> when (body.string("action")) {
                            "add" -> accountService.add(
                                body.string("host").orEmpty(), body.string("username").orEmpty(), body.string("password").orEmpty(),
                            )
                            "edit" -> accountService.edit(
                                (body["id"] as? Number)?.toLong() ?: -1,
                                body.string("username").orEmpty(), body.string("password"),
                            )
                            "enable", "disable" -> accountService.setEnabled(
                                (body["id"] as? Number)?.toLong() ?: -1, body.string("action") == "enable",
                            )
                            "remove" -> accountService.remove((body["id"] as? Number)?.toLong() ?: -1)
                            "check" -> accountService.check((body["id"] as? Number)?.toLong() ?: -1)
                            else -> throw IllegalArgumentException("Unsupported account action")
                        }
                        else -> throw IllegalArgumentException("Unsupported settings section")
                    }
                    exchange.json(200, mapOf("ok" to true, "restartRequired" to (body.string("section") == "general")))
                }

                exchange.requestMethod == "GET" && exchange.requestURI.path == "/api/v1/connections" ->
                    exchange.json(200, mapOf("connections" to connectionService.list().map { item -> mapOf(
                        "id" to item.id, "priority" to item.priority, "type" to item.type, "host" to item.host, "port" to item.port,
                        "username" to item.username, "enabled" to item.enabled, "activeDownloads" to item.activeDownloads,
                    ) }))

                exchange.requestMethod == "POST" && exchange.requestURI.path == "/api/v1/connections" -> {
                    val body = exchange.jsonBody()
                    when (body.string("action")) {
                        "add" -> connectionService.add(
                            body.string("type").orEmpty(), body.string("host").orEmpty(),
                            (body["port"] as? Number)?.toInt() ?: 0, body.string("username"), body.string("password"),
                        )
                        "edit" -> connectionService.edit(
                            (body["id"] as? Number)?.toInt() ?: -1,
                            body.string("type").orEmpty(), body.string("host").orEmpty(),
                            (body["port"] as? Number)?.toInt() ?: 0, body.string("username"), body.string("password"),
                        )
                        "enable", "disable" -> connectionService.setEnabled(
                            (body["id"] as? Number)?.toInt() ?: -1, body.string("action") == "enable",
                        )
                        "priority" -> connectionService.setPriority(
                            (body["id"] as? Number)?.toInt() ?: -1, (body["priority"] as? Number)?.toInt() ?: -1,
                        )
                        "remove" -> connectionService.remove((body["id"] as? Number)?.toInt() ?: -1)
                        else -> throw IllegalArgumentException("Unsupported connection action")
                    }
                    exchange.json(200, mapOf("ok" to true))
                }

                exchange.requestMethod == "POST" && exchange.requestURI.path == "/api/v1/archive" -> {
                    val body = exchange.jsonBody()
                    val password = body.string("password")?.takeIf(String::isNotEmpty)
                    require(password == null || password.length <= 4096) { "Archive password is too long" }
                    val count = gateway.extract(ArchiveCommand(
                        linkIds = body.longs("linkIds"), packageIds = body.longs("packageIds"),
                        password = password, extractTo = body.string("extractTo")?.takeIf(String::isNotBlank),
                    ))
                    exchange.json(202, mapOf("accepted" to true, "archives" to count))
                }

                exchange.requestMethod == "GET" && exchange.requestURI.path == "/api/v1/snapshot" -> {
                    val view = exchange.requestURI.queryParams()["view"].toView()
                    exchange.json(200, gateway.snapshot(view))
                }

                exchange.requestMethod == "POST" && exchange.requestURI.path == "/api/v1/links" -> {
                    val body = exchange.jsonBody()
                    val links = body.string("links")?.trim().orEmpty()
                    require(links.isNotEmpty()) { "links must not be empty" }
                    require(links.length <= MAX_LINKS_LENGTH) { "links is too large" }
                    val jobId = gateway.addLinks(AddLinksCommand(
                        links = links,
                        packageName = body.string("packageName")?.trim()?.takeIf(String::isNotEmpty),
                        destinationFolder = body.string("destinationFolder")?.trim()?.takeIf(String::isNotEmpty),
                        autoStart = body.boolean("autoStart"),
                    ))
                    exchange.json(202, mapOf("accepted" to true, "jobId" to jobId))
                }

                exchange.requestMethod == "POST" && exchange.requestURI.path == "/api/v1/controller" -> {
                    val action = exchange.jsonBody().string("action").orEmpty()
                    require(action in CONTROLLER_ACTIONS) { "Unsupported controller action" }
                    gateway.control(action)
                    exchange.json(200, mapOf("ok" to true))
                }

                exchange.requestMethod == "POST" && exchange.requestURI.path == "/api/v1/items" -> {
                    val body = exchange.jsonBody()
                    val action = body.string("action").orEmpty()
                    require(action in ITEM_ACTIONS) { "Unsupported item action" }
                    val command = ItemCommand(
                        view = body.string("view").toView(),
                        action = action,
                        linkIds = body.longs("linkIds"),
                        packageIds = body.longs("packageIds"),
                    )
                    require(command.linkIds.isNotEmpty() || command.packageIds.isNotEmpty()) { "Select at least one item" }
                    gateway.mutate(command)
                    exchange.json(200, mapOf("ok" to true))
                }

                exchange.requestURI.path.startsWith("/api/") -> exchange.problem(404, "API route not found")
                exchange.requestMethod == "GET" || exchange.requestMethod == "HEAD" -> serveAsset(exchange)
                else -> exchange.problem(405, "Method not allowed")
            }
        } catch (error: IllegalArgumentException) {
            exchange.problem(400, error.message ?: "Bad request")
        } catch (error: SecurityException) {
            exchange.problem(403, error.message ?: "Forbidden")
        } catch (error: Throwable) {
            error.printStackTrace()
            exchange.problem(500, "JDownloader operation failed")
        } finally {
            exchange.close()
        }
    }

    private fun secure(exchange: HttpExchange) {
        val loopbackOnly = server?.address?.address?.isLoopbackAddress == true
        if (loopbackOnly && !exchange.remoteAddress.address.isLoopbackAddress) {
            throw SecurityException("Loopback clients only")
        }
        val requestAuthority = exchange.requestHeaders.getFirst("Host")
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: throw SecurityException("Host header is required")
        val requestHost = parseHost(requestAuthority)
        if (loopbackOnly && requestHost !in LOOPBACK_HOSTS) throw SecurityException("Invalid Host header")
        val originHeader = exchange.requestHeaders.getFirst("Origin")
        if (originHeader != null) {
            val uri = runCatching { URI(originHeader) }.getOrNull()
                ?: throw SecurityException("Invalid Origin header")
            val originHost = uri.host?.lowercase()
            val originPort = if (uri.port == -1) 80 else uri.port
            val sameConfiguredHost = originHost != null && originHost.equals(requestHost, ignoreCase = true)
            val localDevelopmentOrigin = uri.scheme == "http" && originHost != null && originHost in LOOPBACK_HOSTS
            val sameBoundOrigin = uri.scheme == "http" && sameConfiguredHost && originPort == boundPort
            val explicitlyAllowedOrigin = normalizeOrigin(originHeader) in allowedOrigins
            if (!localDevelopmentOrigin && !sameBoundOrigin && !explicitlyAllowedOrigin) {
                throw SecurityException("Cross-origin writes are not allowed")
            }
            exchange.responseHeaders.set("Access-Control-Allow-Origin", originHeader)
            exchange.responseHeaders.set("Vary", "Origin")
            exchange.responseHeaders.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            exchange.responseHeaders.set("Access-Control-Allow-Headers", "Content-Type")
        }
        if (exchange.requestMethod !in setOf("GET", "HEAD", "OPTIONS")) {
            val contentType = exchange.requestHeaders.getFirst("Content-Type").orEmpty().substringBefore(';').trim()
            if (contentType != "application/json") throw IllegalArgumentException("Content-Type must be application/json")
        }
        exchange.responseHeaders.set("X-Content-Type-Options", "nosniff")
        exchange.responseHeaders.set("Referrer-Policy", "no-referrer")
        exchange.responseHeaders.set("X-Frame-Options", "DENY")
        exchange.responseHeaders.set("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'")
        exchange.responseHeaders.set("Cache-Control", "no-store")
    }

    private fun serveAsset(exchange: HttpExchange) {
        val route = exchange.requestURI.path
        val asset = when (route) {
            "/", "/index.html" -> Asset("/web/index.html", "text/html; charset=utf-8")
            "/app.css" -> Asset("/web/app.css", "text/css; charset=utf-8")
            "/app.js" -> Asset("/web/app.js", "text/javascript; charset=utf-8")
            "/favicon.svg" -> Asset("/web/favicon.svg", "image/svg+xml")
            else -> return exchange.problem(404, "Page not found")
        }
        val bytes = javaClass.getResourceAsStream(asset.resource)?.use { it.readBytes() }
            ?: return exchange.problem(404, "Asset not found")
        exchange.responseHeaders.set("Content-Type", asset.contentType)
        exchange.sendResponseHeaders(200, if (exchange.requestMethod == "HEAD") -1 else bytes.size.toLong())
        if (exchange.requestMethod != "HEAD") exchange.responseBody.use { it.write(bytes) }
    }

    private fun HttpExchange.jsonBody(): Map<String, Any?> {
        val advertised = requestHeaders.getFirst("Content-Length")?.toLongOrNull()
        require(advertised == null || advertised <= MAX_BODY_BYTES) { "Request body is too large" }
        val bytes = requestBody.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (output.size() <= MAX_BODY_BYTES) {
                val count = input.read(buffer, 0, minOf(buffer.size, MAX_BODY_BYTES + 1 - output.size()))
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        require(bytes.size <= MAX_BODY_BYTES) { "Request body is too large" }
        return Json.parseObject(bytes.toString(StandardCharsets.UTF_8))
    }

    private fun HttpExchange.json(status: Int, body: Any?) {
        val bytes = Json.stringify(body).toByteArray(StandardCharsets.UTF_8)
        responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun HttpExchange.problem(status: Int, detail: String) {
        runCatching { json(status, mapOf("error" to mapOf("status" to status, "message" to detail))) }
    }

    private fun URI.queryParams(): Map<String, String> = rawQuery.orEmpty().split('&')
        .filter(String::isNotBlank)
        .associate { entry ->
            val parts = entry.split('=', limit = 2)
            java.net.URLDecoder.decode(parts[0], UTF_8) to java.net.URLDecoder.decode(parts.getOrElse(1) { "" }, UTF_8)
        }

    private fun String?.toView(): QueueView = when (this?.lowercase()) {
        null, "", "downloads" -> QueueView.DOWNLOADS
        "linkgrabber" -> QueueView.LINKGRABBER
        else -> throw IllegalArgumentException("Unknown queue view")
    }

    private data class Asset(val resource: String, val contentType: String)

    private fun parseHost(authority: String): String = when {
        authority.startsWith('[') -> authority.substringAfter('[').substringBefore(']')
        else -> authority.substringBefore(':')
    }.lowercase()

    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 3129
        private const val MAX_BODY_BYTES = 256 * 1024
        private const val MAX_LINKS_LENGTH = 200 * 1024
        private const val UTF_8 = "UTF-8"
        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")

        private fun parseOrigins(value: String?): Set<String> = value.orEmpty()
            .split(',')
            .mapNotNull(::normalizeOrigin)
            .toSet()

        private fun normalizeOrigin(value: String): String? = value.trim()
            .removeSuffix("/")
            .takeIf { it.isNotEmpty() }
        private val CONTROLLER_ACTIONS = setOf("start", "stop", "pause", "resume")
        private val ITEM_ACTIONS = setOf("enable", "disable", "remove", "start")
    }
}
