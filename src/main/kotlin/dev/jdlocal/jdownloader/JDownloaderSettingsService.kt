package dev.jdlocal.jdownloader

import dev.jdlocal.jdownloader.ReflectionSupport.call
import dev.jdlocal.jdownloader.ReflectionSupport.callStatic
import java.util.Calendar
import java.util.LinkedList

data class GeneralConfig(
    val bindHost: String,
    val port: Int,
    val downloadFolder: String,
    val maxDownloads: Int,
    val maxChunks: Int,
    val speedLimitEnabled: Boolean,
    val speedLimitKiB: Int,
    val useAccounts: Boolean,
    val hashCheck: Boolean,
)

data class ArchiveConfig(
    val available: Boolean,
    val customPathEnabled: Boolean = false,
    val customPath: String = "",
    val subPathEnabled: Boolean = false,
    val subPath: String = "",
    val deepExtraction: Boolean = false,
    val askForPasswords: Boolean = true,
    val deleteArchiveLinks: Boolean = false,
    val deleteArchiveFiles: String = "NO_DELETE",
    val ifFileExists: String = "ASK_FOR_EACH_FILE",
    val passwordCount: Int = 0,
)

data class ScheduleEntryInfo(
    val id: Long,
    val name: String,
    val enabled: Boolean,
    val action: String,
    val actionId: String,
    val timeType: String,
    val timestamp: Long,
    val days: List<String>,
    val intervalHour: Int,
    val intervalMinute: Int,
)

data class SchedulerConfig(
    val available: Boolean,
    val enabled: Boolean = false,
    val entries: List<ScheduleEntryInfo> = emptyList(),
)

interface SettingsService {
    fun general(): GeneralConfig
    fun updateGeneral(config: GeneralConfig)
    fun archive(): ArchiveConfig
    fun updateArchive(config: ArchiveConfig, password: String? = null)
    fun scheduler(): SchedulerConfig
    fun setSchedulerEnabled(enabled: Boolean)
    fun addDailySchedule(name: String, actionId: String, hour: Int, minute: Int)
    fun editSchedule(id: Long, name: String, actionId: String, timeType: String, timestamp: Long, days: List<String>, intervalHour: Int, intervalMinute: Int)
    fun setScheduleEnabled(id: Long, enabled: Boolean)
    fun removeSchedule(id: Long)
}

/** Reflection-backed access to JDownloader's own persisted settings and extensions. */
class JDownloaderSettingsService(private val webSettings: Any) : SettingsService {
    override fun general(): GeneralConfig {
        val settings = generalSettings()
        return GeneralConfig(
            bindHost = call(webSettings, "getBindHost")?.toString().orEmpty().ifBlank { "127.0.0.1" },
            port = (call(webSettings, "getPort") as? Number)?.toInt() ?: 3129,
            downloadFolder = call(settings, "getDefaultDownloadFolder")?.toString().orEmpty(),
            maxDownloads = number(settings, "getMaxSimultaneDownloads", 3),
            maxChunks = number(settings, "getMaxChunksPerFile", 1),
            speedLimitEnabled = bool(settings, "isDownloadSpeedLimitEnabled", false),
            speedLimitKiB = number(settings, "getDownloadSpeedLimit", 0) / 1024,
            useAccounts = bool(settings, "isUseAvailableAccounts", true),
            hashCheck = bool(settings, "isHashCheckEnabled", true),
        )
    }

    override fun updateGeneral(config: GeneralConfig) {
        require(config.bindHost.isNotBlank()) { "Bind host must not be empty" }
        require(config.port in 1..65535) { "Port must be between 1 and 65535" }
        require(config.downloadFolder.isNotBlank()) { "Download folder must not be empty" }
        require(config.maxDownloads in 1..100) { "Simultaneous downloads must be between 1 and 100" }
        require(config.maxChunks in 1..20) { "Chunks per download must be between 1 and 20" }
        require(config.speedLimitKiB in 0..10_000_000) { "Speed limit is out of range" }
        call(webSettings, "setBindHost", config.bindHost.trim())
        call(webSettings, "setPort", config.port)
        generalSettings().also { settings ->
            call(settings, "setDefaultDownloadFolder", config.downloadFolder.trim())
            call(settings, "setMaxSimultaneDownloads", config.maxDownloads)
            call(settings, "setMaxChunksPerFile", config.maxChunks)
            call(settings, "setDownloadSpeedLimit", config.speedLimitKiB * 1024)
            call(settings, "setDownloadSpeedLimitEnabled", config.speedLimitEnabled)
            call(settings, "setUseAvailableAccounts", config.useAccounts)
            call(settings, "setHashCheckEnabled", config.hashCheck)
        }
    }

    override fun archive(): ArchiveConfig {
        val extension = extractionExtension() ?: return ArchiveConfig(available = false)
        val settings = call(extension, "getSettings") ?: return ArchiveConfig(available = false)
        return ArchiveConfig(
            available = true,
            customPathEnabled = bool(settings, "isCustomExtractionPathEnabled", false),
            customPath = call(settings, "getCustomExtractionPath")?.toString().orEmpty(),
            subPathEnabled = bool(settings, "isSubpathEnabled", false),
            subPath = call(settings, "getSubPath")?.toString().orEmpty(),
            deepExtraction = bool(settings, "isDeepExtractionEnabled", false),
            askForPasswords = bool(settings, "isAskForUnknownPasswordsEnabled", true),
            deleteArchiveLinks = bool(settings, "isDeleteArchiveDownloadlinksAfterExtraction", false),
            deleteArchiveFiles = call(settings, "getDeleteArchiveFilesAfterExtractionAction")?.toString() ?: "NO_DELETE",
            ifFileExists = call(settings, "getIfFileExistsAction")?.toString() ?: "ASK_FOR_EACH_FILE",
            passwordCount = (call(settings, "getPasswordList") as? Collection<*>)?.size ?: 0,
        )
    }

    override fun updateArchive(config: ArchiveConfig, password: String?) {
        val extension = extractionExtension() ?: error("Archive Extractor extension is not enabled")
        val settings = call(extension, "getSettings") ?: error("Archive Extractor settings are unavailable")
        require(config.customPath.length <= 4096 && config.subPath.length <= 512) { "Extraction path is too long" }
        require(config.deleteArchiveFiles in DELETE_ACTIONS) { "Unsupported archive cleanup action" }
        require(config.ifFileExists in FILE_EXISTS_ACTIONS) { "Unsupported existing-file action" }
        call(settings, "setCustomExtractionPath", config.customPath.trim())
        call(settings, "setCustomExtractionPathEnabled", config.customPathEnabled)
        call(settings, "setSubPath", config.subPath.trim())
        call(settings, "setSubpathEnabled", config.subPathEnabled)
        call(settings, "setDeepExtractionEnabled", config.deepExtraction)
        call(settings, "setAskForUnknownPasswordsEnabled", config.askForPasswords)
        call(settings, "setDeleteArchiveDownloadlinksAfterExtraction", config.deleteArchiveLinks)
        enumValue("org.jdownloader.controlling.FileCreationManager\$DeleteOption", config.deleteArchiveFiles)
            .let { call(settings, "setDeleteArchiveFilesAfterExtractionAction", it) }
        enumValue("org.jdownloader.settings.IfFileExistsAction", config.ifFileExists)
            .let { call(settings, "setIfFileExistsAction", it) }
        password?.takeIf(String::isNotEmpty)?.let {
            require(it.length <= 4096) { "Archive password is too long" }
            call(extension, "addPassword", it)
        }
    }

    override fun scheduler(): SchedulerConfig {
        val lazy = schedulerLazy() ?: return SchedulerConfig(available = false)
        val enabled = bool(lazy, "_isEnabled", false)
        if (!enabled) return SchedulerConfig(available = true, enabled = false)
        val extension = call(lazy, "_getExtension") ?: return SchedulerConfig(available = true, enabled = true)
        val entries = (call(extension, "getScheduleEntries") as? List<*>)?.filterNotNull().orEmpty().map { entry ->
            val action = call(entry, "getAction")
            val storable = call(entry, "getStorable")
            ScheduleEntryInfo(
                id = (call(entry, "getID") as? Number)?.toLong() ?: 0,
                name = call(entry, "getName")?.toString().orEmpty(),
                enabled = bool(entry, "isEnabled", true),
                action = action?.let { runCatching { call(it, "getReadableName")?.toString() }.getOrNull() }.orEmpty(),
                actionId = storable?.let { call(it, "getActionID")?.toString() }.orEmpty(),
                timeType = call(entry, "getTimeType")?.toString().orEmpty(),
                timestamp = (call(entry, "getTimestamp") as? Number)?.toLong() ?: 0,
                days = (call(entry, "getSelectedDays") as? Collection<*>)?.map { it.toString() }.orEmpty(),
                intervalHour = (call(entry, "getIntervalHour") as? Number)?.toInt() ?: 0,
                intervalMinute = (call(entry, "getIntervalMinunte") as? Number)?.toInt() ?: 0,
            )
        }
        return SchedulerConfig(available = true, enabled = true, entries = entries)
    }

    override fun setSchedulerEnabled(enabled: Boolean) {
        val lazy = schedulerLazy() ?: error("Scheduler extension is not installed")
        call(lazy, "_setEnabled", enabled)
    }

    override fun addDailySchedule(name: String, actionId: String, hour: Int, minute: Int) {
        require(hour in 0..23 && minute in 0..59) { "Invalid schedule time" }
        val extension = schedulerExtension()
        val now = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val entry = createScheduleEntry(
            id = System.nanoTime(), name = name, actionId = actionId, enabled = true,
            timeType = "SPECIFICDAYS", timestamp = now.timeInMillis / 1000, days = DAYS,
            intervalHour = 0, intervalMinute = 0, actionConfig = "{}",
        )
        call(extension, "addScheduleEntry", entry)
    }

    override fun editSchedule(id: Long, name: String, actionId: String, timeType: String, timestamp: Long, days: List<String>, intervalHour: Int, intervalMinute: Int) {
        val extension = schedulerExtension()
        val current = scheduleEntry(extension, id)
        val currentStorable = call(current, "getStorable") ?: error("Schedule entry is invalid")
        val currentAction = call(currentStorable, "getActionID")?.toString().orEmpty()
        val actionConfig = if (currentAction == actionId) call(currentStorable, "getActionConfig")?.toString().orEmpty().ifBlank { "{}" } else "{}"
        val replacement = createScheduleEntry(
            id = id, name = name, actionId = actionId,
            enabled = bool(current, "isEnabled", true), timeType = timeType,
            timestamp = timestamp, days = days, intervalHour = intervalHour,
            intervalMinute = intervalMinute, actionConfig = actionConfig,
        )
        call(extension, "replaceScheduleEntry", id, replacement)
    }

    override fun setScheduleEnabled(id: Long, enabled: Boolean) {
        val extension = schedulerExtension()
        val entry = scheduleEntry(extension, id)
        call(entry, "setEnabled", enabled)
        call(extension, "saveScheduleEntries", true)
    }

    override fun removeSchedule(id: Long) {
        val extension = schedulerExtension()
        call(extension, "removeScheduleEntry", scheduleEntry(extension, id))
    }

    private fun generalSettings(): Any {
        val type = Class.forName("org.jdownloader.settings.GeneralSettings")
        return callStatic("org.appwork.storage.config.JsonConfig", "create", type)
            ?: error("JDownloader General Settings are unavailable")
    }

    private fun extractionExtension(): Any? = runCatching {
        callStatic("org.jdownloader.extensions.extraction.ExtractionExtension", "getInstance")
    }.getOrNull()

    private fun schedulerLazy(): Any? = runCatching {
        val controller = callStatic("org.jdownloader.extensions.ExtensionController", "getInstance") ?: return@runCatching null
        call(controller, "getExtension", "org.jdownloader.extensions.schedulerV2.SchedulerExtension")
    }.getOrNull()

    private fun schedulerExtension(): Any {
        val lazy = schedulerLazy() ?: error("Scheduler extension is not installed")
        require(bool(lazy, "_isEnabled", false)) { "Scheduler extension is disabled" }
        return call(lazy, "_getExtension") ?: error("Scheduler extension is not loaded")
    }

    private fun scheduleEntry(extension: Any, id: Long): Any =
        (call(extension, "getScheduleEntries") as? List<*>)?.filterNotNull()?.firstOrNull {
            (call(it, "getID") as? Number)?.toLong() == id
        } ?: throw IllegalArgumentException("Schedule entry no longer exists")

    private fun createScheduleEntry(
        id: Long, name: String, actionId: String, enabled: Boolean, timeType: String,
        timestamp: Long, days: List<String>, intervalHour: Int, intervalMinute: Int,
        actionConfig: String,
    ): Any {
        require(name.isNotBlank() && name.length <= 160) { "Schedule name is required" }
        require(actionId in SCHEDULE_ACTIONS) { "Unsupported scheduler action" }
        require(timeType in TIME_TYPES) { "Unsupported schedule type" }
        require(days.all { it in DAYS }) { "Unsupported weekday" }
        when (timeType) {
            "ONLYONCE" -> require(timestamp > 0) { "A date and time are required" }
            "HOURLY" -> require(timestamp > 0) { "An hourly minute is required" }
            "SPECIFICDAYS" -> {
                require(timestamp > 0) { "A schedule time is required" }
                require(days.isNotEmpty()) { "Select at least one weekday" }
            }
            "CHOOSEINTERVAL" -> require(intervalHour > 0 || intervalMinute > 0) { "Interval must be greater than zero" }
        }
        require(intervalHour in 0..8760 && intervalMinute in 0..59) { "Invalid schedule interval" }
        val storable = ReflectionSupport.construct("org.jdownloader.extensions.schedulerV2.model.ScheduleEntryStorable")
        call(storable, "setId", id)
        call(storable, "setName", name.trim())
        call(storable, "setEnabled", enabled)
        call(storable, "setActionID", actionId)
        call(storable, "setActionConfig", actionConfig)
        call(storable, "setTimeType", timeType)
        call(storable, "setTimestamp", timestamp)
        call(storable, "setSelectedDays", LinkedList(days))
        call(storable, "setIntervalHour", intervalHour)
        call(storable, "setIntervalMinute", intervalMinute)
        val entryClass = Class.forName("org.jdownloader.extensions.schedulerV2.model.ScheduleEntry")
        return entryClass.constructors.first { it.parameterCount == 1 }.newInstance(storable)
    }

    private fun number(target: Any, getter: String, fallback: Int) = (call(target, getter) as? Number)?.toInt() ?: fallback
    private fun bool(target: Any, getter: String, fallback: Boolean) = (call(target, getter) as? Boolean) ?: fallback

    @Suppress("UNCHECKED_CAST")
    private fun enumValue(className: String, value: String): Any =
        java.lang.Enum.valueOf(Class.forName(className) as Class<out Enum<*>>, value)

    companion object {
        private val DELETE_ACTIONS = setOf("NO_DELETE", "RECYCLE", "NULL")
        private val FILE_EXISTS_ACTIONS = setOf("OVERWRITE_FILE", "SKIP_FILE", "AUTO_RENAME", "ASK_FOR_EACH_FILE")
        private val SCHEDULE_ACTIONS = setOf(
            "ADD_ALL_DOWNLOADS", "SET_CAPTCHASERVICE", "DEBUG_ACTION", "DISABLE_ACCOUNT", "DISABLE_RECONNECT",
            "DISABLE_SPEEDLIMIT", "ENABLE_ACCOUNT", "ENABLE_RECONNECT", "PAUSE_DOWNLOADS", "RECONNECT", "RESTART",
            "SET_CHUNKS", "SET_CONNECTIONS", "SET_DOWNLOADSPEED", "SET_STOPMARK", "START_DOWNLOAD", "STOP_DOWNLOAD",
            "UNPAUSE_DOWNLOAD",
        )
        private val TIME_TYPES = setOf("ONLYONCE", "HOURLY", "SPECIFICDAYS", "CHOOSEINTERVAL")
        private val DAYS = listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")
    }
}

class InMemorySettingsService(host: String, port: Int) : SettingsService {
    private var general = GeneralConfig(host, port, "/downloads", 3, 1, false, 0, true, true)
    private var archive = ArchiveConfig(available = true)
    private var schedulerEnabled = true
    private val schedules = mutableListOf<ScheduleEntryInfo>()

    override fun general() = general
    override fun updateGeneral(config: GeneralConfig) { general = config }
    override fun archive() = archive
    override fun updateArchive(config: ArchiveConfig, password: String?) { archive = config.copy(passwordCount = archive.passwordCount + if (password.isNullOrEmpty()) 0 else 1) }
    override fun scheduler() = SchedulerConfig(true, schedulerEnabled, schedules.toList())
    override fun setSchedulerEnabled(enabled: Boolean) { schedulerEnabled = enabled }
    override fun addDailySchedule(name: String, actionId: String, hour: Int, minute: Int) {
        schedules += ScheduleEntryInfo(System.nanoTime(), name, true, actionId, actionId, "SPECIFICDAYS", 0, DAYS_FOR_DEMO, 0, 0)
    }
    override fun editSchedule(id: Long, name: String, actionId: String, timeType: String, timestamp: Long, days: List<String>, intervalHour: Int, intervalMinute: Int) {
        val index = schedules.indexOfFirst { it.id == id }
        require(index >= 0) { "Schedule entry no longer exists" }
        schedules[index] = schedules[index].copy(name = name, action = actionId, actionId = actionId, timeType = timeType, timestamp = timestamp, days = days, intervalHour = intervalHour, intervalMinute = intervalMinute)
    }
    override fun setScheduleEnabled(id: Long, enabled: Boolean) {
        val index = schedules.indexOfFirst { it.id == id }
        require(index >= 0) { "Schedule entry no longer exists" }
        schedules[index] = schedules[index].copy(enabled = enabled)
    }
    override fun removeSchedule(id: Long) { schedules.removeAll { it.id == id } }

    companion object { private val DAYS_FOR_DEMO = listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY") }
}
