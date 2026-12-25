package com.nuvio.app.features.collection

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

actual object CollectionStorage {
    private const val payloadKey = "collections_payload"
    private const val folderSnapshotKey = "folder_snapshot"

    actual fun loadPayload(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(payloadKey))

    actual fun savePayload(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of(payloadKey))
    }

    actual fun loadFolderSnapshot(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(folderSnapshotKey))

    actual fun saveFolderSnapshot(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of(folderSnapshotKey))
    }

    actual fun removeFolderSnapshot(profileId: Int) {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(ProfileScopedKey.of(folderSnapshotKey, profileId))
    }
}
