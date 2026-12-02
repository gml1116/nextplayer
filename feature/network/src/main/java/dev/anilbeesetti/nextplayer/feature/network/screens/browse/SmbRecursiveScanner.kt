package dev.anilbeesetti.nextplayer.feature.network.screens.browse

import dev.anilbeesetti.nextplayer.core.media.network.NetworkClient
import dev.anilbeesetti.nextplayer.core.media.network.isNetworkVideoFile
import dev.anilbeesetti.nextplayer.core.model.NetworkFile
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield

data class SmbScanProgress(
    val folders: Int = 0,
    val videos: Int = 0,
    val skippedFolders: Int = 0,
    val path: String = "",
)

data class SmbScanResult(val videos: List<NetworkFile>, val skippedFolders: Int)

/** Current-folder videos first, then depth-first subfolders, using the browser's sort. */
internal class SmbRecursiveScanner(
    private val client: NetworkClient,
    private val comparator: Comparator<NetworkFile>,
    private val maxFolders: Int = 10_000,
    private val maxVideos: Int = 100_000,
) {
    suspend fun scan(root: String, onProgress: (SmbScanProgress) -> Unit): SmbScanResult {
        val pending = ArrayDeque<String>()
        val visited = HashSet<String>()
        val videos = LinkedHashMap<String, NetworkFile>()
        val rootPath = canonicalPath(root) ?: throw IOException("Invalid SMB path")
        pending.addLast(rootPath)
        var folders = 0
        var skipped = 0
        while (pending.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val path = pending.removeLast()
            if (!visited.add(path)) continue
            if (visited.size > maxFolders) throw IOException("SMB folder scan limit exceeded")
            onProgress(
                SmbScanProgress(
                    folders,
                    videos.size,
                    skipped,
                    path,
                ),
            )
            val entries = try {
                client.listFiles(path).getOrThrow()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (path == rootPath) throw error
                skipped++
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            folders++
            val children = entries.mapNotNull { file ->
                val child = canonicalPath(file.path) ?: return@mapNotNull null
                // SMB listings contain direct children only. Reject parent/self/outside entries.
                if (child.isEmpty() || child.substringBeforeLast(
                        '/',
                        "",
                    ) != path
                ) {
                    return@mapNotNull null
                }
                file.copy(path = child)
            }.distinctBy { it.path }.sortedWith(comparator)
            children.filter { it.isDirectory }.asReversed().forEach {
                pending.addLast(it.path)
            }
            for (file in children) {
                if (!file.isDirectory && isNetworkVideoFile(file.name)) {
                    videos.putIfAbsent(
                        file.path,
                        file,
                    )
                    if (videos.size > maxVideos) throw IOException("SMB video scan limit exceeded")
                }
            }
            onProgress(
                SmbScanProgress(
                    folders,
                    videos.size,
                    skipped,
                    path,
                ),
            )
            yield()
        }
        return SmbScanResult(
            videos.values.toList(),
            skipped,
        )
    }

    private fun canonicalPath(path: String): String? {
        val parts = path.replace(
            '\\',
            '/',
        ).split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }
}
