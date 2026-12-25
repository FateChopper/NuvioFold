@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.core.storage

import platform.Foundation.NSUserDefaults
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import com.nuvio.app.features.profiles.MAX_PROFILES

internal actual object PlatformLocalAccountDataCleaner {
    actual fun wipe() {
        val defaults = NSUserDefaults.standardUserDefaults

        AccountDefaultsWipeKeys.keys(MAX_PROFILES).forEach(defaults::removeObjectForKey)

        for (key in defaults.dictionaryRepresentation().keys) {
            val keyString = key as? String ?: continue
            if (
                keyString.startsWith("stream_link_") ||
                keyString.startsWith("cw_enrichment_cache_")
            ) {
                defaults.removeObjectForKey(keyString)
            }
        }

        val scraperCodePath = "${NSHomeDirectory()}/Library/Application Support/nuvio_plugin_scrapers"
        if (NSFileManager.defaultManager.fileExistsAtPath(scraperCodePath)) {
            NSFileManager.defaultManager.removeItemAtPath(scraperCodePath, null)
        }
        val membershipPath = "${NSHomeDirectory()}/Library/Application Support/NuvioMembership"
        if (NSFileManager.defaultManager.fileExistsAtPath(membershipPath)) {
            NSFileManager.defaultManager.removeItemAtPath(membershipPath, null)
        }
    }
}
