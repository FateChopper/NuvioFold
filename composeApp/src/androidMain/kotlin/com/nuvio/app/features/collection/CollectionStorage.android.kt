package com.nuvio.app.features.collection

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

actual object CollectionStorage {
    private const val preferencesName = "nuvio_collections"
    private const val payloadKey = "collections_payload"
    private const val folderSnapshotKey = "folder_snapshot"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadPayload(): String? =
        preferences?.getString(ProfileScopedKey.of(payloadKey), null)

    actual fun savePayload(payload: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(payloadKey), payload)
            ?.apply()
    }

    actual fun loadFolderSnapshot(): String? =
        preferences?.getString(ProfileScopedKey.of(folderSnapshotKey), null)

    actual fun saveFolderSnapshot(payload: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(folderSnapshotKey), payload)
            ?.apply()
    }

    actual fun removeFolderSnapshot(profileId: Int) {
        preferences
            ?.edit()
            ?.remove(ProfileScopedKey.of(folderSnapshotKey, profileId))
            ?.apply()
    }
}
