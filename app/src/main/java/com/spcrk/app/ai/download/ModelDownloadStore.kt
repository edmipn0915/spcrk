package com.spcrk.app.ai.download

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 下載狀態的唯一交會點：Service 寫、UI 讀。
 *
 * 放在行程級單例（AppContainer）而非 ViewModel，是因為下載跑在前景服務裡，
 * 必須比任何畫面活得久 —— 使用者離開本地模型頁時，進度不能消失。
 */
class ModelDownloadStore {

    private val _states = MutableStateFlow<Map<String, ModelDownloadState>>(emptyMap())
    val states: StateFlow<Map<String, ModelDownloadState>> = _states.asStateFlow()

    private val _events = MutableSharedFlow<DownloadEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<DownloadEvent> = _events.asSharedFlow()

    fun activeIds(): Set<String> = _states.value.keys

    fun update(state: ModelDownloadState) {
        _states.update { it + (state.modelId to state) }
    }

    fun remove(modelId: String) {
        _states.update { it - modelId }
    }

    fun emit(event: DownloadEvent) {
        _events.tryEmit(event)
    }
}
