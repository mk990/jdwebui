package dev.jdlocal.demo

import dev.jdlocal.domain.*
import java.net.URI
import java.util.concurrent.atomic.AtomicLong

class InMemoryGateway : JDownloaderGateway {
    private val ids = AtomicLong(100)
    private var controllerState = "RUNNING"
    private var paused = false
    private val downloads = mutableListOf(
        PackageItem(1, "Ubuntu images", "/downloads/linux", running = true, bytesLoaded = 1_879_048_192, bytesTotal = 5_368_709_120, speed = 12_400_000, eta = 281, status = "Downloading", hosts = listOf("releases.ubuntu.com"), links = listOf(
            LinkItem(11, 1, "ubuntu-26.04-desktop-amd64.iso", "releases.ubuntu.com", "Downloading", bytesLoaded = 1_879_048_192, bytesTotal = 5_368_709_120, speed = 12_400_000, eta = 281, running = true)
        )),
        PackageItem(2, "Design references", "/downloads/inbox", finished = true, bytesLoaded = 842_000_000, bytesTotal = 842_000_000, status = "Finished", hosts = listOf("cdn.example.org"), links = listOf(
            LinkItem(21, 2, "reference-pack.zip", "cdn.example.org", "Finished", bytesLoaded = 842_000_000, bytesTotal = 842_000_000, finished = true)
        )),
        PackageItem(3, "Audio archive", "/downloads/audio", enabled = false, bytesTotal = 310_000_000, status = "Disabled", hosts = listOf("archive.org"), links = listOf(
            LinkItem(31, 3, "session-01.flac", "archive.org", "Disabled", enabled = false, bytesTotal = 310_000_000)
        )),
    )
    private val grabbed = mutableListOf(
        PackageItem(50, "Open source assets", "/downloads/inbox", bytesTotal = 96_400_000, status = "Online", hosts = listOf("github.com"), links = listOf(
            LinkItem(501, 50, "assets-v2.zip", "github.com", "Online", bytesTotal = 96_400_000, url = "https://github.com/example/assets/releases")
        ))
    )

    @Synchronized
    override fun snapshot(view: QueueView): QueueSnapshot {
        val packages = if (view == QueueView.DOWNLOADS) downloads.toList() else grabbed.toList()
        return QueueSnapshot(view, controllerState, paused, false, packages.sumOf { it.speed }, packages)
    }

    @Synchronized
    override fun addLinks(command: AddLinksCommand): Long {
        val packageId = ids.incrementAndGet()
        val links = command.links.lines().map(String::trim).filter(String::isNotBlank).map { url ->
            val linkId = ids.incrementAndGet()
            val uri = runCatching { URI(url) }.getOrNull()
            LinkItem(linkId, packageId, uri?.path?.substringAfterLast('/')?.ifBlank { "New link" } ?: "New link", uri?.host.orEmpty(), "Checking", url = url)
        }
        val item = PackageItem(packageId, command.packageName ?: "Added links", command.destinationFolder ?: "/downloads", status = "Checking", hosts = links.map { it.host }.distinct(), links = links)
        if (command.autoStart) downloads += item.copy(status = "Queued") else grabbed += item
        return packageId
    }

    @Synchronized
    override fun control(action: String) {
        when (action) {
            "start" -> { controllerState = "RUNNING"; paused = false }
            "stop" -> { controllerState = "STOPPED"; paused = false }
            "pause" -> paused = true
            "resume" -> paused = false
        }
    }

    @Synchronized
    override fun mutate(command: ItemCommand) {
        val source = if (command.view == QueueView.DOWNLOADS) downloads else grabbed
        val selected: (PackageItem) -> Boolean = { item -> item.id in command.packageIds || item.links.any { it.id in command.linkIds } }
        when (command.action) {
            "remove" -> source.removeIf(selected)
            "enable", "disable" -> source.replaceAll { item -> if (selected(item)) item.copy(enabled = command.action == "enable", status = if (command.action == "enable") "Queued" else "Disabled") else item }
            "start" -> if (command.view == QueueView.LINKGRABBER) {
                val moving = source.filter(selected)
                source.removeAll(moving)
                downloads.addAll(moving.map { it.copy(status = "Queued") })
            }
        }
    }

    override fun extract(command: ArchiveCommand): Int =
        (command.linkIds.size + command.packageIds.size).coerceAtLeast(1)
}
