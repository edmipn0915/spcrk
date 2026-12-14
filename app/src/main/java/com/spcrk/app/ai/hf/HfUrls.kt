package com.spcrk.app.ai.hf

/**
 * HuggingFace Hub 的 URL 組裝。
 *
 * 只做純字串處理，不碰網路，方便單元測試與鏡像站切換。
 */
object HfUrls {

    const val DEFAULT_ENDPOINT = "https://huggingface.co"

    private const val HEX = "0123456789ABCDEF"

    fun searchUrl(endpoint: String, query: HfSearchQuery): String {
        val params = ArrayList<String>(7)
        if (query.search.isNotBlank()) {
            params += "search=" + encode(query.search, spaceAsPlus = true, keepSlash = false)
        }
        if (query.author.isNotBlank()) {
            params += "author=" + encode(query.author, spaceAsPlus = true, keepSlash = false)
        }
        if (query.sort.needsDirection) {
            params += "sort=" + query.sort.apiValue
            params += "direction=" + if (query.descending) "-1" else "1"
        }
        params += "limit=${query.limit}"
        params += "filter=gguf"
        params += "full=true"
        return apiBase(endpoint) + "?" + params.joinToString("&")
    }

    fun detailUrl(endpoint: String, repoId: String): String =
        apiBase(endpoint) + "/" + repoId.trim('/') + "?blobs=true"

    fun resolveUrl(endpoint: String, repoId: String, filePath: String): String =
        endpoint.trimEnd('/') + "/" + repoId.trim('/') + "/resolve/main/" +
            encode(filePath, spaceAsPlus = false, keepSlash = true)

    fun nextPageUrl(linkHeader: String?, endpoint: String): String? {
        if (linkHeader.isNullOrBlank()) return null
        for (part in linkHeader.split(',')) {
            if (!part.contains("rel=\"next\"")) continue
            val start = part.indexOf('<')
            if (start < 0) continue
            val end = part.indexOf('>', start + 1)
            if (end < 0) continue
            val target = part.substring(start + 1, end).trim()
            if (target.isEmpty()) continue
            return if (target.startsWith("http://") || target.startsWith("https://")) {
                target
            } else {
                endpoint.trimEnd('/') + if (target.startsWith("/")) target else "/$target"
            }
        }
        return null
    }

    private fun apiBase(endpoint: String): String = endpoint.trimEnd('/') + "/api/models"

    private fun encode(raw: String, spaceAsPlus: Boolean, keepSlash: Boolean): String {
        val sb = StringBuilder(raw.length + 8)
        for (ch in raw) {
            when {
                ch.code < 0x80 && (ch.isLetterOrDigit() || ch == '-' || ch == '_' ||
                    ch == '.' || ch == '~') -> sb.append(ch)
                ch == '/' && keepSlash -> sb.append('/')
                ch == ' ' && spaceAsPlus -> sb.append('+')
                else -> {
                    for (b in ch.toString().toByteArray(Charsets.UTF_8)) {
                        val v = b.toInt() and 0xFF
                        sb.append('%').append(HEX[v shr 4]).append(HEX[v and 0x0F])
                    }
                }
            }
        }
        return sb.toString()
    }
}
