package dev.anilbeesetti.nextplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import dev.anilbeesetti.nextplayer.core.media.network.NetworkClient
import dev.anilbeesetti.nextplayer.core.media.network.NetworkClientFactory
import dev.anilbeesetti.nextplayer.core.media.network.NetworkConnectionResolver
import dev.anilbeesetti.nextplayer.core.media.network.NetworkThumbnail
import dev.anilbeesetti.nextplayer.core.media.network.NetworkUri
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Extracts small previews through random-access SMB reads, without downloading whole videos. */
class NetworkThumbnailFetcher private constructor(
    private val data: NetworkThumbnail,
    private val options: Options,
    private val imageLoader: ImageLoader,
    private val resolver: NetworkConnectionResolver,
    private val clients: NetworkClientFactory,
    private val strategy: ThumbnailStrategy,
    private val permits: Semaphore,
) : Fetcher {
    override suspend fun fetch(): ImageFetchResult = permits.withPermit {
        withContext(Dispatchers.IO) {
            val key = options.diskCacheKey ?: data.cacheKey
            if (options.diskCachePolicy.readEnabled) {
                imageLoader.diskCache?.openSnapshot(key)?.use { snapshot ->
                    BitmapFactory.decodeFile(snapshot.data.toFile().path)?.let {
                        return@withContext ImageFetchResult(
                            it.asImage(),
                            true,
                            DataSource.DISK,
                        )
                    }
                }
            }
            val id = NetworkUri.connectionIdOf(data.uri) ?: error("Saved connection required")
            val connection = resolver.connection(id) ?: error("Connection no longer exists")
            // Separate clients keep thumbnail work from disconnecting the active player session.
            val client = clients.create(connection)
            val bitmap = try {
                client.connect().getOrThrow()
                val context = currentCoroutineContext()
                val path = NetworkUri.filePathOf(
                    data.uri,
                    connection.protocol,
                )
                NetworkPreviewDataSource(
                    client,
                    path,
                    data.size,
                    context,
                ).use { source ->
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(source)
                        context.ensureActive()
                        val cover = retriever.embeddedPicture?.let(::decodeCover)
                        cover ?: run {
                            val duration =
                                retriever.extractMetadata(
                                    MediaMetadataRetriever.METADATA_KEY_DURATION,
                                )
                                    ?.toLongOrNull() ?: 0L
                            val fraction = when (val mode = strategy) {
                                ThumbnailStrategy.FirstFrame -> 0f
                                is ThumbnailStrategy.FrameAtPercentage -> mode.percentage
                                is ThumbnailStrategy.Hybrid -> mode.percentage
                            }.coerceIn(
                                0f,
                                1f,
                            )
                            val timeUs = (duration * fraction * 1000).toLong()
                            fun frameAt(frameTimeUs: Long): Bitmap? =
                                if (android.os.Build.VERSION.SDK_INT >=
                                    27
                                ) {
                                    retriever.getScaledFrameAtTime(
                                        frameTimeUs,
                                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                        512,
                                        288,
                                    )
                                } else {
                                    retriever.getFrameAtTime(
                                        frameTimeUs,
                                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                    )
                                }
                            val first = if (strategy is ThumbnailStrategy.Hybrid) {
                                frameAt(
                                    0,
                                )
                            } else {
                                null
                            }
                            if (first != null && !isSolidColor(first)) {
                                first
                            } else {
                                first?.recycle()
                                frameAt(timeUs) ?: throw IOException("No preview frame")
                            }
                        }
                    } finally {
                        retriever.release()
                    }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { client.disconnect() } }
            }
            currentCoroutineContext().ensureActive()
            val scaled = scalePreview(bitmap)
            if (options.diskCachePolicy.writeEnabled) {
                imageLoader.diskCache?.openEditor(key)?.let { editor ->
                    try {
                        editor.data.toFile().outputStream().use {
                            scaled.compress(
                                Bitmap.CompressFormat.JPEG,
                                85,
                                it,
                            )
                        }
                        editor.commit()
                    } catch (_: Exception) {
                        editor.abort()
                    }
                }
            }
            ImageFetchResult(
                scaled.asImage(),
                true,
                DataSource.NETWORK,
            )
        }
    }

    private fun decodeCover(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            bounds,
        )
        val sample = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(
                    bounds.outWidth,
                    bounds.outHeight,
                ) / inSampleSize > 1024
            ) {
                inSampleSize *= 2
            }
        }
        return BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            sample,
        )
    }

    private fun scalePreview(bitmap: Bitmap): Bitmap {
        val longest = maxOf(
            bitmap.width,
            bitmap.height,
        )
        if (longest <= 512) return bitmap
        val ratio = 512f / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (
                bitmap.height *
                    ratio
                ).toInt().coerceAtLeast(1),
            true,
        )
            .also { if (it !== bitmap) bitmap.recycle() }
    }

    class Factory(
        private val resolver: NetworkConnectionResolver,
        private val clients: NetworkClientFactory,
        private val strategy: () -> ThumbnailStrategy,
    ) : Fetcher.Factory<NetworkThumbnail> {
        private val permits = Semaphore(2)

        override fun create(
            data: NetworkThumbnail,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = NetworkThumbnailFetcher(
            data,
            options,
            imageLoader,
            resolver,
            clients,
            strategy(),
            permits,
        )
    }
}

internal class NetworkPreviewDataSource(
    private val client: NetworkClient,
    private val path: String,
    private val length: Long,
    private val context: CoroutineContext,
) : MediaDataSource() {
    private var stream: InputStream? = null
    private var nextPosition = -1L
    private var bytesRead = 0L
    private var openedStreams = 0
    private var closed = false
    private val deadline = System.nanoTime() + 20_000_000_000L

    override fun getSize(): Long = length.takeIf { it > 0 } ?: -1L

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        context.ensureActive()
        if (closed) throw IOException("Preview source closed")
        require(position >= 0 && offset >= 0 && size >= 0 && offset <= buffer.size - size)
        if (System.nanoTime() > deadline ||
            bytesRead >= 32L * 1024 * 1024
        ) {
            throw IOException("Preview read budget exceeded")
        }
        if (size == 0) return 0
        if (length > 0 && position >= length) return -1
        if (position != nextPosition || stream == null) {
            if (++openedStreams > 32) throw IOException("Preview seek budget exceeded")
            stream?.close()
            stream = runBlocking(context) {
                client.openStream(
                    path,
                    position,
                )
            }
        }
        val count = stream!!.read(
            buffer,
            offset,
            minOf(
                size,
                64 * 1024,
            ),
        )
        if (count > 0) {
            nextPosition = position + count
            bytesRead += count
        }
        return count
    }

    @Synchronized
    override fun close() {
        closed = true
        stream?.close()
        stream = null
    }
}
