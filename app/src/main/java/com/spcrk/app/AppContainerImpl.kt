package com.spcrk.app

import android.app.Application
import com.spcrk.app.ai.AIManager
import com.spcrk.app.ai.DocumentManager
import com.spcrk.app.ai.LocalModelManager
import com.spcrk.app.ai.McpManager
import com.spcrk.app.ai.OcrManager
import com.spcrk.app.ai.SearchEngine
import com.spcrk.app.ai.SkillManager
import com.spcrk.app.ai.api.DocumentService
import com.spcrk.app.ai.api.LocalModelService
import com.spcrk.app.ai.api.McpService
import com.spcrk.app.ai.api.OcrService
import com.spcrk.app.ai.api.SkillService
import com.spcrk.app.ai.engine.EngineInstaller
import com.spcrk.app.ai.engine.LlamaEngine
import com.spcrk.app.ai.engine.LlamaEngineImpl
import com.spcrk.app.ai.download.HuggingFaceTokenStore
import com.spcrk.app.ai.download.ModelDownloadStore
import com.spcrk.app.ai.hf.HuggingFaceApi
import com.spcrk.app.ai.hf.OkHttpHfHttp
import com.spcrk.app.data.BackupManager
import com.spcrk.app.data.ModelConfigStore
import com.spcrk.app.data.Repository
import com.spcrk.app.data.SettingsStore
import com.spcrk.app.downloader.VideoDownloader
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainerImpl(private val app: Application) : AppContainer {

    /**
     * 搜尋 API 專用：逾時比模型下載短很多，
     * 讓「搜尋不到」很快變成錯誤訊息，而不是讓使用者盯著轉圈圈。
     */
    private val hfApiClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    override val repository: Repository by lazy { Repository(app) }
    override val engineInstaller: EngineInstaller by lazy { EngineInstaller(app) }
    override val llamaEngine: LlamaEngine by lazy { LlamaEngineImpl(app, engineInstaller) }
    override val aiManager: AIManager by lazy { AIManager(llamaEngine) }
    override val searchEngine: SearchEngine by lazy { SearchEngine() }
    override val mcpService: McpService by lazy { McpManager() }
    override val skillService: SkillService by lazy { SkillManager(app, searchEngine) }
    override val documentService: DocumentService by lazy { DocumentManager(app, repository) }
    override val ocrService: OcrService by lazy { OcrManager(app) }
    override val hfTokenStore: HuggingFaceTokenStore by lazy { HuggingFaceTokenStore(app) }
    override val localModelService: LocalModelService by lazy { LocalModelManager(app, hfTokenStore) }
    override val videoDownloader: VideoDownloader by lazy { VideoDownloader() }
    override val settingsStore: SettingsStore by lazy { SettingsStore.getInstance() }
    override val modelConfigStore: ModelConfigStore by lazy { ModelConfigStore(app) }
    override val backupManager: BackupManager by lazy { BackupManager(app, repository) }
    override val modelDownloadStore: ModelDownloadStore by lazy { ModelDownloadStore() }
    override val huggingFaceApi: HuggingFaceApi by lazy {
        HuggingFaceApi(
            endpoint = { settingsStore.hfEndpointFlow.value },
            token = { hfTokenStore.token },
            http = OkHttpHfHttp(hfApiClient)
        )
    }

    suspend fun initializeBuiltInSkills() {
        skillService.initializeBuiltInSkills()
    }
}
