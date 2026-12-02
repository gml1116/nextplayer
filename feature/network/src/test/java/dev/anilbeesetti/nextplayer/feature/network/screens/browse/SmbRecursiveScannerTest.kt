package dev.anilbeesetti.nextplayer.feature.network.screens.browse

import dev.anilbeesetti.nextplayer.core.media.network.NetworkClient
import dev.anilbeesetti.nextplayer.core.model.NetworkFile
import dev.anilbeesetti.nextplayer.core.model.Sort
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SmbRecursiveScannerTest {
    private val comparator = Sort(
        Sort.By.TITLE,
        Sort.Order.ASCENDING,
    ).networkFileComparator()

    @Test
    fun `walks nested folders in natural order and preserves Chinese and reserved characters`() =
        runTest {
            val tree = mapOf(
                "共享" to listOf(
                    folder("共享/第10季"),
                    video("共享/根 #1%.mp4"),
                    folder("共享/第2季"),
                ),
                "共享/第2季" to listOf(
                    video("共享/第2季/第10集.mp4"),
                    video("共享/第2季/第2集.mp4"),
                ),
                "共享/第10季" to listOf(folder("共享/第10季/花絮")),
                "共享/第10季/花絮" to listOf(video("共享/第10季/花絮/访谈 & ?.mkv")),
            )
            val progress = mutableListOf<SmbScanProgress>()
            val result = SmbRecursiveScanner(
                TreeClient {
                    Result.success(tree.getValue(it))
                },
                comparator,
            )
                .scan(
                    "共享",
                    progress::add,
                )

            assertEquals(
                listOf(
                    "共享/根 #1%.mp4",
                    "共享/第2季/第2集.mp4",
                    "共享/第2季/第10集.mp4",
                    "共享/第10季/花絮/访谈 & ?.mkv",
                ),
                result.videos.map { it.path },
            )
            assertEquals(
                SmbScanProgress(
                    4,
                    4,
                    0,
                    "共享/第10季/花絮",
                ),
                progress.last(),
            )
        }

    @Test
    fun `deduplicates separators and rejects self parent and outside paths`() = runTest {
        val calls = mutableListOf<String>()
        val client = TreeClient { path ->
            calls.add(path)
            Result.success(
                if (path == "根") {
                    listOf(
                        folder("根/子"),
                        folder("/根//子/"),
                        folder("根"),
                        folder("根/../外部"),
                        folder("外部"),
                        video("根/片.mp4"),
                        video("/根//片.mp4"),
                        video("根/说明.txt"),
                    )
                } else {
                    listOf(
                        folder("根"),
                        video("根/子/片.mp4"),
                    )
                },
            )
        }
        val result = SmbRecursiveScanner(
            client,
            comparator,
        ).scan("/根/") {}
        assertEquals(
            listOf(
                "根",
                "根/子",
            ),
            calls,
        )
        assertEquals(
            listOf(
                "根/片.mp4",
                "根/子/片.mp4",
            ),
            result.videos.map { it.path },
        )
    }

    @Test
    fun `unreadable child is counted while accessible siblings continue`() = runTest {
        val client = TreeClient { path ->
            when (path) {
                "" -> Result.success(
                    listOf(
                        folder("a"),
                        folder("b"),
                    ),
                )

                "a" -> Result.failure(IOException("Access denied"))

                else -> Result.success(listOf(video("b/play.mp4")))
            }
        }
        val result = SmbRecursiveScanner(
            client,
            comparator,
        ).scan("") {}
        assertEquals(
            1,
            result.skippedFolders,
        )
        assertEquals(
            listOf("b/play.mp4"),
            result.videos.map { it.path },
        )
    }

    @Test(expected = IOException::class)
    fun `root failure is not treated as an empty scan`() = runTest {
        SmbRecursiveScanner(
            TreeClient { Result.failure(IOException("Disconnected")) },
            comparator,
        )
            .scan("") {}
    }

    @Test
    fun `cancellation hidden in a Result is propagated`() = runTest {
        var returned = false
        val task = launch {
            SmbRecursiveScanner(
                TreeClient { Result.failure(CancellationException()) },
                comparator,
            )
                .scan("") {}
            returned = true
        }
        task.join()
        assertTrue(task.isCancelled)
        assertFalse(returned)
    }

    @Test
    fun `cancel during listing does not produce results or further progress`() = runTest {
        val listing = CompletableDeferred<Result<List<NetworkFile>>>()
        val progress = mutableListOf<SmbScanProgress>()
        var returned = false
        val task = launch {
            SmbRecursiveScanner(
                TreeClient { listing.await() },
                comparator,
            ).scan(
                "",
                progress::add,
            )
            returned = true
        }
        runCurrent()
        assertEquals(
            1,
            progress.size,
        )
        task.cancel()
        listing.complete(Result.success(listOf(video("片.mp4"))))
        task.join()
        assertFalse(returned)
        assertEquals(
            1,
            progress.size,
        )
    }

    @Test(expected = IOException::class)
    fun `video limit fails instead of returning a truncated queue`() = runTest {
        SmbRecursiveScanner(
            TreeClient {
                Result.success(
                    listOf(
                        video("1.mp4"),
                        video("2.mp4"),
                    ),
                )
            },
            comparator,
            maxVideos = 1,
        ).scan("") {}
    }

    @Test
    fun `empty folders return an empty queue`() = runTest {
        val result = SmbRecursiveScanner(
            TreeClient {
                Result.success(emptyList())
            },
            comparator,
        ).scan("") {}
        assertTrue(result.videos.isEmpty())
        assertEquals(
            0,
            result.skippedFolders,
        )
    }

    private fun folder(path: String) = NetworkFile(
        path.substringAfterLast('/'),
        path,
        true,
    )
    private fun video(path: String) = NetworkFile(
        path.substringAfterLast('/'),
        path,
        false,
    )
}

private class TreeClient(private val listing: suspend (String) -> Result<List<NetworkFile>>) :
    NetworkClient {
    override val rootPath = ""
    override suspend fun connect() = Result.success(Unit)
    override suspend fun disconnect() = Unit
    override fun isConnected() = true
    override suspend fun listFiles(path: String) = listing(path)
    override suspend fun fileSize(path: String): Long = error("Not used")
    override suspend fun openStream(path: String, offset: Long): InputStream = error("Not used")
}
