package dev.anilbeesetti.nextplayer

import dev.anilbeesetti.nextplayer.core.media.network.NetworkClient
import dev.anilbeesetti.nextplayer.core.model.NetworkFile
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetworkPreviewDataSourceTest {
    @Test
    fun `sequential reads reuse stream while seeking opens the requested byte offset`() {
        val client = PreviewClient()
        NetworkPreviewDataSource(
            client,
            "共享/片 #%.mp4",
            100,
            EmptyCoroutineContext,
        ).use { source ->
            val buffer = ByteArray(4)
            assertEquals(
                4,
                source.readAt(
                    0,
                    buffer,
                    0,
                    4,
                ),
            )
            assertArrayEquals(
                byteArrayOf(
                    0,
                    1,
                    2,
                    3,
                ),
                buffer,
            )
            assertEquals(
                4,
                source.readAt(
                    4,
                    buffer,
                    0,
                    4,
                ),
            )
            assertEquals(
                4,
                source.readAt(
                    50,
                    buffer,
                    0,
                    4,
                ),
            )
            assertArrayEquals(
                byteArrayOf(
                    50,
                    51,
                    52,
                    53,
                ),
                buffer,
            )
            assertEquals(
                listOf(
                    0L,
                    50L,
                ),
                client.offsets,
            )
            assertEquals(
                listOf(
                    "共享/片 #%.mp4",
                    "共享/片 #%.mp4",
                ),
                client.paths,
            )
            assertEquals(
                100L,
                source.size,
            )
            assertEquals(
                -1,
                source.readAt(
                    100,
                    buffer,
                    0,
                    4,
                ),
            )
        }
        assertEquals(
            2,
            client.closedStreams,
        )
    }

    @Test(expected = CancellationException::class)
    fun `cancelled request does not open a network stream`() {
        val job = Job().apply { cancel() }
        val client = PreviewClient()
        try {
            NetworkPreviewDataSource(
                client,
                "movie.mp4",
                100,
                job,
            ).use {
                it.readAt(
                    0,
                    ByteArray(1),
                    0,
                    1,
                )
            }
        } finally {
            assertTrue(client.offsets.isEmpty())
        }
    }

    @Test(expected = IOException::class)
    fun `excessive seeks stop thumbnail work`() {
        val client = PreviewClient()
        NetworkPreviewDataSource(
            client,
            "movie.mp4",
            100,
            EmptyCoroutineContext,
        ).use { source ->
            repeat(33) {
                source.readAt(
                    (it % 2).toLong() * 50,
                    ByteArray(1),
                    0,
                    1,
                )
            }
        }
    }

    @Test(expected = IOException::class)
    fun `closed preview cannot reopen a stream`() {
        val source = NetworkPreviewDataSource(
            PreviewClient(),
            "movie.mp4",
            100,
            EmptyCoroutineContext,
        )
        source.close()
        source.readAt(
            0,
            ByteArray(1),
            0,
            1,
        )
    }
}

private class PreviewClient : NetworkClient {
    val offsets = mutableListOf<Long>()
    val paths = mutableListOf<String>()
    var closedStreams = 0
    override val rootPath = ""
    override suspend fun connect() = Result.success(Unit)
    override suspend fun disconnect() = Unit
    override fun isConnected() = true
    override suspend fun listFiles(path: String): Result<List<NetworkFile>> = error("Not used")
    override suspend fun fileSize(path: String) = 100L
    override suspend fun openStream(path: String, offset: Long): InputStream {
        offsets.add(offset)
        paths.add(path)
        return object : ByteArrayInputStream(
            ByteArray(100 - offset.toInt()) {
                (it + offset).toByte()
            },
        ) {
            override fun close() {
                closedStreams++
                super.close()
            }
        }
    }
}
