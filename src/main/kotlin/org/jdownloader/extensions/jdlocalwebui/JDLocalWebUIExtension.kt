package org.jdownloader.extensions.jdlocalwebui

import dev.jdlocal.jdownloader.JDownloaderGateway
import dev.jdlocal.jdownloader.JDownloaderSettingsService
import dev.jdlocal.jdownloader.JDownloaderAccountService
import dev.jdlocal.server.LocalWebServer
import jd.plugins.AddonPanel
import org.appwork.txtresource.TranslateInterface
import org.jdownloader.extensions.AbstractExtension
import org.jdownloader.extensions.ExtensionConfigPanel
import org.jdownloader.extensions.StartException
import org.jdownloader.extensions.StopException

/** JDownloader extension entry point. No authentication and loopback-only. */
class JDLocalWebUIExtension : AbstractExtension<JDLocalWebUIConfig, TranslateInterface>() {
    @Volatile private var webServer: LocalWebServer? = null
    @Volatile private var configPanel: JDLocalWebUIConfigPanel? = null

    override fun initExtension() {
        configPanel = JDLocalWebUIConfigPanel(this)
    }

    @Synchronized
    @Throws(StartException::class)
    override fun start() {
        try {
            startServer(settings.bindHost, settings.port)
        } catch (error: Throwable) {
            throw StartException(error)
        }
    }

    @Synchronized
    @Throws(StopException::class)
    override fun stop() {
        try {
            webServer?.close()
            webServer = null
        } catch (error: Throwable) {
            throw StopException(error)
        }
    }

    override fun getIconKey(): String = "folder_add"
    override fun getName(): String = "JD Local Web UI"
    override fun isDefaultEnabled(): Boolean = true
    override fun isHeadlessRunnable(): Boolean = true
    override fun hasConfigPanel(): Boolean = true
    override fun getConfigPanel(): ExtensionConfigPanel<*>? = configPanel
    override fun getGUI(): AddonPanel<JDLocalWebUIExtension>? = null
    override fun getDescription(): String = "Private, local-first Web UI and HTTP API"

    @Synchronized
    fun applyEndpoint(hostValue: String, port: Int) {
        val host = hostValue.trim()
        require(host.isNotEmpty()) { "Bind host must not be empty." }
        require(port in 1..65535) { "Port must be between 1 and 65535." }

        val previousHost = settings.bindHost.normalizedHost()
        val previousPort = settings.port.normalizedPort()
        if (host == previousHost && port == previousPort) return

        settings.bindHost = host
        settings.port = port
        if (!isEnabled) return

        webServer?.close()
        webServer = null
        try {
            startServer(host, port)
        } catch (error: Throwable) {
            settings.bindHost = previousHost
            settings.port = previousPort
            runCatching { startServer(previousHost, previousPort) }
            throw IllegalArgumentException("Could not bind to $host:$port: ${error.message ?: error.javaClass.simpleName}", error)
        }
    }

    private fun startServer(hostValue: String?, portValue: Int) {
        val host = hostValue.normalizedHost()
        val port = portValue.normalizedPort()
        LocalWebServer(
            JDownloaderGateway(), port, host,
            settingsService = JDownloaderSettingsService(settings),
            accountService = JDownloaderAccountService(),
        ).also { it.start(); webServer = it }
    }

    private fun String?.normalizedHost(): String = this?.trim()?.takeIf(String::isNotEmpty) ?: LocalWebServer.DEFAULT_HOST
    private fun Int.normalizedPort(): Int = takeIf { it in 1..65535 } ?: LocalWebServer.DEFAULT_PORT
}
