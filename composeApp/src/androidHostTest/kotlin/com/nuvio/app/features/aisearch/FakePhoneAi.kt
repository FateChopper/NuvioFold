package com.nuvio.app.features.aisearch

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow

/** Stands in for the model, which is too large and slow for tests. */
internal class FakePhoneAi(
    private var status: PhoneAiStatus = PhoneAiStatus.Ready,
    private val download: suspend FlowCollector<Int?>.() -> Unit = {},
    private val answer: suspend (request: String) -> String = { "none" },
) : PhoneAi {
    override suspend fun status() = status
    override fun download(): Flow<Int?> = flow(download)
    override suspend fun remove() {
        status = PhoneAiStatus.NeedsDownload
    }

    // In small pieces, as the real one does.
    override fun answer(instructions: String, request: String): Flow<String> = flow {
        answer(request.removePrefix("Request: ")).chunked(7).forEach { emit(it) }
    }
}
