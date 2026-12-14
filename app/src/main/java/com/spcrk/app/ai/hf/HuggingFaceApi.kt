package com.spcrk.app.ai.hf

import java.io.IOException

/** 一頁搜尋結果。 */
data class HfSearchPage(
    val repos: List<HfRepoSummary>,
    val nextPageUrl: String?
)

/**
 * HuggingFace Hub 的唯讀 API。
 *
 * endpoint 與 token 都用 lambda 取得，讓設定改動立即生效，不必重建實例。
 */
class HuggingFaceApi(
    private val endpoint: () -> String,
    private val token: () -> String?,
    private val http: HfHttp
) {

    suspend fun search(query: HfSearchQuery, pageUrl: String? = null): HfSearchPage {
        val api = resolvedEndpoint()
        val url = pageUrl?.takeIf { it.isNotBlank() } ?: HfUrls.searchUrl(api, query)
        val response = get(url)
        return HfSearchPage(
            repos = HfParsing.parseSearchResults(response.body),
            nextPageUrl = HfUrls.nextPageUrl(response.linkHeader, api)
        )
    }

    suspend fun files(repoId: String): List<HfGgufFile> {
        val endpoint = resolvedEndpoint()
        val response = get(HfUrls.detailUrl(endpoint, repoId))
        if (HfParsing.hasLayerPackage(response.body)) {
            return listOfNotNull(layerPackageSource(endpoint, repoId))
        }
        return HfParsing.parseGgufFiles(response.body)
    }

    /**
     * layer-package 的每個檔案都只是一層，單獨下載無法載入；
     * 改抓 manifest 指到的原始完整 GGUF。manifest 讀不到就回 null。
     */
    private suspend fun layerPackageSource(endpoint: String, repoId: String): HfGgufFile? =
        runCatching {
            HfParsing.layerPackageSource(
                get(HfUrls.resolveUrl(endpoint, repoId, HfParsing.LAYER_PACKAGE_MANIFEST)).body
            )
        }.getOrNull()

    /** 下載用的 resolve URL。放在這裡是為了讓 endpoint 的選擇只有一個來源。 */
    fun downloadUrl(repoId: String, filePath: String): String =
        HfUrls.resolveUrl(resolvedEndpoint(), repoId, filePath)

    private fun resolvedEndpoint(): String =
        endpoint().trim().ifBlank { HfUrls.DEFAULT_ENDPOINT }

    private suspend fun get(url: String): HfHttpResponse {
        val response = try {
            http.get(url, token())
        } catch (e: IOException) {
            throw HfException(0, e.message ?: "network failure")
        }
        if (response.code !in 200..299) {
            throw HfException(response.code, "HTTP ${response.code}")
        }
        return response
    }
}
