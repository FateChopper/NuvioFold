package com.nuvio.app.features.addons

import com.nuvio.app.foldable.AddonHealth

internal suspend fun fetchAddonResponseText(
    url: String,
    forceRefresh: Boolean = false,
): String = AddonHealth.track(url) {
    if (forceRefresh) {
        httpGetTextWithHeaders(
            url = url,
            headers = mapOf("Cache-Control" to "no-cache"),
        )
    } else {
        httpGetText(url)
    }
}
