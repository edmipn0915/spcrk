package com.spcrk.app.security

import com.spcrk.app.data.ExpiryItem
import com.spcrk.app.data.McpServer

/**
 * 備份還原政策。
 *
 * 背景（CWE-345 / CWE-502 / CWE-78）：
 *  - 舊版 `restoreFromJson` 先 `wipeAllData()` 才解析 → 畸形備份造成不可逆資料遺失；
 *  - `mcpServers` 一併還原 → 之後連線即執行備份檔指定的 command；
 *  - `jsonToPrefs` 無條件寫入 → 可改 `baseUrl` / `hf_endpoint` 等端點，把流量導向攻擊者。
 *
 * 這個類別只做「純決策」，I/O 由呼叫端負責 → 可直接單元測試。
 */
object BackupRestorePolicy {

    /**
     * 端點類設定不由備份還原。
     * 理由：備份檔是可被分享、可被偽造的輸入；端點被改寫等於把後續流量（含 API key）
     * 導向攻擊者端點。使用者要改端點時應自己到設定頁改。
     */
    private val DENIED_PREF_KEYS = setOf(
        "hf_endpoint",
        "search_base_url",
        "ollama_url",
        "webdav_url"
    )

    /**
     * 敏感值永不進出備份：
     *  - Keystore 金鑰不可匯出，密文帶到別台裝置也解不開；
     *  - 把密碼/金鑰寫進可分享的明文 JSON 更糟。
     * `model_*_apiKey` 以字尾判斷（供應商 apiKey 是動態命名）。
     */
    private val SECRET_PREF_KEYS = setOf("webdav_password", "search_api_key")

    fun isSecretPrefKey(key: String): Boolean =
        key in SECRET_PREF_KEYS || key.endsWith("_apiKey")

    fun prefsAllowedForRestore(key: String): Boolean =
        key.isNotBlank() && key !in DENIED_PREF_KEYS && !isSecretPrefKey(key)

    /**
     * 取出備份的 `database` 節點；缺少就丟 [IllegalArgumentException]。
     *
     * 這個檢查必須在 `wipeAllData()` **之前**呼叫，否則畸形備份會先清空使用者資料
     * 才發現格式錯誤（舊版缺陷）。
     */
    fun requireDatabase(root: com.google.gson.JsonObject?): com.google.gson.JsonObject =
        root?.getAsJsonObject("database")
            ?: throw IllegalArgumentException("備份檔格式錯誤：缺少 database")

    /**
     * 還原的 MCP 伺服器：
     *  - 一律 **停用**（`isEnabled = false`），使用者確認後再啟用；
     *  - stdio 的 command 必須通過 [McpCommandPolicy]；
     *  - HTTP 型只接受 http/https 且 host 非空的 URL。
     *
     * 不合法者直接丟棄（回傳清單裡不會出現）。
     */
    fun sanitizeMcpServers(restored: List<McpServer>): List<McpServer> {
        return restored.mapNotNull { server ->
            val valid = when (server.connectionType) {
                "stdio" -> McpCommandPolicy.isAllowed(server.command)
                else -> isHttpUrl(server.url)
            }
            if (!valid) null else server.copy(isEnabled = false)
        }
    }

    /** 只接受 http/https、host 非空、長度合理（實作在 [UrlPolicy]，此處保留轉呼叫方便測試）。 */
    fun isHttpUrl(raw: String?): Boolean = UrlPolicy.isHttpUrl(raw)

    /**
     * 還原的保質期項目：補齊 v8 新增欄位的預設值。
     *
     * 舊備份沒有 `category` / `warrantyMonths`，Gson 反序列化後會是 null/0；
     * `category` 是資料庫 NOT NULL 欄位，不補值會讓還原在 DAO insert 時失敗。
     */
    fun sanitizeExpiryItems(restored: List<ExpiryItem>): List<ExpiryItem> =
        restored.map { item ->
            item.copy(
                category = item.category?.trim()?.lowercase()?.ifBlank { "other" } ?: "other",
                warrantyMonths = item.warrantyMonths.coerceAtLeast(0)
            )
        }
}
