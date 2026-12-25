package com.nuvio.app.features.aisearch

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.ai_search_download_notification
import org.jetbrains.compose.resources.getString
import java.util.concurrent.Executors

/** Gemma 4 E2B run by LiteRT-LM, inside the app: on the graphics chip where that works, else on the processor. */
@SuppressLint("StaticFieldLeak") // The application context.
internal object GemmaAi : PhoneAi {
    /** What an "8 GB" phone reports. With less, Android would close the app or everything around it. */
    private const val MIN_MEMORY = 7_000_000_000L
    private const val MAX_TOKENS = 4096
    private const val IDLE_MS = 120_000L
    private const val MAX_GPU_CRASHES = 2

    private var context: Context? = null
    private val model by lazy { GemmaModel(checkNotNull(context)) }
    private val preferences by lazy { checkNotNull(context).getSharedPreferences("ai_search_engine", Context.MODE_PRIVATE) }

    /** The engine is only touched from this thread, and only while holding [lock]. */
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "NuvioAiSearch") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val lock = Mutex()
    @Volatile
    private var engine: Engine? = null
    private var idle: Job? = null

    fun initialize(context: Context) {
        this.context = context.applicationContext
    }

    /** Frees the model's memory now rather than after [IDLE_MS], unless it is writing an answer. */
    fun release() {
        if (engine == null) return
        scope.launch {
            if (!lock.tryLock()) return@launch
            try {
                unload()
            } finally {
                lock.unlock()
            }
        }
    }

    override suspend fun status(): PhoneAiStatus = when {
        !isSupported() -> PhoneAiStatus.Unavailable
        model.isReady -> PhoneAiStatus.Ready
        model.isDownloading -> PhoneAiStatus.Downloading
        else -> PhoneAiStatus.NeedsDownload
    }

    private fun isSupported(): Boolean {
        val context = context ?: return false
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        return memory.totalMem >= MIN_MEMORY && Build.SUPPORTED_ABIS.firstOrNull() in setOf("arm64-v8a", "x86_64")
    }

    override fun download(): Flow<Int?> = flow { emitAll(model.download(getString(Res.string.ai_search_download_notification))) }

    override suspend fun remove() = lock.withLock {
        withContext(thread) {
            unload()
            model.remove()
            engineCache?.deleteRecursively()
            gpuCrashes = 0
        }
    }

    override fun answer(instructions: String, request: String): Flow<String> = flow {
        lock.withLock {
            idle?.cancel()
            try {
                val onGpu = gpuCrashes < MAX_GPU_CRASHES
                try {
                    write(onGpu, instructions, request)
                } catch (error: EngineFailure) {
                    unload()
                    if (!onGpu) throw AiSearchException(AiSearchProblem.Unavailable)
                    // Some phones' graphics drivers can't run the model. The processor is slower, but always can.
                    gpuCrashes = MAX_GPU_CRASHES
                    emit("\n")
                    try {
                        write(false, instructions, request)
                    } catch (_: EngineFailure) {
                        unload()
                        throw AiSearchException(AiSearchProblem.Unavailable)
                    }
                }
            } finally {
                // It takes over a gigabyte of memory, which the player may want.
                idle = scope.launch {
                    delay(IDLE_MS)
                    lock.withLock { unload() }
                }
            }
        }
    }.flowOn(thread)

    /** A driver can also take the whole app down. Counted before each try and cleared after, so that is noticed. */
    private var gpuCrashes: Int
        get() = preferences.getInt("gpu_crashes", 0)
        @SuppressLint("ApplySharedPref", "UseKtx") // A crash would lose an asynchronous write.
        set(value) {
            preferences.edit().putInt("gpu_crashes", value).commit()
        }

    /** The engine keeps a prepared copy of parts of the model here, up to about 800 MB. */
    private val engineCache get() = context?.cacheDir?.resolve("ai")

    private suspend fun FlowCollector<String>.write(
        onGpu: Boolean,
        instructions: String,
        request: String,
    ) {
        val crashes = gpuCrashes
        if (onGpu) gpuCrashes = crashes + 1
        try {
            val conversation = engineCall {
                load(onGpu).createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(instructions),
                        // Cool, so that it recalls real titles rather than inventing them.
                        samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.2),
                    ),
                )
            }
            try {
                emitAll(conversation.pieces(request))
            } finally {
                conversation.close()
            }
        } finally {
            // Reached unless the app itself went down.
            if (onGpu) gpuCrashes = crashes
        }
    }

    private fun Conversation.pieces(request: String): Flow<String> = flow {
        val pieces = Channel<String>(Channel.UNLIMITED)
        engineCall {
            sendMessageStream(
                request,
                object : MessageCallback {
                    override fun onMessage(message: Message) {
                        pieces.trySend(message.toString())
                    }

                    override fun onDone() {
                        pieces.close()
                    }

                    override fun onError(throwable: Throwable) {
                        pieces.close(EngineFailure(throwable))
                    }
                },
            )
        }
        var finished = false
        try {
            for (piece in pieces) emit(piece)
            finished = true
        } finally {
            // Closing a conversation that is still writing crashes, so wait until it has stopped.
            if (!finished) {
                withContext(NonCancellable) {
                    runCatching {
                        cancelProcess()
                        for (piece in pieces) Unit
                    }
                }
            }
        }
    }

    private fun load(onGpu: Boolean): Engine = engine ?: run {
        val context = checkNotNull(context)
        val file = model.file?.takeIf { model.isReady } ?: throw EngineFailure(null)
        Engine(
            EngineConfig(
                modelPath = file.absolutePath,
                backend = if (onGpu) Backend.GPU() else Backend.CPU(),
                maxNumTokens = MAX_TOKENS,
                cacheDir = checkNotNull(engineCache).apply { mkdirs() }.absolutePath,
            ),
        ).also {
            it.initialize()
            engine = it
        }
    }

    private fun unload() {
        runCatching { engine?.close() }
        engine = null
    }

    private class EngineFailure(cause: Throwable?) : Exception(cause)

    /** The library throws several unrelated types, and link errors on phones it wasn't built for. */
    private inline fun <T> engineCall(block: () -> T): T =
        try {
            block()
        } catch (error: EngineFailure) {
            throw error
        } catch (error: Throwable) {
            throw EngineFailure(error)
        }
}
