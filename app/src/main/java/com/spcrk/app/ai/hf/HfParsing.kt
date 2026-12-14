package com.spcrk.app.ai.hf

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * HuggingFace Hub 回應的純解析邏輯。
 *
 * 任何格式錯誤都退化為空結果，不讓壞資料把整頁打掛。
 */
object HfParsing {

    private val SHARD_REGEX = Regex("^.*?-\\d{5}-of-\\d{5}\\.gguf$", RegexOption.IGNORE_CASE)

    /** Mesh LLM 分層封裝的清單檔名；它一出現就代表這個 repo 不是可直接下載的完整模型。 */
    const val LAYER_PACKAGE_MANIFEST = "model-package.json"

    fun parseSearchResults(json: String): List<HfRepoSummary> {
        val array = try {
            JSONArray(json)
        } catch (e: JSONException) {
            return emptyList()
        }

        val out = ArrayList<HfRepoSummary>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) continue
            if (!obj.has("downloads")) continue

            val slash = id.indexOf('/')
            val author = if (slash > 0) id.substring(0, slash) else ""
            val name = if (slash > 0) id.substring(slash + 1) else id

            out += HfRepoSummary(
                id = id,
                author = author,
                name = name,
                downloads = obj.optLong("downloads", 0L),
                likes = obj.optLong("likes", 0L),
                lastModified = obj.optString("lastModified", ""),
                gated = obj.optBoolean("gated", false)
            )
        }
        return out
    }

    fun parseGgufFiles(json: String): List<HfGgufFile> {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            return emptyList()
        }

        val siblings = root.optJSONArray("siblings") ?: return emptyList()
        val out = ArrayList<HfGgufFile>(siblings.length())
        for (i in 0 until siblings.length()) {
            val obj = siblings.optJSONObject(i) ?: continue
            val path = obj.optString("rfilename", "")
            if (!isGgufFile(path) || isShardedGgufFile(path)) continue
            out += HfGgufFile(path = path, sizeBytes = obj.optLong("size", 0L))
        }
        return out.sortedBy { it.sizeBytes }
    }

    /**
     * repo 是否為 Mesh LLM 的 layer-package（以清單檔存在與否判定）。
     *
     * 這種封裝把一個模型拆成一層一個 `.gguf`，任何單一檔案都無法載入，
     * 所以不能照一般 repo 列出檔案。
     */
    fun hasLayerPackage(json: String): Boolean {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            return false
        }
        val siblings = root.optJSONArray("siblings") ?: return false
        for (i in 0 until siblings.length()) {
            val obj = siblings.optJSONObject(i) ?: continue
            if (obj.optString("rfilename", "") == LAYER_PACKAGE_MANIFEST) return true
        }
        return false
    }

    /**
     * 從 layer-package 的 manifest 取出它聲明的原始完整 GGUF。
     *
     * 取不到來源就回 null：寧可什麼都不給，也不要列出一堆單層檔案假裝是模型。
     */
    fun layerPackageSource(manifestJson: String): HfGgufFile? {
        val root = try {
            JSONObject(manifestJson)
        } catch (e: JSONException) {
            return null
        }
        val source = root.optJSONObject("source_model") ?: return null
        val repo = source.optString("repo", "").trim()
        if (repo.isEmpty()) return null
        val path = source.optString("primary_file", "").trim().ifEmpty {
            source.optJSONArray("files")?.optJSONObject(0)?.optString("path", "").orEmpty()
        }
        if (path.isEmpty()) return null
        return HfGgufFile(path = path, sizeBytes = 0L, sourceRepoId = repo)
    }

    fun isShardedGgufFile(fileName: String): Boolean = SHARD_REGEX.matches(fileName)

    fun isGgufFile(fileName: String): Boolean = fileName.endsWith(".gguf", ignoreCase = true)
}
