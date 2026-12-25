package com.nuvio.app.features.aisearch

import kotlinx.coroutines.flow.Flow

internal enum class PhoneAiStatus { Unavailable, NeedsDownload, Downloading, Ready }

/** A language model that runs on the phone. What the user asks never leaves the device. */
internal interface PhoneAi {
    suspend fun status(): PhoneAiStatus

    /**
     * Fetches the model, or follows a fetch already running. Emits the percentage (null while unknown) and completes
     * once the model is there. Throws [AiSearchException] when that fails. Not collecting doesn't stop the fetch.
     */
    fun download(): Flow<Int?>

    /** Stops a running download, and deletes the model. */
    suspend fun remove()

    /**
     * The model's answer to [request], piece by piece as it is written: a phone needs many seconds for all of it.
     * Throws [AiSearchException] when it fails.
     */
    fun answer(instructions: String, request: String): Flow<String>
}

/** Null on platforms without one, where AI search isn't offered. */
internal expect fun phoneAi(): PhoneAi?
