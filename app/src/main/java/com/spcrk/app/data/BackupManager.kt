package com.spcrk.app.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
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
     * 安全性：**先驗證、解析完成，才清空既有資料**（舊版先 `wipeAllData()` 再 parse，
     * 畸形備份會造成不可逆資料遺失）；MCP 伺服器經 [BackupRestorePolicy] 過濾並一律停用；
     * 端點類設定不由備份還原。
     *
     * 清空＋重建在同一個 Room transaction 內完成：任何一步失敗都會 rollback，
     * 不會留下「清空到一半」的資料庫；SharedPreferences 只在 DB 成功後才改寫。
     * 兩個 prefs 的加密敏感值（WebDAV 密碼、搜尋 API key、各模型 apiKey）不進備份，
     * 清空前先各自保留、還原後寫回原 prefs。
     */
    suspend fun restoreFromJson(jsonString: String) {
        val parsed: JsonObject? = try {
            gson.fromJson(jsonString, JsonObject::class.java)
        } catch (e: JsonParseException) {
            throw IllegalArgumentException("備份檔格式錯誤：無法解析 JSON", e)
        }
        val root = parsed ?: throw IllegalArgumentException("備份檔格式錯誤")
        val database = BackupRestorePolicy.requireDatabase(root)

        // ── 1. 先驗證整份 JSON（結構、必填欄位、重複 id、日期範圍…）；
        //       任何格式錯誤都必須發生在清空之前。 ──
        BackupRestorePolicy.validateBackup(root)
        // prefs 節點也在清空前確認型別，避免 DB 已還原後才因設定格式錯誤而失敗。
        val settingsJson = prefsObjectOrNull(root, "settings")
        val modelConfigsJson = prefsObjectOrNull(root, "modelConfigs")

        // ── 2. 全部解析；解析錯誤同樣在清空之前 ──
        val history = parseList(database, "history", DownloadHistory::class.java)
        val notes = parseList(database, "notes", Note::class.java)
        val messages = parseList(database, "messages", ChatMessage::class.java)
        val mcpServers = BackupRestorePolicy.sanitizeMcpServers(
            parseList(database, "mcpServers", McpServer::class.java)
        )
        val skills = parseList(database, "skills", Skill::class.java)
        val tasks = parseList(database, "scheduledTasks", ScheduledTask::class.java)
        val usageRecords = parseList(database, "usageRecords", UsageRecord::class.java)
        val assistants = parseList(database, "assistants", Assistant::class.java)
        val documents = parseList(database, "knowledgeDocuments", KnowledgeDocument::class.java)
        val categories = parseList(database, "knowledgeCategories", KnowledgeCategory::class.java)
        // 舊備份沒有這個鍵 → 空清單（向後相容）
        val expiryItems = BackupRestorePolicy.sanitizeExpiryItems(
            parseList(database, "expiryItems", ExpiryItem::class.java)
        )
        val books = parseList(database, "books", Book::class.java)
        val chapters = parseList(database, "chapters", Chapter::class.java)

        // 備份不含敏感值（見 BackupRestorePolicy.isSecretPrefKey）；清空前先各自保留，
        // 還原後寫回各自的 prefs，避免「還原備份＝密碼／模型 API key 被清空」。
        val preservedSettingsSecrets = secretValues(settingsPrefs())
        val preservedModelSecrets = secretValues(modelConfigPrefs())
        // 端點類設定（webdav_url / hf_endpoint / search_base_url / ollama_url）不由備份覆寫，
        // 但清空 prefs 時也不應被刪掉 → 先保存目前值，還原後寫回。
        val preservedSettingsEndpoints = endpointValues(settingsPrefs())
        val preservedModelEndpoints = endpointValues(modelConfigPrefs())

        // ── 3. 清空＋重建：同一個 Room transaction，失敗整批 rollback ──
        // Repository 內部使用 AppDatabase.getInstance(context)，與這裡是同一個 singleton。
        val roomDb = AppDatabase.getInstance(context)
        roomDb.withTransaction {
            repository.wipeAllData()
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
        }

        // ── 4. DB 成功後才改寫設定（端點類設定不會被覆寫，見 BackupRestorePolicy）──
        clearPrefs(settingsPrefs())
        clearPrefs(modelConfigPrefs())
        jsonToPrefs(settingsJson, settingsPrefs())
        jsonToPrefs(modelConfigsJson, modelConfigPrefs())

        // 敏感值寫回各自原本的 prefs（備份裡沒有它們）
        restoreSecrets(settingsPrefs(), preservedSettingsSecrets)
        restoreSecrets(modelConfigPrefs(), preservedModelSecrets)
        // 端點類設定寫回（不被備份覆寫，也不因清空而遺失）
        restoreSecrets(settingsPrefs(), preservedSettingsEndpoints)
        restoreSecrets(modelConfigPrefs(), preservedModelEndpoints)

        // 還原後重設「舊版多筆筆記已合併」旗標，讓還原的多筆記備份在下次開啟筆記本時合併。
        context.getSharedPreferences("notebook_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("legacy_notes_merged", false)
            .apply()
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

    /** 取備份的 prefs 節點；缺鍵或 null → null；存在但不是物件 → 清空前就丟錯。 */
    private fun prefsObjectOrNull(root: JsonObject, key: String): JsonObject? {
        val element = root.get(key) ?: return null
        if (element.isJsonNull) return null
        if (!element.isJsonObject) {
            throw IllegalArgumentException("備份檔格式錯誤：$key 必須是 JSON 物件")
        }
        return element.asJsonObject
    }

    /** 取出 prefs 內的敏感值（備份不會包含它們，還原時要保留）。 */
    private fun secretValues(prefs: SharedPreferences): Map<String, String> =
        prefs.all.entries
            .filter { (key, value) -> BackupRestorePolicy.isSecretPrefKey(key) && value is String }
            .associate { (key, value) -> key to (value as String) }

    /** 取出 prefs 內的端點類設定（備份不還原、清空時保留）。 */
    private fun endpointValues(prefs: SharedPreferences): Map<String, String> =
        prefs.all.entries
            .filter { (key, value) -> BackupRestorePolicy.isEndpointPrefKey(key) && value is String }
            .associate { (key, value) -> key to (value as String) }

    private fun restoreSecrets(prefs: SharedPreferences, secrets: Map<String, String>) {
        if (secrets.isEmpty()) return
        val editor = prefs.edit()
        secrets.forEach { (key, value) -> editor.putString(key, value) }
        editor.apply()
    }

    private fun <T> parseList(db: JsonObject, key: String, clazz: Class<T>): List<T> {
        val arr: JsonArray? = if (db.has(key)) db.getAsJsonArray(key) else null
        if (arr == null) return emptyList()
        val out = ArrayList<T>(arr.size())
        try {
            arr.forEach { el -> out.add(gson.fromJson(el, clazz)) }
        } catch (e: RuntimeException) {
            // 型別不符等解析錯誤：同樣要在清空之前以中文 IllegalArgumentException 回報
            throw IllegalArgumentException("備份檔格式錯誤：database.$key 的欄位型別不正確", e)
        }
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
