package com.spcrk.app.ai.hf

/** HuggingFace Hub 的排序選項，值即 API 的 `sort` 參數。 */
enum class HfSort(val apiValue: String) {
    DOWNLOADS("downloads"),
    LIKES("likes"),
    LAST_MODIFIED("lastModified"),
    RELEVANCE("relevance");

    /** relevance 是伺服器預設，帶 sort/direction 反而會改變語意。 */
    val needsDirection: Boolean get() = this != RELEVANCE
}

/** 一次搜尋的查詢條件。 */
data class HfSearchQuery(
    val search: String = "",
    val author: String = "",
    val sort: HfSort = HfSort.DOWNLOADS,
    val descending: Boolean = true,
    val limit: Int = 20
)

/** 搜尋結果中的一個 repo。 */
data class HfRepoSummary(
    val id: String,
    val author: String,
    val name: String,
    val downloads: Long,
    val likes: Long,
    val lastModified: String,
    val gated: Boolean
)

/** repo 內一個可下載的 GGUF 檔案。 */
data class HfGgufFile(
    val path: String,
    val sizeBytes: Long,
    /**
     * 非 null 時，實際下載來源要改用這個 repo。
     *
     * Mesh LLM 的 layer-package 把模型拆成一層一個檔，單獨下載無法載入；
     * 這時改指向 manifest 聲明的原始完整 GGUF。
     */
    val sourceRepoId: String? = null
)
