package dev.jdlocal.jdownloader

import dev.jdlocal.jdownloader.ReflectionSupport.call

data class ConnectionInfo(
    val id: Int,
    val priority: Int,
    val type: String,
    val host: String,
    val port: Int,
    val username: String,
    val enabled: Boolean,
    val activeDownloads: Int,
)

interface ConnectionService {
    fun list(): List<ConnectionInfo>
    fun add(type: String, host: String, port: Int, username: String?, password: String?)
    fun edit(id: Int, type: String, host: String, port: Int, username: String?, password: String?)
    fun setEnabled(id: Int, enabled: Boolean)
    fun setPriority(id: Int, priority: Int)
    fun remove(id: Int)
}

/** Manages JDownloader's persisted proxy selectors without exposing stored passwords. */
class JDownloaderConnectionService : ConnectionService {
    override fun list(): List<ConnectionInfo> = runCatching {
        selectors().mapIndexed { index, selector -> ConnectionInfo(
            id = index,
            priority = index + 1,
            type = runCatching { call(selector, "getType")?.toString() }.getOrNull() ?: "DIRECT",
            host = runCatching { call(selector, "getHost")?.toString() }.getOrNull().orEmpty(),
            port = (runCatching { call(selector, "getPort") }.getOrNull() as? Number)?.toInt() ?: 0,
            username = runCatching { call(selector, "getUser")?.toString() }.getOrNull().orEmpty(),
            enabled = runCatching { call(selector, "isEnabled") as? Boolean }.getOrNull() ?: true,
            activeDownloads = (runCatching { (call(selector, "getSingleDownloadControllers") as? Collection<*>)?.size }.getOrNull() ?: 0),
        ) }
    }.getOrDefault(emptyList())

    override fun add(type: String, host: String, port: Int, username: String?, password: String?) {
        val selector = createSelector(type, host, port, username, password)
        call(controller(), "addProxy", selector)
    }

    override fun edit(id: Int, type: String, host: String, port: Int, username: String?, password: String?) {
        val current = selectors()
        val previous = current.getOrNull(id) ?: throw IllegalArgumentException("Connection no longer exists")
        require(runCatching { call(previous, "getType")?.toString() }.getOrNull() !in setOf("NONE", "DIRECT")) {
            "The direct connection cannot be edited"
        }
        val active = (runCatching { call(previous, "getSingleDownloadControllers") as? Collection<*> }.getOrNull())?.size ?: 0
        require(active == 0) { "This proxy is in use by an active download" }
        val storedPassword = password?.takeIf(String::isNotEmpty)
            ?: runCatching { call(previous, "getPassword")?.toString() }.getOrNull()
        val replacement = createSelector(type, host, port, username, storedPassword)
        runCatching { call(replacement, "setEnabled", call(previous, "isEnabled") as? Boolean ?: true) }
        runCatching { call(previous, "getFilter") }.getOrNull()?.let { filter -> call(replacement, "setFilter", filter) }
        val controller = controller()
        call(controller, "remove", previous)
        call(controller, "setProxy", replacement)
        call(controller, "move", listOf(replacement), id)
    }

    private fun createSelector(type: String, host: String, port: Int, username: String?, password: String?): Any {
        val normalizedType = type.uppercase()
        require(normalizedType in PROXY_TYPES) { "Unsupported proxy type" }
        require(host.isNotBlank()) { "Proxy host must not be empty" }
        require(port in 1..65535) { "Proxy port must be between 1 and 65535" }

        val proxyClass = Class.forName("org.appwork.utils.net.httpconnection.HTTPProxy")
        val typeClass = Class.forName("org.appwork.utils.net.httpconnection.HTTPProxy\$TYPE")
        @Suppress("UNCHECKED_CAST")
        val enumType = java.lang.Enum.valueOf(typeClass as Class<out Enum<*>>, normalizedType)
        val proxy = proxyClass.getConstructor(typeClass, String::class.java, Int::class.javaPrimitiveType)
            .newInstance(enumType, host.trim(), port)
        username?.takeIf(String::isNotBlank)?.let { call(proxy, "setUser", it) }
        password?.takeIf(String::isNotEmpty)?.let { call(proxy, "setPass", it) }
        return call(controller(), "convert", proxy) ?: error("Could not create proxy selector")
    }

    override fun setEnabled(id: Int, enabled: Boolean) {
        val selector = selectors().getOrNull(id) ?: throw IllegalArgumentException("Connection no longer exists")
        call(controller(), "setEnabled", selector, enabled)
    }

    override fun setPriority(id: Int, priority: Int) {
        val current = selectors()
        val selector = current.getOrNull(id) ?: throw IllegalArgumentException("Connection no longer exists")
        require(priority in 1..current.size) { "Priority must be between 1 and ${current.size}" }
        val target = priority - 1
        if (target == id) return
        // ProxyController.move uses the original list's drop boundary. Moving down crosses the selected row.
        val dropRow = if (target > id) target + 1 else target
        call(controller(), "move", listOf(selector), dropRow)
    }

    override fun remove(id: Int) {
        val selector = selectors().getOrNull(id) ?: throw IllegalArgumentException("Connection no longer exists")
        require(runCatching { call(selector, "getType")?.toString() }.getOrNull() !in setOf("NONE", "DIRECT")) {
            "The direct connection cannot be removed"
        }
        call(controller(), "remove", selector)
    }

    private fun controller(): Any = ReflectionSupport.callStatic("jd.controlling.proxy.ProxyController", "getInstance")
        ?: error("JDownloader Connection Manager is unavailable")

    private fun selectors(): List<Any> = (call(controller(), "getList") as? List<*>)?.filterNotNull() ?: emptyList()

    companion object { private val PROXY_TYPES = setOf("HTTP", "HTTPS", "SOCKS4", "SOCKS4A", "SOCKS5") }
}
