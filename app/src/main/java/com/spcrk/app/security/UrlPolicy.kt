package com.spcrk.app.security

/**
 * URL 政策：只接受 http/https、host 合理、長度有限。
 *
 * 用在兩個地方：
 *  - MCP 匯入時驗證 HTTP 型伺服器的 `url`；
 *  - 備份還原時驗證還原回來的 MCP 伺服器。
 */
object UrlPolicy {

    private const val MAX_LENGTH = 2048
    private const val MAX_HOST_LENGTH = 253

    fun isHttpUrl(raw: String?): Boolean {
        val url = raw?.trim().orEmpty()
        if (url.isEmpty() || url.length > MAX_LENGTH) return false
        val lower = url.lowercase()
        val rest = when {
            lower.startsWith("https://") -> url.substring(8)
            lower.startsWith("http://") -> url.substring(7)
            else -> return false
        }
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty()) return false
        val host = authority.substringBefore(':').trim()
        if (host.isEmpty() || host.length > MAX_HOST_LENGTH) return false
        if (host.startsWith(".") || host.endsWith(".")) return false
        return host.all { ch ->
            ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_' || ch == '[' || ch == ']'
        }
    }
}
