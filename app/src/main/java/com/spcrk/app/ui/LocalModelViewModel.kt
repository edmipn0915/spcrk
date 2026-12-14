package com.spcrk.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.AppContainer
import com.spcrk.app.getAppContainer
import com.spcrk.app.ai.AIManager
import com.spcrk.app.ai.CustomModelSlot
import com.spcrk.app.ai.api.LocalModelInfo
import com.spcrk.app.ai.api.LocalModelService
import com.spcrk.app.ai.download.DownloadEvent
import com.spcrk.app.ai.download.ModelMeta
import com.spcrk.app.ai.download.PartialDownload
import com.spcrk.app.ai.engine.LoadFailure
import com.spcrk.app.data.model.ModelConfig
import com.spcrk.app.service.ModelDownloadService
import com.spcrk.app.util.DeviceCapability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LocalModelUiState(
    val downloadedModels: List<LocalModelInfo> = emptyList(),
    val partials: List<PartialDownload> = emptyList(),
    val customSlot: LocalModelInfo? = null,
    val downloadingIds: Set<String> = emptySet(),
    val downloadProgress: Map<String, Float> = emptyMap(),
    val downloadSpeed: Map<String, Long> = emptyMap(),
    val downloadEta: Map<String, Long> = emptyMap(),
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)

class LocalModelViewModel(application: Application) : AndroidViewModel(application) {

    private val container: AppContainer = getAppContainer(application)
    private val localModelService = container.localModelService
    private val downloadStore = container.modelDownloadStore

    private val _uiState = MutableStateFlow(LocalModelUiState())
    val uiState: StateFlow<LocalModelUiState> = _uiState.asStateFlow()

    /** 下載的終局事件（完成／失敗／取消），供 UI 顯示 snackbar 與刷新清單。 */
    val downloadEvents: SharedFlow<DownloadEvent> = downloadStore.events

    init {
        loadModels()
        observeDownloads()
    }

    /**
     * 下載由前景服務執行，進度寫在行程級的 ModelDownloadStore。
     * 這裡只負責把它映射進 UI state，畫面重建或離開頁面都不影響下載。
     */
    private fun observeDownloads() {
        viewModelScope.launch {
            downloadStore.states.collect { states ->
                _uiState.value = _uiState.value.copy(
                    downloadingIds = states.keys,
                    downloadProgress = states.mapValues { it.value.fraction },
                    downloadSpeed = states.mapValues { it.value.bytesPerSecond },
                    downloadEta = states.mapValues { it.value.etaSeconds }
                )
            }
        }
    }

    private fun loadModels() {
        viewModelScope.launch {
            val downloaded = localModelService.getDownloadedModels()
            val partials = localModelService.getPartialDownloads()
            val states = downloadStore.states.value
            _uiState.value = LocalModelUiState(
                downloadedModels = downloaded,
                partials = partials,
                customSlot = resolveCustomSlot(downloaded),
                downloadingIds = states.keys,
                downloadProgress = states.mapValues { it.value.fraction },
                downloadSpeed = states.mapValues { it.value.bytesPerSecond },
                downloadEta = states.mapValues { it.value.etaSeconds },
                isLoading = false
            )
        }
    }

    /**
     * 專屬模型預留位永遠有值：檔案存在時取實際資訊（status = ready），
     * 否則回傳佔位資訊（status = reserved），讓 UI 能固定釘選一張卡片。
     */
    private fun resolveCustomSlot(downloaded: List<LocalModelInfo>): LocalModelInfo =
        downloaded.firstOrNull { it.id == CustomModelSlot.ID }
            ?: LocalModelInfo(
                id = CustomModelSlot.ID,
                name = CustomModelSlot.DISPLAY_NAME,
                type = CustomModelSlot.TYPE,
                sizeMB = 0,
                filePath = "",
                status = CustomModelSlot.STATUS_RESERVED
            )

    fun refreshModels() { loadModels() }

    fun importLocalFile(uri: Uri): Boolean {
        val success = localModelService.importLocalFile(uri)
        if (success) loadModels()
        return success
    }

    fun importCustomSlot(uri: Uri): Boolean {
        val success = localModelService.importCustomSlot(uri)
        if (success) loadModels()
        return success
    }

    fun isModelDownloaded(fileName: String): Boolean = localModelService.isModelDownloaded(fileName)

    /**
     * 送出下載意圖，實際傳輸交由前景服務處理。
     * 若磁碟上已有對應的 .part，LocalModelManager 會自動以 Range 續傳。
     */
    fun startDownload(
        modelId: String,
        url: String,
        fileName: String,
        displayName: String,
        repoId: String = "",
        type: String = ModelMeta.TYPE_UNKNOWN
    ) {
        if (modelId in downloadStore.activeIds()) return
        ModelDownloadService.start(
            getApplication<Application>(),
            modelId,
            url,
            fileName,
            displayName,
            repoId,
            type
        )
    }

    fun resumeDownload(partial: PartialDownload) {
        startDownload(
            modelId = partial.meta.modelId,
            url = partial.meta.url,
            fileName = partial.meta.fileName,
            displayName = partial.meta.fileName
        )
    }

    fun cancelDownload(modelId: String) {
        localModelService.cancelDownload(modelId)
    }

    /** 放棄續傳，連同 .part 與 sidecar 一併刪除。 */
    fun deletePartial(fileName: String): Boolean {
        val ok = localModelService.deletePartial(fileName)
        if (ok) loadModels()
        return ok
    }

    fun refreshModelsAfterDownload() { loadModels() }

    fun deleteModel(fileName: String): Boolean {
        val success = localModelService.deleteModel(fileName)
        if (success) loadModels()
        return success
    }

    fun isDeviceSupported(): Boolean = DeviceCapability.supportsLocalEngine()

    fun isEngineInstalled(): Boolean = container.engineInstaller.isInstalled()

    suspend fun installEngine(onProgress: (Float) -> Unit): Boolean =
        container.engineInstaller.install(onProgress)

    val engineFailure: StateFlow<LoadFailure> = container.llamaEngine.lastFailure

    fun lastDownloadError(): String? = localModelService.lastError

    fun loadAndUse(model: LocalModelInfo): Boolean {
        if (!container.llamaEngine.isEngineAvailable()) return false
        val store = container.modelConfigStore
        val fileName = model.id + ".gguf"
        val existing = store.getModelsByProvider(AIManager.LOCAL_PROVIDER)
            .firstOrNull { it.modelName == fileName }
        val configId: String
        if (existing != null) {
            store.updateConfig(existing.copy(isEnabled = true, isDefault = true))
            configId = existing.id
        } else {
            val config = ModelConfig(
                name = model.name,
                provider = AIManager.LOCAL_PROVIDER,
                apiKey = "",
                baseUrl = "",
                modelName = fileName,
                isEnabled = true,
                isDefault = true
            )
            store.addConfig(config)
            configId = config.id
        }
        store.setDefault(configId)
        container.settingsStore.setDefaultModelId(configId)
        return true
    }

    fun getErrorMessage(): String? = _uiState.value.errorMessage

    /** HuggingFace 端點：留空代表官方站，改動立即生效（Api 每次呼叫都重新讀取）。 */
    fun hfEndpoint(): String = container.settingsStore.hfEndpointFlow.value

    fun setHfEndpoint(endpoint: String) {
        container.settingsStore.setHfEndpoint(endpoint.trim())
    }

    fun hfToken(): String = container.hfTokenStore.token.orEmpty()

    fun setHfToken(token: String) {
        container.hfTokenStore.token = token.trim()
    }
}

class LocalModelViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(LocalModelViewModel::class.java))
            return LocalModelViewModel(application) as T
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
