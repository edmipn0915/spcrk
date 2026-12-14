package com.spcrk.app.ai.engine

import android.content.Context
import android.util.Log
import com.spcrk.app.ai.StreamEvent
import com.spcrk.app.data.model.ModelConfig
import com.spcrk.app.util.DeviceCapability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import java.io.File

class LlamaEngineImpl(
    private val context: Context,
    private val installer: EngineInstaller
) : LlamaEngine {

    private companion object {
        const val TAG = "LlamaEngine"
    }

    private val modelsDir = File(context.filesDir, "local_models")

    @Volatile
    private var handle: Long = 0L

    private val _loadedPath = MutableStateFlow<String?>(null)
    override val loadedPath: StateFlow<String?> = _loadedPath.asStateFlow()

    private val _lastFailure = MutableStateFlow(LoadFailure.NONE)
    override val lastFailure: StateFlow<LoadFailure> = _lastFailure.asStateFlow()

    override fun isEngineAvailable(): Boolean {
        if (!DeviceCapability.supportsLocalEngine()) return false
        if (LlamaNative.isLoaded) return LlamaNative.isSupported()
        val lib = installer.libFile() ?: return false
        if (!lib.isFile) return false
        if (!LlamaNative.loadFromLibDir(lib.parentFile ?: return false)) return false
        return LlamaNative.isSupported()
    }

    @Synchronized
    override fun loadModel(path: String, params: LlamaContextParams): Boolean {
        if (!isEngineAvailable()) {
            _lastFailure.value = LoadFailure.UNSUPPORTED_DEVICE
            return false
        }
        val file = File(path)
        if (!file.exists() || !file.isFile) {
            _lastFailure.value = LoadFailure.FILE_NOT_FOUND
            return false
        }
        if (handle != 0L && _loadedPath.value == path) {
            _lastFailure.value = LoadFailure.NONE
            return true
        }
        val estimate = MemoryEstimator.estimate(context, file, params.nCtx)
        Log.i(
            TAG,
            "estimate required=${MemoryEstimator.formatBytes(estimate.requiredBytes)} " +
                "available=${MemoryEstimator.formatBytes(estimate.availableBytes)} " +
                "header=${estimate.fromHeader} fits=${estimate.fits}"
        )
        if (!estimate.fits) {
            _lastFailure.value = LoadFailure.INSUFFICIENT_MEMORY
            return false
        }
        if (handle != 0L) {
            LlamaNative.freeModel(handle)
            handle = 0L
            _loadedPath.value = null
        }
        LlamaNative.backendInit()
        val h = LlamaNative.loadModel(path, params.nCtx, params.nThreads, params.nGpuLayers)
        if (h == 0L) {
            _lastFailure.value = LoadFailure.LOAD_FAILED
            return false
        }
        handle = h
        _loadedPath.value = path
        _lastFailure.value = LoadFailure.NONE
        return true
    }

    @Synchronized
    override fun release() {
        if (handle != 0L) {
            LlamaNative.freeModel(handle)
            handle = 0L
        }
        _loadedPath.value = null
    }

    override fun stop() {
        if (handle != 0L) {
            LlamaNative.stop(handle)
        }
    }

    override fun chatStream(config: ModelConfig, messages: List<Map<String, Any>>): Flow<StreamEvent> = channelFlow {
        val params = LlamaContextParams()
        val path = resolvePath(config)
        if (path == null) {
            fail(this, "[錯誤: 找不到本地模型檔案]")
            return@channelFlow
        }
        if (!loadModel(path, params)) {
            fail(this, failureMessage(_lastFailure.value))
            return@channelFlow
        }
        val prompt = buildPrompt(messages)
        if (prompt.isBlank()) {
            fail(this, "[錯誤: 提示內容為空]")
            return@channelFlow
        }
        LlamaNative.generate(
            handle,
            prompt,
            params.maxTokens,
            params.temperature,
            params.topK,
            params.topP,
            params.minP
        ) { piece ->
            trySend(StreamEvent.Text(piece))
            true
        }
        trySend(StreamEvent.Done())
    }.flowOn(Dispatchers.IO)

    private fun fail(scope: ProducerScope<StreamEvent>, message: String) {
        scope.trySend(StreamEvent.Text(message))
        scope.trySend(StreamEvent.Done())
    }

    private fun failureMessage(failure: LoadFailure): String = when (failure) {
        LoadFailure.UNSUPPORTED_DEVICE -> "[錯誤: 此裝置不支援本地模型推論]"
        LoadFailure.FILE_NOT_FOUND -> "[錯誤: 找不到本地模型檔案]"
        LoadFailure.INSUFFICIENT_MEMORY -> "[錯誤: 記憶體不足，無法載入此模型]"
        LoadFailure.LOAD_FAILED -> "[錯誤: 無法載入本地模型]"
        LoadFailure.NONE -> "[錯誤: 無法載入本地模型]"
    }

    private fun resolvePath(config: ModelConfig): String? {
        val name = config.modelName.ifBlank { config.name }
        val file = File(modelsDir, name)
        return if (file.exists() && file.isFile) file.absolutePath else null
    }

    private fun buildPrompt(messages: List<Map<String, Any>>): String {
        val roles = ArrayList<String>()
        val contents = ArrayList<String>()
        for (message in messages) {
            val role = (message["role"] as? String) ?: "user"
            val content = when (val raw = message["content"]) {
                is String -> raw
                is List<*> -> raw.mapNotNull { part ->
                    (part as? Map<*, *>)?.let { map ->
                        (map["text"] as? String)
                    }
                }.joinToString("\n")
                else -> ""
            }
            if (content.isBlank()) continue
            roles.add(role)
            contents.add(content)
        }
        if (roles.isEmpty()) return ""
        return LlamaNative.applyChatTemplate(
            handle,
            roles.toTypedArray(),
            contents.toTypedArray(),
            true
        )
    }
}
