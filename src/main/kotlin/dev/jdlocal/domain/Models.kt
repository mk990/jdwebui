package dev.jdlocal.domain

enum class QueueView { DOWNLOADS, LINKGRABBER }

data class LinkItem(
    val id: Long,
    val packageId: Long,
    val name: String,
    val host: String = "",
    val status: String = "",
    val url: String = "",
    val enabled: Boolean = true,
    val running: Boolean = false,
    val finished: Boolean = false,
    val bytesLoaded: Long = 0,
    val bytesTotal: Long = 0,
    val speed: Long = 0,
    val eta: Long = -1,
)

data class PackageItem(
    val id: Long,
    val name: String,
    val saveTo: String = "",
    val enabled: Boolean = true,
    val running: Boolean = false,
    val finished: Boolean = false,
    val bytesLoaded: Long = 0,
    val bytesTotal: Long = 0,
    val speed: Long = 0,
    val eta: Long = -1,
    val status: String = "",
    val hosts: List<String> = emptyList(),
    val links: List<LinkItem> = emptyList(),
)

data class QueueSnapshot(
    val view: QueueView,
    val controllerState: String,
    val paused: Boolean,
    val collecting: Boolean,
    val speed: Long,
    val packages: List<PackageItem>,
    val generatedAt: Long = System.currentTimeMillis(),
)

data class AddLinksCommand(
    val links: String,
    val packageName: String? = null,
    val destinationFolder: String? = null,
    val autoStart: Boolean = false,
)

data class ItemCommand(
    val view: QueueView,
    val action: String,
    val linkIds: LongArray = longArrayOf(),
    val packageIds: LongArray = longArrayOf(),
)

data class ArchiveCommand(
    val linkIds: LongArray = longArrayOf(),
    val packageIds: LongArray = longArrayOf(),
    val password: String? = null,
    val extractTo: String? = null,
)

interface JDownloaderGateway {
    fun snapshot(view: QueueView): QueueSnapshot
    fun addLinks(command: AddLinksCommand): Long?
    fun control(action: String)
    fun mutate(command: ItemCommand)
    fun extract(command: ArchiveCommand): Int
}
