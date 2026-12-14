package com.spcrk.app.ai.engine

import java.io.File

object LlamaNative {

    @Volatile
    private var loaded = false

    val isLoaded: Boolean get() = loaded

    fun loadFromLibDir(libDir: File): Boolean {
        if (loaded) return true
        val lib = File(libDir, LIB_NAME)
        // 載入前先驗證摘要：即使檔案被寫入也無法無聲替換引擎
        if (!EngineIntegrity.verify(lib)) return false
        return try {
            System.load(lib.absolutePath)
            loaded = true
            true
        } catch (t: Throwable) {
            false
        }
    }

    const val LIB_NAME = "libllamajni.so"

    external fun isSupported(): Boolean

    external fun backendInit()

    external fun loadModel(path: String, nCtx: Int, nThreads: Int, nGpuLayers: Int): Long

    external fun applyChatTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean
    ): String

    external fun generate(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        minP: Float,
        callback: TokenCallback
    )

    external fun stop(handle: Long)

    external fun freeModel(handle: Long)

    external fun modelInfo(handle: Long): LongArray
}
