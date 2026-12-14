package com.spcrk.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.getAppContainer
import com.spcrk.app.ai.hf.HfException
import com.spcrk.app.ai.hf.HfGgufFile
import com.spcrk.app.ai.hf.HfRepoSummary
import com.spcrk.app.ai.hf.HfSearchQuery
import com.spcrk.app.ai.hf.HfSort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class HfSearchUiState(
    val query: String = "",
    val sort: HfSort = HfSort.DOWNLOADS,
    val repos: List<HfRepoSummary> = emptyList(),
    val expandedRepoId: String? = null,
    val filesByRepo: Map<String, List<HfGgufFile>> = emptyMap(),
    val searching: Boolean = false,
    val loadingMore: Boolean = false,
    val filesLoadingFor: String? = null,
    val nextPageUrl: String? = null,
    val hasSearched: Boolean = false,
    val errorCode: Int? = null
) {
    val expandedFiles: List<HfGgufFile>? get() = expandedRepoId?.let { filesByRepo[it] }
}

/**
 * HuggingFace Hub 搜尋。
 *
 * 下載不歸這裡管：搜尋頁只負責「找到檔案並把意圖交出去」，
 * 實際傳輸沿用 Phase 6 的前景服務，進度由 LocalModelViewModel 統一呈現。
 */
class HfSearchViewModel(application: Application) : AndroidViewModel(application) {

    private val api = getAppContainer(application).huggingFaceApi

    private val _uiState = MutableStateFlow(HfSearchUiState())
    val uiState: StateFlow<HfSearchUiState> = _uiState.asStateFlow()

    private var lastQuery = HfSearchQuery(limit = PAGE_SIZE)

    fun setQuery(value: String) {
        _uiState.value = _uiState.value.copy(query = value)
    }

    /** 換排序等於換一組結果，已搜尋過就立刻重查。 */
    fun setSort(sort: HfSort) {
        if (_uiState.value.sort == sort) return
        _uiState.value = _uiState.value.copy(sort = sort)
        if (_uiState.value.hasSearched) search()
    }

    fun search() {
        val state = _uiState.value
        if (state.searching) return
        val query = HfSearchQuery(
            search = state.query.trim(),
            sort = state.sort,
            descending = true,
            limit = PAGE_SIZE
        )
        lastQuery = query
        _uiState.value = state.copy(
            searching = true,
            loadingMore = false,
            errorCode = null,
            repos = emptyList(),
            expandedRepoId = null,
            filesByRepo = emptyMap(),
            filesLoadingFor = null,
            nextPageUrl = null,
            hasSearched = true
        )
        viewModelScope.launch { fetchPage(query, pageUrl = null, append = false) }
    }

    fun loadMore() {
        val state = _uiState.value
        val next = state.nextPageUrl ?: return
        if (state.searching || state.loadingMore) return
        _uiState.value = state.copy(loadingMore = true, errorCode = null)
        viewModelScope.launch { fetchPage(lastQuery, pageUrl = next, append = true) }
    }

    /** 展開 repo 時才去抓檔案清單，抓過就快取。 */
    fun toggleRepo(repoId: String) {
        val state = _uiState.value
        if (state.expandedRepoId == repoId) {
            _uiState.value = state.copy(expandedRepoId = null)
            return
        }
        if (state.filesByRepo.containsKey(repoId)) {
            _uiState.value = state.copy(expandedRepoId = repoId)
            return
        }
        _uiState.value = state.copy(
            expandedRepoId = repoId,
            filesLoadingFor = repoId,
            errorCode = null
        )
        viewModelScope.launch {
            try {
                val files = api.files(repoId)
                _uiState.value = _uiState.value.copy(
                    filesByRepo = _uiState.value.filesByRepo + (repoId to files),
                    filesLoadingFor = null
                )
            } catch (e: HfException) {
                _uiState.value = _uiState.value.copy(filesLoadingFor = null, errorCode = e.code)
            }
        }
    }

    fun consumeError() {
        _uiState.value = _uiState.value.copy(errorCode = null)
    }

    /** 下載 URL 由 API 產生，確保鏡像站設定同時套用到搜尋與下載。 */
    fun downloadUrl(repoId: String, filePath: String): String =
        api.downloadUrl(repoId, filePath)

    private suspend fun fetchPage(query: HfSearchQuery, pageUrl: String?, append: Boolean) {
        try {
            val page = api.search(query, pageUrl)
            _uiState.value = _uiState.value.copy(
                repos = if (append) _uiState.value.repos + page.repos else page.repos,
                nextPageUrl = page.nextPageUrl,
                searching = false,
                loadingMore = false
            )
        } catch (e: HfException) {
            _uiState.value = _uiState.value.copy(
                searching = false,
                loadingMore = false,
                errorCode = e.code
            )
        }
    }

    companion object {
        const val PAGE_SIZE = 20
    }
}

class HfSearchViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(HfSearchViewModel::class.java))
            return HfSearchViewModel(application) as T
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
