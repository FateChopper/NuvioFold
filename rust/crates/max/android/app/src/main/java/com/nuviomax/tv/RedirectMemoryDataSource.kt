package com.nuviomax.tv

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers where a link led, so that only the first read of a video asks for the way. Many add-ons answer with a
 * redirect that they look up anew each time, and starting a film alone takes several reads: its beginning, its index
 * near the end, and the place to play from.
 *
 * A read from the very beginning always asks the link itself, which keeps live channels and playlists as they were.
 *
 * The same file as in the phone app. Its tests are there.
 */
@OptIn(UnstableApi::class)
internal class RedirectMemoryDataSource private constructor(
    private val upstream: DataSource,
    private val ledTo: MutableMap<Uri, Uri>,
) : DataSource by upstream {

    override fun open(dataSpec: DataSpec): Long {
        val known = ledTo[dataSpec.uri].takeIf { dataSpec.position > 0L }
        if (known != null) {
            try {
                return upstream.open(dataSpec.withUri(known))
            } catch (error: HttpDataSource.HttpDataSourceException) {
                // The player gave this read up for one elsewhere, which says nothing about the place.
                val cause = error.cause
                if (cause is InterruptedIOException && cause !is SocketTimeoutException) throw error
                // Such places expire; the link knows the next one.
                ledTo.remove(dataSpec.uri)
                upstream.close()
            }
        }
        val length = upstream.open(dataSpec)
        upstream.uri?.takeIf { it != dataSpec.uri }?.let { ledTo[dataSpec.uri] = it }
        return length
    }

    // Not left to the delegation, which skips methods that Java interfaces implement themselves.
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    /** All sources of one factory share what they learned. */
    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        private val ledTo = ConcurrentHashMap<Uri, Uri>()

        override fun createDataSource(): DataSource = RedirectMemoryDataSource(upstream.createDataSource(), ledTo)
    }
}
