package com.nuvio.app.features.profiles

/** R6: a [ProfileUnlockKeys] that records which slots had their key-store key deleted. */
internal class RecordingUnlockKeys : ProfileUnlockKeys {
    val deleted = mutableListOf<Int>()

    override fun create(profileIndex: Int): Boolean = true

    override fun openCipher(profileIndex: Int): ProfileUnlockCipher = ProfileUnlockCipher.Missing

    override fun delete(profileIndex: Int) {
        deleted += profileIndex
    }
}

/** Runs [test] with [ProfilePinCacheStorage]'s key store replaced by a recorder, restoring the real one after. */
internal inline fun <T> withRecordedUnlockKeys(test: (RecordingUnlockKeys) -> T): T {
    val previous = ProfilePinCacheStorage.unlockKeys
    val keys = RecordingUnlockKeys()
    ProfilePinCacheStorage.unlockKeys = keys
    return try {
        test(keys)
    } finally {
        ProfilePinCacheStorage.unlockKeys = previous
    }
}
