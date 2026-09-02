package dev.jdlocal.jdownloader

import dev.jdlocal.jdownloader.ReflectionSupport.call
import dev.jdlocal.jdownloader.ReflectionSupport.callStatic

data class AccountItem(
    val id: Long,
    val host: String,
    val username: String,
    val enabled: Boolean,
    val valid: Boolean,
    val checking: Boolean,
    val temporaryDisabled: Boolean,
    val status: String,
    val error: String,
    val accountType: String,
    val trafficLeft: Long,
    val trafficMax: Long,
    val unlimitedTraffic: Boolean,
    val validUntil: Long,
)

data class AccountManagerState(val available: Boolean, val accounts: List<AccountItem> = emptyList())

interface AccountService {
    fun state(): AccountManagerState
    fun add(host: String, username: String, password: String)
    fun edit(id: Long, username: String, password: String?)
    fun setEnabled(id: Long, enabled: Boolean)
    fun remove(id: Long)
    fun check(id: Long)
}

/** Manages JDownloader accounts without ever returning stored passwords. */
class JDownloaderAccountService : AccountService {
    override fun state(): AccountManagerState = runCatching {
        AccountManagerState(available = true, accounts = accounts().map(::toItem))
    }.getOrElse { AccountManagerState(available = false) }

    override fun add(host: String, username: String, password: String) {
        validate(host, username, password)
        val account = Class.forName("jd.plugins.Account")
            .getConstructor(String::class.java, String::class.java)
            .newInstance(username.trim(), password)
        call(account, "setHoster", host.trim().lowercase())
        require(call(controller(), "addAccount", account, true) != null) { "No JDownloader host plugin was found for this account" }
    }

    override fun edit(id: Long, username: String, password: String?) {
        require(username.isNotBlank() && username.length <= 512) { "Username is required" }
        password?.let { require(it.length <= 4096) { "Password is too long" } }
        val account = account(id)
        call(account, "setUser", username.trim())
        password?.takeIf(String::isNotEmpty)?.let { call(account, "setPass", it) }
    }

    override fun setEnabled(id: Long, enabled: Boolean) {
        call(account(id), "setEnabled", enabled, true)
    }

    override fun remove(id: Long) {
        require(call(controller(), "removeAccount", account(id)) as? Boolean == true) { "Account could not be removed" }
    }

    override fun check(id: Long) {
        val selected = account(id)
        Thread({
            runCatching { call(controller(), "updateAccountInfo", selected, true) }
        }, "jd-local-account-check").apply { isDaemon = true }.start()
    }

    private fun toItem(account: Any): AccountItem {
        val info = call(account, "getAccountInfo")
        val identifier = call(account, "getId")
        return AccountItem(
            id = (identifier?.let { call(it, "getID") } as? Number)?.toLong() ?: 0,
            host = call(account, "getHoster")?.toString().orEmpty(),
            username = call(account, "getUser")?.toString().orEmpty(),
            enabled = bool(account, "isEnabled", true),
            valid = bool(account, "isValid", false),
            checking = bool(account, "isChecking", false),
            temporaryDisabled = bool(account, "isTempDisabled", false),
            status = info?.let { call(it, "getStatus")?.toString() }.orEmpty(),
            error = call(account, "getErrorString")?.toString().orEmpty().ifBlank { call(account, "getError")?.toString().orEmpty() },
            accountType = call(account, "getType")?.toString().orEmpty(),
            trafficLeft = (info?.let { call(it, "getTrafficLeft") } as? Number)?.toLong() ?: -1,
            trafficMax = (info?.let { call(it, "getTrafficMax") } as? Number)?.toLong() ?: -1,
            unlimitedTraffic = info?.let { bool(it, "isUnlimitedTraffic", false) } ?: false,
            validUntil = (info?.let { call(it, "getValidUntil") } as? Number)?.toLong() ?: -1,
        )
    }

    private fun validate(host: String, username: String, password: String) {
        require(host.isNotBlank() && host.length <= 255) { "Host is required" }
        require(username.isNotBlank() && username.length <= 512) { "Username is required" }
        require(password.isNotEmpty()) { "Password is required" }
        require(password.length <= 4096) { "Password is too long" }
    }

    private fun account(id: Long): Any = accounts().firstOrNull { entry ->
        val identifier = call(entry, "getId")
        (identifier?.let { call(it, "getID") } as? Number)?.toLong() == id
    } ?: throw IllegalArgumentException("Account no longer exists")

    private fun accounts(): List<Any> = (call(controller(), "list") as? List<*>)?.filterNotNull() ?: emptyList()
    private fun controller(): Any = callStatic("jd.controlling.AccountController", "getInstance")
        ?: error("JDownloader Account Manager is unavailable")
    private fun bool(target: Any, getter: String, fallback: Boolean) = (call(target, getter) as? Boolean) ?: fallback
}

class InMemoryAccountService : AccountService {
    private val items = mutableListOf<AccountItem>()
    override fun state() = AccountManagerState(true, items.toList())
    override fun add(host: String, username: String, password: String) {
        items += AccountItem(System.nanoTime(), host, username, true, false, false, false, "Unchecked", "", "FREE", -1, -1, false, -1)
    }
    override fun edit(id: Long, username: String, password: String?) { replace(id) { it.copy(username = username) } }
    override fun setEnabled(id: Long, enabled: Boolean) { replace(id) { it.copy(enabled = enabled) } }
    override fun remove(id: Long) { require(items.removeAll { it.id == id }) { "Account no longer exists" } }
    override fun check(id: Long) { replace(id) { it.copy(valid = true, status = "Account is valid") } }
    private fun replace(id: Long, transform: (AccountItem) -> AccountItem) {
        val index = items.indexOfFirst { it.id == id }
        require(index >= 0) { "Account no longer exists" }
        items[index] = transform(items[index])
    }
}
