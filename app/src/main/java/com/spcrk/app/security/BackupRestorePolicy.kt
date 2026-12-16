package com.spcrk.app.security

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.spcrk.app.data.ExpiryItem
import com.spcrk.app.data.McpServer
import java.time.LocalDate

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
     * 端點類設定不只要「不由備份覆寫」，還原時也不應被清空（保留使用者目前的設定）。
     */
    fun isEndpointPrefKey(key: String): Boolean = key in DENIED_PREF_KEYS

    // ───────────────────────── 還原前的結構驗證 ─────────────────────────

    /** 保質期到期日的合理範圍（epoch day，含端點）；超出者視為畸形資料。 */
    private val MIN_EXPIRY_EPOCH_DAY: Long = LocalDate.of(1900, 1, 1).toEpochDay()
    private val MAX_EXPIRY_EPOCH_DAY: Long = LocalDate.of(2200, 1, 1).toEpochDay()

    /**
     * 單一資料表的驗證規則。
     *
     * - [requiredFields]：Gson 反序列化後會是 Kotlin 非空欄位的欄位，JSON 必須存在且不是 null
     *   （否則 Gson 會用 Unsafe 繞過建構子，留下 null 給後續 Room insert 或 Kotlin 使用時爆炸）；
     * - [optionalNonNullFields]：非空欄位但舊版備份可能沒有（例如 v8 才加的
     *   `ExpiryItem.category` / `warrantyMonths`），缺鍵允許、但顯式 null 仍拒絕；
     * - [nonBlankFields]：不可為空白的必要字串（只列出識別性欄位；描述、內容等允許留空）。
     *
     * 可為 null 的欄位（`photoPath`、`coverPath`、`categoryId`、`embeddingModel`、
     * `purchaseEpochDay`）不在 requiredFields 內。
     */
    private data class EntitySchema(
        val requiredFields: Set<String>,
        val optionalNonNullFields: Set<String> = emptySet(),
        val nonBlankFields: Set<String> = emptySet()
    )

    private val SCHEMAS: Map<String, EntitySchema> = mapOf(
        "history" to EntitySchema(
            requiredFields = setOf(
                "id", "title", "platform", "filePath", "fileSize", "downloadTime", "videoUrl"
            )
        ),
        "notes" to EntitySchema(
            requiredFields = setOf("id", "title", "content", "createdAt", "updatedAt"),
            nonBlankFields = setOf("title")
        ),
        "messages" to EntitySchema(
            requiredFields = setOf("id", "role", "content", "model", "timestamp", "conversationId")
        ),
        "mcpServers" to EntitySchema(
            requiredFields = setOf(
                "id", "name", "connectionType", "command", "args", "url", "headers",
                "isEnabled", "source", "createdAt"
            ),
            nonBlankFields = setOf("name")
        ),
        "skills" to EntitySchema(
            requiredFields = setOf(
                "id", "name", "description", "trigger", "config", "isEnabled", "installedAt"
            )
        ),
        "scheduledTasks" to EntitySchema(
            requiredFields = setOf(
                "id", "name", "cronExpression", "action", "actionParams",
                "isEnabled", "lastRun", "nextRun", "createdAt"
            ),
            nonBlankFields = setOf("name")
        ),
        "usageRecords" to EntitySchema(
            requiredFields = setOf(
                "id", "model", "provider", "promptTokens", "completionTokens",
                "totalTokens", "cost", "timestamp"
            )
        ),
        "assistants" to EntitySchema(
            requiredFields = setOf(
                "id", "name", "description", "systemPrompt", "category", "icon", "isActive", "createdAt"
            ),
            nonBlankFields = setOf("name")
        ),
        "knowledgeDocuments" to EntitySchema(
            requiredFields = setOf(
                "id", "title", "content", "filePath", "fileType", "chunkCount", "createdAt"
            )
        ),
        "knowledgeCategories" to EntitySchema(
            requiredFields = setOf("id", "name", "type", "createdAt"),
            nonBlankFields = setOf("name")
        ),
        "expiryItems" to EntitySchema(
            // v6 欄位必填；v8 新增的 category / warrantyMonths 舊備份可能沒有
            // （由 [sanitizeExpiryItems] 補預設值），但若有就不能是 null。
            requiredFields = setOf(
                "id", "name", "expiryEpochDay", "remindDaysBefore", "quantity",
                "note", "source", "ocrRaw", "createdAt", "updatedAt"
            ),
            optionalNonNullFields = setOf("category", "warrantyMonths")
        ),
        "books" to EntitySchema(
            requiredFields = setOf("id", "title", "author", "description", "createdAt", "updatedAt"),
            nonBlankFields = setOf("title")
        ),
        "chapters" to EntitySchema(
            requiredFields = setOf(
                "id", "bookId", "orderIndex", "title", "content", "charCount", "createdAt", "updatedAt"
            )
        )
    )

    /** 備份 `database` 節點內可辨識的資料表鍵名（與 `BackupManager.buildBackupJson` 寫出的一致）。 */
    val DATABASE_KEYS: Set<String> = SCHEMAS.keys

    /**
     * 每份完整備份都應包含的核心資料表（`expiryItems` / `books` / `chapters` 是 P1/P3 才加入，
     * 舊備份可以缺少）。缺少核心表代表備份不完整（被截斷或手動構造），拒絕還原，
     * 避免只還原 partial 備份而把其他資料表清空。
     */
    val REQUIRED_DATABASE_KEYS: Set<String> = SCHEMAS.keys - setOf("expiryItems", "books", "chapters")

    /**
     * 取出備份的 `database` 節點；缺少或不是物件就丟 [IllegalArgumentException]。
     *
     * 這個檢查必須在 `wipeAllData()` **之前**呼叫，否則畸形備份會先清空使用者資料
     * 才發現格式錯誤（舊版缺陷）。
     */
    fun requireDatabase(root: JsonObject?): JsonObject {
        val element = root?.get("database")
            ?: throw IllegalArgumentException("備份檔格式錯誤：缺少 database")
        if (!element.isJsonObject) {
            throw IllegalArgumentException("備份檔格式錯誤：database 必須是 JSON 物件")
        }
        return element.asJsonObject
    }

    /**
     * 還原前對整份備份（Gson 解析後的 JSON 樹）做完整性驗證；不合法一律丟
     * [IllegalArgumentException]（訊息為中文），呼叫端必須在清空任何資料前呼叫。
     *
     * 拒絕：
     *  - `database` 缺少或沒有任何可辨識的資料表鍵（例如 `{"database":{}}`）；
     *  - 可辨識的資料表不是陣列、元素不是物件、必填欄位缺少或為 null；
     *  - 同一資料表內 id 重複；
     *  - 必要字串為空白（Note.title、Book.title、Assistant.name、ScheduledTask.name、
     *    McpServer.name）；
     *  - `expiryEpochDay` 超出 1900-01-01..2200-01-01；
     *  - 章節的 `bookId` 指向不存在的書。
     *
     * 允許：舊備份缺少 `expiryItems` 等後來才加入的鍵、`expiryItems` 缺少 v8 才有的
     * `category` / `warrantyMonths`、可為 null 的欄位為 null、描述/內容等欄位留空、
     * 不認得的額外鍵（前瞻相容）。
     */
    fun validateBackup(root: JsonObject?) {
        validateDatabase(requireDatabase(root))
    }

    /** 對 `database` 節點本身做驗證（見 [validateBackup]）。 */
    fun validateDatabase(db: JsonObject) {
        val presentKeys = db.entrySet().filter { (key, _) -> key in SCHEMAS }
        if (presentKeys.isEmpty()) {
            throw IllegalArgumentException("備份檔格式錯誤：database 中沒有任何可辨識的資料表")
        }
        val missingRequired = REQUIRED_DATABASE_KEYS - presentKeys.map { it.key }.toSet()
        if (missingRequired.isNotEmpty()) {
            throw IllegalArgumentException(
                "備份檔格式錯誤：database 缺少必要資料表（${missingRequired.sorted().joinToString("、")}）"
            )
        }

        val idsByTable = HashMap<String, Set<Long>>()
        presentKeys.forEach { (key, element) ->
            if (!element.isJsonArray) {
                throw IllegalArgumentException("備份檔格式錯誤：database.$key 必須是陣列")
            }
            val schema = SCHEMAS.getValue(key)
            val seenIds = HashSet<Long>()
            element.asJsonArray.forEachIndexed { index, item ->
                val path = "database.$key[$index]"
                if (!item.isJsonObject) {
                    throw IllegalArgumentException("備份檔格式錯誤：$path 必須是物件")
                }
                val obj = item.asJsonObject

                schema.requiredFields.forEach { field ->
                    val value = obj.get(field)
                    if (value == null || value.isJsonNull || !value.isJsonPrimitive) {
                        throw IllegalArgumentException(
                            "備份檔格式錯誤：$path.$field 缺少或為 null"
                        )
                    }
                }
                schema.optionalNonNullFields.forEach { field ->
                    val value = obj.get(field)
                    if (value != null && (value.isJsonNull || !value.isJsonPrimitive)) {
                        throw IllegalArgumentException(
                            "備份檔格式錯誤：$path.$field 不可為 null"
                        )
                    }
                }
                schema.nonBlankFields.forEach { field ->
                    val value = obj.get(field) as JsonPrimitive
                    if (value.asString.isBlank()) {
                        throw IllegalArgumentException(
                            "備份檔格式錯誤：$path.$field 不可為空白"
                        )
                    }
                }

                val id = requireLong(obj.get("id"), "$path.id")
                if (!seenIds.add(id)) {
                    throw IllegalArgumentException(
                        "備份檔格式錯誤：database.$key 內 id 重複（$id）"
                    )
                }

                if (key == "expiryItems") {
                    val epochDay = requireLong(obj.get("expiryEpochDay"), "$path.expiryEpochDay")
                    if (epochDay < MIN_EXPIRY_EPOCH_DAY || epochDay > MAX_EXPIRY_EPOCH_DAY) {
                        throw IllegalArgumentException(
                            "備份檔格式錯誤：$path.expiryEpochDay 超出合理範圍（1900-01-01..2200-01-01）"
                        )
                    }
                }
            }
            idsByTable[key] = seenIds
        }

        // 章節外鍵：bookId 必須指向同一份備份中的書，否則還原時會撞 FK 失敗。
        if (idsByTable.containsKey("chapters")) {
            val bookIds = idsByTable["books"] ?: emptySet()
            db.getAsJsonArray("chapters").forEachIndexed { index, item ->
                val path = "database.chapters[$index]"
                val bookId = requireLong(item.asJsonObject.get("bookId"), "$path.bookId")
                if (bookId !in bookIds) {
                    throw IllegalArgumentException(
                        "備份檔格式錯誤：$path.bookId 指向不存在的書（$bookId）"
                    )
                }
            }
        }
    }

    private fun requireLong(element: JsonElement?, path: String): Long {
        val primitive = element as? JsonPrimitive
            ?: throw IllegalArgumentException("備份檔格式錯誤：$path 必須是整數")
        // Gson 可把數字字串讀成數值，這裡同樣接受可解析的字串；其餘一律拒絕。
        return primitive.asString.toLongOrNull()
            ?: throw IllegalArgumentException("備份檔格式錯誤：$path 必須是整數")
    }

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
