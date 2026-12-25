package com.nuvio.app.features.collection

internal expect object CollectionStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)

    /** The active profile's last opened folder ([FolderSnapshot] JSON), or null (N7). */
    fun loadFolderSnapshot(): String?
    fun saveFolderSnapshot(payload: String)

    /** Drops [profileId]'s folder snapshot, when that profile is deleted. */
    fun removeFolderSnapshot(profileId: Int)
}
