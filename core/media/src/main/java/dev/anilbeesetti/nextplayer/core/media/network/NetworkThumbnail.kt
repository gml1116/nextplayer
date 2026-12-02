package dev.anilbeesetti.nextplayer.core.media.network

import android.net.Uri

/** Saved-connection URI and versioned cache key; credentials never enter image requests. */
data class NetworkThumbnail(val uri: Uri, val size: Long, val cacheKey: String)
