package dev.jdlocal.jdownloader

import dev.jdlocal.domain.*
import dev.jdlocal.jdownloader.ReflectionSupport.call
import dev.jdlocal.jdownloader.ReflectionSupport.construct
import dev.jdlocal.jdownloader.ReflectionSupport.get
import dev.jdlocal.jdownloader.ReflectionSupport.set

/**
 * Adapter around JDownloader's in-process v2 API. Reflection is deliberate:
 * extension jars survive JD's rolling API updates without bundling host classes.
 */
class JDownloaderGateway : dev.jdlocal.domain.JDownloaderGateway {
    private val controller: Any by lazy {
        ReflectionSupport.callStatic("org.jdownloader.api.RemoteAPIController", "getInstance")
            ?: error("JDownloader RemoteAPIController is unavailable")
    }
    private val downloadsApi: Any get() = call(controller, "getDownloadsAPIV2") ?: error("Downloads v2 API is unavailable")
    private val linkgrabberApi: Any get() = call(controller, "getLinkcollector") ?: error("LinkGrabber v2 API is unavailable")
    private val watchdogApi: Any by lazy { construct("org.jdownloader.api.downloads.v2.DownloadWatchdogAPIImpl") }

    override fun snapshot(view: QueueView): QueueSnapshot {
        val api = if (view == QueueView.DOWNLOADS) downloadsApi else linkgrabberApi
        val packageQueryClass = if (view == QueueView.DOWNLOADS)
            "org.jdownloader.api.downloads.v2.PackageQueryStorable"
        else "org.jdownloader.api.linkcollector.v2.CrawledPackageQueryStorable"
        val linkQueryClass = if (view == QueueView.DOWNLOADS)
            "org.jdownloader.api.downloads.v2.LinkQueryStorable"
        else "org.jdownloader.api.linkcollector.v2.CrawledLinkQueryStorable"

        val packageQuery = construct(packageQueryClass).apply {
            select(this, "bytesLoaded", "bytesTotal", "childCount", "enabled", "eta", "hosts", "priority", "saveTo", "status")
            if (view == QueueView.DOWNLOADS) select(this, "finished", "running", "speed")
            else select(this, "availableOfflineCount", "availableOnlineCount", "availableUnknownCount", "availableTempUnknownCount")
            set(this, "maxResults", MAX_RESULTS)
        }
        val linkQuery = construct(linkQueryClass).apply {
            select(this, "bytesLoaded", "bytesTotal", "enabled", "eta", "host", "priority", "status", "url")
            if (view == QueueView.DOWNLOADS) select(this, "finished", "running", "skipped", "speed")
            else select(this, "availability", "variants")
            set(this, "maxResults", MAX_RESULTS)
        }

        val rawPackages = call(api, "queryPackages", packageQuery) as? List<*> ?: emptyList<Any>()
        val rawLinks = call(api, "queryLinks", linkQuery) as? List<*> ?: emptyList<Any>()
        val links = rawLinks.filterNotNull().map { it.toLink(view) }.groupBy(LinkItem::packageId)
        val packages = rawPackages.filterNotNull().map { item -> item.toPackage(view, links[(get(item, "uuid") as? Number)?.toLong()] ?: emptyList()) }
        val state = runCatching { call(watchdogApi, "getCurrentState")?.toString() ?: "UNKNOWN" }.getOrDefault("UNKNOWN")
        val speed = runCatching { (call(watchdogApi, "getSpeedInBps") as? Number)?.toLong() ?: packages.sumOf(PackageItem::speed) }.getOrDefault(packages.sumOf(PackageItem::speed))
        val collecting = if (view == QueueView.LINKGRABBER) runCatching { call(api, "isCollecting") as? Boolean ?: false }.getOrDefault(false) else false
        return QueueSnapshot(view, state, state.contains("PAUSE", ignoreCase = true), collecting, speed, packages)
    }

    override fun addLinks(command: AddLinksCommand): Long? {
        val query = construct("org.jdownloader.api.linkcollector.v2.AddLinksQueryStorable")
        set(query, "links", command.links)
        set(query, "packageName", command.packageName)
        set(query, "destinationFolder", command.destinationFolder)
        set(query, "autostart", command.autoStart)
        set(query, "assignJobID", true)
        val job = call(linkgrabberApi, "addLinks", query) ?: return null
        return (get(job, "id") as? Number)?.toLong()
    }

    override fun control(action: String) {
        when (action) {
            "start" -> call(watchdogApi, "start")
            "stop" -> call(watchdogApi, "stop")
            "pause" -> call(watchdogApi, "pause", true)
            "resume" -> call(watchdogApi, "pause", false)
            else -> throw IllegalArgumentException("Unsupported controller action")
        }
    }

    override fun mutate(command: ItemCommand) {
        val api = if (command.view == QueueView.DOWNLOADS) downloadsApi else linkgrabberApi
        when (command.action) {
            "enable" -> call(api, "setEnabled", true, command.linkIds, command.packageIds)
            "disable" -> call(api, "setEnabled", false, command.linkIds, command.packageIds)
            "remove" -> call(api, "removeLinks", command.linkIds, command.packageIds)
            "start" -> if (command.view == QueueView.DOWNLOADS)
                call(downloadsApi, "forceDownload", command.linkIds, command.packageIds)
            else call(linkgrabberApi, "moveToDownloadlist", command.linkIds, command.packageIds)
            else -> throw IllegalArgumentException("Unsupported item action")
        }
    }

    override fun extract(command: ArchiveCommand): Int {
        val downloadController = ReflectionSupport.callStatic("jd.controlling.downloadcontroller.DownloadController", "getInstance")
            ?: error("DownloadController is unavailable")
        val packages = call(downloadController, "getPackages") as? List<*> ?: emptyList<Any>()
        val selected = linkedSetOf<Any>()
        packages.filterNotNull().forEach { pkg ->
            val packageSelected = nodeId(pkg) in command.packageIds
            val children = call(pkg, "getChildren") as? List<*> ?: emptyList<Any>()
            children.filterNotNull().forEach { link ->
                if (packageSelected || nodeId(link) in command.linkIds) selected += link
            }
        }
        require(selected.isNotEmpty()) { "No matching downloaded files were found" }

        val extension = ReflectionSupport.callStatic("org.jdownloader.extensions.extraction.ExtractionExtension", "getInstance")
            ?: error("Archive Extractor extension is not enabled")
        val archives = ReflectionSupport.callStatic(
            "org.jdownloader.extensions.extraction.contextmenu.downloadlist.ArchiveValidator",
            "getArchivesFromPackageChildren",
            selected.toList(),
            100,
        ) as? List<*> ?: emptyList<Any>()
        require(archives.isNotEmpty()) { "No supported archive was found in the selection" }

        val password = command.password?.trim()?.takeIf(String::isNotEmpty)
        if (password != null) call(extension, "addPassword", password)
        archives.filterNotNull().forEach { archive ->
            val settings = call(archive, "getSettings")
            if (password != null && settings != null) call(settings, "setPasswords", listOf(password))
            command.extractTo?.trim()?.takeIf(String::isNotEmpty)?.let { path ->
                if (settings != null) call(settings, "setExtractPath", path)
            }
            call(extension, "addToQueue", archive, true)
        }
        return archives.size
    }

    private fun nodeId(node: Any): Long {
        val uniqueId = call(node, "getUniqueID") ?: return -1
        return (call(uniqueId, "getID") as? Number)?.toLong() ?: -1
    }

    private fun select(target: Any, vararg properties: String) {
        properties.forEach { property -> runCatching { set(target, property, true) } }
    }

    private fun Any.toLink(view: QueueView): LinkItem = LinkItem(
        id = number("uuid"), packageId = number("packageUUID"), name = text("name"), host = text("host"),
        status = if (view == QueueView.LINKGRABBER) text("availability", text("status")) else text("status"),
        url = text("url"), enabled = bool("enabled", true), running = bool("running"), finished = bool("finished"),
        bytesLoaded = number("bytesLoaded"), bytesTotal = number("bytesTotal"), speed = number("speed"), eta = number("eta", -1),
    )

    private fun Any.toPackage(view: QueueView, links: List<LinkItem>): PackageItem {
        val total = number("bytesTotal", links.sumOf(LinkItem::bytesTotal))
        val loaded = number("bytesLoaded", links.sumOf(LinkItem::bytesLoaded))
        return PackageItem(
            id = number("uuid"), name = text("name"), saveTo = text("saveTo"), enabled = bool("enabled", true),
            running = bool("running", links.any(LinkItem::running)), finished = bool("finished", total > 0 && loaded >= total),
            bytesLoaded = loaded, bytesTotal = total, speed = number("speed", links.sumOf(LinkItem::speed)), eta = number("eta", -1),
            status = text("status", if (view == QueueView.LINKGRABBER) availabilityStatus() else ""),
            hosts = when (val hosts = get(this, "hosts")) { is Array<*> -> hosts.mapNotNull { it?.toString() }; is Iterable<*> -> hosts.mapNotNull { it?.toString() }; else -> links.map(LinkItem::host).filter(String::isNotBlank).distinct() },
            links = links,
        )
    }

    private fun Any.availabilityStatus(): String {
        val online = number("onlineCount")
        val offline = number("offlineCount")
        return when { online > 0 && offline == 0L -> "Online"; offline > 0 && online == 0L -> "Offline"; online + offline > 0 -> "Mixed"; else -> "Checking" }
    }

    private fun Any.text(property: String, fallback: String = ""): String = get(this, property)?.toString()?.takeUnless { it == "null" } ?: fallback
    private fun Any.number(property: String, fallback: Long = 0): Long = (get(this, property) as? Number)?.toLong() ?: fallback
    private fun Any.bool(property: String, fallback: Boolean = false): Boolean = get(this, property) as? Boolean ?: fallback

    companion object { private const val MAX_RESULTS = 10_000 }
}
