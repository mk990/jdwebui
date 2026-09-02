package dev.jdlocal.jdownloader

data class UpdateStatus(
    val available: Boolean,
    val checking: Boolean,
    val updaterReady: Boolean,
    val jdRevision: Int,
    val launcherRevision: Int,
)

interface UpdateService {
    fun status(): UpdateStatus
    fun check(interactive: Boolean)
}

/** Reflection adapter around JDownloader's normal UpdateController. */
class JDownloaderUpdateService : UpdateService {
    override fun status(): UpdateStatus = withController { controller, type ->
        UpdateStatus(
            available = type.getMethod("hasPendingUpdates").invoke(controller) as Boolean,
            checking = type.getMethod("isRunning").invoke(controller) as Boolean,
            updaterReady = type.getMethod("isHandlerSet").invoke(controller) as Boolean,
            jdRevision = (type.getMethod("getInstalledRevisionJD").invoke(controller) as Number).toInt(),
            launcherRevision = (type.getMethod("getInstalledRevisionJDU").invoke(controller) as Number).toInt(),
        )
    } ?: UpdateStatus(false, false, false, 0, 0)

    override fun check(interactive: Boolean) {
        val launched = withController { controller, type ->
            check(type.getMethod("isHandlerSet").invoke(controller) as Boolean) { "JDownloader updater is not ready" }
            Thread({
                if (interactive) type.getMethod("setGuiVisible", Boolean::class.javaPrimitiveType).invoke(controller, true)
                type.getMethod("runUpdateChecker", Boolean::class.javaPrimitiveType).invoke(controller, interactive)
            }, "jd-local-webui-update-check").apply { isDaemon = true; start() }
            true
        }
        check(launched == true) { "JDownloader update controller is unavailable" }
    }

    private fun <T> withController(block: (Any, Class<*>) -> T): T? = runCatching {
        val type = Class.forName("org.jdownloader.updatev2.UpdateController")
        block(type.getMethod("getInstance").invoke(null), type)
    }.getOrNull()
}
