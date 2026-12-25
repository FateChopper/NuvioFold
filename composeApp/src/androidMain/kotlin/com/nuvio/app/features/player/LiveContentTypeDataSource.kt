package com.nuvio.app.features.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec

/**
 * Tells [onType] what the server says each response of [upstream] is. Many channel links do not show that they are HLS.
 * The failed try then already holds the answer, and asking the server again takes up to several seconds.
 */
@OptIn(UnstableApi::class)
internal class LiveContentTypeDataSource(
    private val upstream: DataSource,
    private val onType: (contentType: String?, path: String) -> Unit,
) : DataSource by upstream {
    override fun open(dataSpec: DataSpec): Long = upstream.open(dataSpec).also {
        val type = upstream.responseHeaders.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value?.lastOrNull()
        onType(type, upstream.uri?.path.orEmpty())
    }

    // Has a default in Java, which delegation would call instead of the upstream's own.
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    class Factory(private val upstream: DataSource.Factory, private val onType: (String?, String) -> Unit) : DataSource.Factory {
        override fun createDataSource(): DataSource = LiveContentTypeDataSource(upstream.createDataSource(), onType)
    }
}

internal fun isHlsResponse(contentType: String?, path: String): Boolean =
    contentType?.contains("mpegurl", ignoreCase = true) == true || path.endsWith(".m3u8", ignoreCase = true)
