package com.spcrk.app.ai.engine

import com.spcrk.app.ai.StreamEvent
import com.spcrk.app.data.model.ModelConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface LlamaEngine {

    fun isEngineAvailable(): Boolean

    val loadedPath: StateFlow<String?>

    val lastFailure: StateFlow<LoadFailure>

    fun loadModel(path: String, params: LlamaContextParams): Boolean

    fun release()

    fun stop()

    fun chatStream(config: ModelConfig, messages: List<Map<String, Any>>): Flow<StreamEvent>
}
