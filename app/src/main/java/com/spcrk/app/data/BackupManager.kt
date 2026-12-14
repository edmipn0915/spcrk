package com.spcrk.app.data

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.spcrk.app.security.BackupRestorePolicy
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 備份 / 還原管理器。
 *
 * 備份範圍 = 「程式內容以外所有用戶數據」：
 * - Room 資料庫（10 張表）
 * - 應用設定（app_settings SharedPreferences）
 * - 模型配置（model_config_prefs SharedPreferences）
 *
 * 產出單一 JSON 檔，透過 SAF（content:// Uri）讀寫，避免依賴具體檔案路徑。
 */
class BackupManager(private val context: Context, private val repository: Repository) {

    private val gson = Gson()

    private fun settingsPrefs() = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    private fun modelConfigPrefs() = context.getSharedPreferences("model_config_prefs", Context.MODE_PRIVATE)

    /**
     * 收集所有用戶數據為單一 JSON 字串。
     */
    suspend fun buildBackupJson(): String {
        val root = JsonObject()
        root.addProperty("version", 1)
        root.addProperty("createdAt", System.currentTimeMillis())

        val db = JsonObject()
        db.add("history", gson.toJsonTree(repository.snapshotHistory()))
        db.add("notes", gson.toJsonTree(repository.snapshotNotes()))
        db.add("messages", gson.toJsonTree(repository.snapshotMessages()))
        db.add("mcpServers", gson.toJsonTree(repository.snapshotMcpServers()))
        db.add("skills", gson.toJsonTree(repository.snapshotSkills()))
        db.add("scheduledTasks", gson.toJsonTree(repository.snapshotScheduledTasks()))
        db.add("usageRecords", gson.toJsonTree(repository.snapshotUsageRecords()))
        db.add("assistants", gson.toJsonTree(repository.snapshotAssistants()))
        db.add("knowledgeDocuments", gson.toJsonTree(repository.snapshotKnowledgeDocuments()))
        db.add("knowledgeCategories", gson.toJsonTree(repository.snapshotCategories()))
        db.add("expiryItems", gson.toJsonTree(repository.snapshotExpiryItems()))
        db.add("books", gson.toJsonTree(repository.snapshotBooks()))
        db.add("chapters", gson.toJsonTree(repository.snapshotChapters()))
        root.add("database", db)

        // 敏感值（密碼／API key）不進備份：Keystore 密文不可攜，明文備份更危險
        root.add("settings", prefsToJson(settingsPrefs().all.filterKeys { !BackupRestorePolicy.isSecretPrefKey(it) }))
        root.add("modelConfigs", prefsToJson(modelConfigPrefs().all.filterKeys { !BackupRestorePolicy.isSecretPrefKey(it) }))

        return root.toString()
    }

    /**
     * 從備份 JSON 還原。
     *
     * 安全性：**先解析、驗證完成，才清空既有資料**（舊版先 `wipeAllData()` 再 parse，
     * 畸形備份會造成不可逆資料遺失）；MCP 伺服器經 [BackupRestorePolicy] 過濾並一律停用；
     * 端點類設定不由備份還原。
     */
    suspend fun restoreFromJson(jsonString: String) {
        val root = gson.fromJson(jsonString, JsonObject::class.java)
            ?: throw IllegalArgumentException("備份檔格式錯誤")
        val db = BackupRestorePolicy.requireDatabase(root)

        // ── 1. 先全部解析；任何格式錯誤都必須發生在清空之前 ──
        val history = parseList(db, "history", DownloadHistory::class.java)
        val notes = parseList(db, "notes", Note::class.java)
        val messages = parseList(db, "messages", ChatMessage::class.java)
        val mcpServers = BackupRestorePolicy.sanitizeMcpServers(
            parseList(db, "mcpServers", McpServer::class.java)
        )
        val skills = parseList(db, "skills", Skill::class.java)
        val tasks = parseList(db, "scheduledTasks", ScheduledTask::class.java)
        val usageRecords = parseList(db, "usageRecords", UsageRecord::class.java)
        val assistants = parseList(db, "assistants", Assistant::class.java)
        val documents = parseList(db, "knowledgeDocuments", KnowledgeDocument::class.java)
        val categories = parseList(db, "knowledgeCategories", KnowledgeCategory::class.java)
        // 舊備份沒有這個鍵 → 空清單（向後相容）
        val expiryItems = BackupRestorePolicy.sanitizeExpiryItems(
            parseList(db, "expiryItems", ExpiryItem::class.java)
        )
        val books = parseList(db, "books", Book::class.java)
        val chapters = parseList(db, "chapters", Chapter::class.java)

        // ── 2. 解析成功才清空 ──
        // 備份不含敏感值（見 BackupRestorePolicy.isSecretPrefKey）；清空前先保留，
        // 還原後寫回，避免「還原備份＝密碼被清空」。
        val preservedSecrets = settingsPrefs().all
            .filterKeys { BackupRestorePolicy.isSecretPrefKey(it) }
            .filterValues { it is String }
        repository.wipeAllData()
        clearPrefs(settingsPrefs())
        clearPrefs(modelConfigPrefs())

        repository.restoreAll(
            history = history,
            notes = notes,
            messages = messages,
            mcpServers = mcpServers,
            skills = skills,
            tasks = tasks,
            usageRecords = usageRecords,
            assistants = assistants,
            documents = documents,
            categories = categories,
            expiryItems = expiryItems,
            books = books,
            chapters = chapters
        )

        // ── 3. 設定（端點類設定不會被覆寫，見 BackupRestorePolicy）──
        jsonToPrefs(root.getAsJsonObject("settings"), settingsPrefs())
        jsonToPrefs(root.getAsJsonObject("modelConfigs"), modelConfigPrefs())

        // 敏感值寫回（備份裡沒有它們）
        if (preservedSecrets.isNotEmpty()) {
            val editor = settingsPrefs().edit()
            preservedSecrets.forEach { (key, value) -> editor.putString(key, value as String) }
            editor.apply()
        }
    }

    /**
     * 產生備份檔名：spcrk_backup_yyyyMMdd_HHmmss.json
     */
    fun backupFileName(): String {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "spcrk_backup_$ts.json"
    }

    /**
     * 把備份 JSON 寫入 SAF Uri（寫入 / 覆蓋 targetUri）。回傳寫入的位元組數。
     */
    fun writeToUri(uri: Uri, content: String): Long {
        val bytes = content.toByteArray(Charsets.UTF_8)
        val resolver = context.contentResolver
        val out: OutputStream? = resolver.openOutputStream(uri, "wt")
            ?: resolver.openOutputStream(uri)
        out.use { stream ->
            stream?.write(bytes)
            stream?.flush()
        }
        return bytes.size.toLong()
    }

    /**
     * 從 SAF Uri 讀取整個備份 JSON 字串。
     */
    fun readFromUri(uri: Uri): String {
        val resolver = context.contentResolver
        val input = resolver.openInputStream(uri) ?: throw IllegalArgumentException("無法開啟備份檔")
        return input.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /** 寫入二進位內容（加密備份 `SPBK` 用）。 */
    fun writeBytesToUri(uri: Uri, bytes: ByteArray): Long {
        val resolver = context.contentResolver
        val out: OutputStream? = resolver.openOutputStream(uri, "wt")
            ?: resolver.openOutputStream(uri)
        out.use { stream ->
            stream?.write(bytes)
            stream?.flush()
        }
        return bytes.size.toLong()
    }

    /** 讀取整個備份檔（可能是明文 JSON，也可能是加密 `SPBK`）。 */
    fun readBytesFromUri(uri: Uri): ByteArray {
        val resolver = context.contentResolver
        val input = resolver.openInputStream(uri) ?: throw IllegalArgumentException("無法開啟備份檔")
        return input.use { it.readBytes() }
    }

    /** 加密備份檔名（`.spbk`），與明文 `.json` 區分。 */
    fun encryptedBackupFileName(): String = backupFileName().removeSuffix(".json") + ".spbk"

    // ---- helpers ----

    private fun <T> parseList(db: JsonObject, key: String, clazz: Class<T>): List<T> {
        val arr: JsonArray? = if (db.has(key)) db.getAsJsonArray(key) else null
        if (arr == null) return emptyList()
        val out = ArrayList<T>(arr.size())
        arr.forEach { el -> out.add(gson.fromJson(el, clazz)) }
        return out
    }

    private fun prefsToJson(all: Map<String, *>): JsonObject {
        val obj = JsonObject()
        all.forEach { (k, v) ->
            when (v) {
                is String -> obj.addProperty(k, v)
                is Boolean -> obj.addProperty(k, v)
                is Number -> obj.addProperty(k, v)
                else -> obj.addProperty(k, v?.toString())
            }
        }
        return obj
    }

    private fun jsonToPrefs(obj: JsonObject?, prefs: android.content.SharedPreferences) {
        if (obj == null) return
        val editor = prefs.edit()
        obj.entrySet().forEach { (k, el) ->
            // 端點類設定不由備份覆寫（避免把流量導向攻擊者端點）
            if (!BackupRestorePolicy.prefsAllowedForRestore(k)) return@forEach
            val value = el
            when {
                value.isJsonPrimitive && value.asJsonPrimitive.isBoolean -> editor.putBoolean(k, value.asBoolean)
                value.isJsonPrimitive && value.asJsonPrimitive.isNumber -> {
                    val n = value.asNumber
                    // 依原值型別區分 int / long / float / double（prefs 主要用 int / float）
                    val str = n.toString()
                    when {
                        str.contains(".") -> editor.putFloat(k, n.toFloat())
                        else -> {
                            val l = n.toLong()
                            if (l in Int.MIN_VALUE..Int.MAX_VALUE) editor.putInt(k, l.toInt())
                            else editor.putLong(k, l)
                        }
                    }
                }
                value.isJsonPrimitive -> editor.putString(k, value.asString)
                else -> editor.putString(k, value.toString())
            }
        }
        editor.apply()
    }

    private fun clearPrefs(prefs: android.content.SharedPreferences) {
        prefs.edit().clear().commit()
    }
}
