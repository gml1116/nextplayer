package dev.anilbeesetti.nextplayer.feature.player.utils

import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ExplicitQueueOrderTest {
    @Test
    fun `new ordered network queue clears old shuffle while keeping speed and queue order`() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            val items = listOf(
                "smb://host/共享/第2集.mp4?cid=7",
                "smb://host/共享/子/第3集.mp4?cid=7",
            )
                .map { MediaItem.fromUri(it) }
            player.setMediaItems(items)
            player.setPlaybackSpeed(1.75f)
            player.shuffleModeEnabled = true
            PlayerApi(
                Intent().putExtra(
                    PlayerApi.EXTRA_KEEP_QUEUE_ORDER,
                    true,
                ),
            ).applyQueueOrder(player)
            assertFalse(player.shuffleModeEnabled)
            assertEquals(
                items,
                (0 until player.mediaItemCount).map(player::getMediaItemAt),
            )
            assertEquals(
                1.75f,
                player.playbackParameters.speed,
            )

            player.shuffleModeEnabled = true
            PlayerApi(Intent()).applyQueueOrder(player)
            assertTrue(player.shuffleModeEnabled)
        } finally {
            player.release()
        }
    }
}
