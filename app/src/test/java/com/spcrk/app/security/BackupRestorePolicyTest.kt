package com.spcrk.app.security

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.spcrk.app.data.Assistant
import com.spcrk.app.data.Book
import com.spcrk.app.data.Chapter
import com.spcrk.app.data.ChatMessage
import com.spcrk.app.data.DownloadHistory
import com.spcrk.app.data.ExpiryItem
import com.spcrk.app.data.KnowledgeCategory
import com.spcrk.app.data.KnowledgeDocument
import com.spcrk.app.data.McpServer
import com.spcrk.app.data.Note
import com.spcrk.app.data.ScheduledTask
import com.spcrk.app.data.Skill
import com.spcrk.app.data.UsageRecord
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 對應審計發現 F-02：備份還原造成資料遺失與第二條指令執行路徑。
 * 這些是「先驗證後清空」「還原的 MCP 一律停用」「端點類設定不還原」的契約。
 */
class BackupRestorePolicyTest {

    private fun server(
        id: Long,
        type: String,
        command: String = "",
        url: String = ""
    ) = McpServer(
        id = id,
        name = "s$id",
        connectionType = type,
        command = command,
        url = url,
        createdAt = 0L
    )

    @Test
    fun `endpoint keys are never restored from a backup`() {
        listOf("hf_endpoint", "search_base_url", "ollama_url", "webdav_url").forEach {
            assertFalse("must not restore $it", BackupRestorePolicy.prefsAllowedForRestore(it))
        }
    }

    @Test
    fun `ordinary keys are restorable`() {
        listOf("theme_mode", "language", "font_size", "notification_enabled").forEach {
            assertTrue("should restore $it", BackupRestorePolicy.prefsAllowedForRestore(it))
        }
        assertFalse(BackupRestorePolicy.prefsAllowedForRestore(""))
    }

    @Test
    fun `backup without a database node fails before any wipe`() {
        val root = JsonParser.parseString("""{"version":1,"createdAt":1}""").asJsonObject
        try {
            BackupRestorePolicy.requireDatabase(root)
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("database"))
        }
    }

    @Test
    fun `backup with a database node is accepted`() {
        val root = JsonParser.parseString("""{"version":1,"database":{}}""").asJsonObject
        assertEquals(0, BackupRestorePolicy.requireDatabase(root).size())
    }

    @Test
    fun `restored mcp servers are filtered and always disabled`() {
        val restored = listOf(
            server(1, "stdio", command = "npx; rm -rf /"),
            server(2, "stdio", command = "npx"),
            server(3, "sse", url = "https://example.com/sse"),
            server(4, "sse", url = "file:///data/local/tmp/x"),
            server(5, "streamablehttp", url = "javascript:alert(1)")
        )
        val sanitized = BackupRestorePolicy.sanitizeMcpServers(restored)

        assertEquals(listOf(2L, 3L), sanitized.map { it.id })
        assertTrue("restored servers must start disabled", sanitized.none { it.isEnabled })
    }

    @Test
    fun `url policy accepts only http and https with a plausible host`() {
        assertTrue(UrlPolicy.isHttpUrl("https://example.com/sse"))
        assertTrue(UrlPolicy.isHttpUrl("http://10.0.2.2:8787/mcp"))
        assertTrue(UrlPolicy.isHttpUrl("https://[::1]:8787/mcp"))

        assertFalse(UrlPolicy.isHttpUrl("file:///etc/passwd"))
        assertFalse(UrlPolicy.isHttpUrl("javascript:alert(1)"))
        assertFalse(UrlPolicy.isHttpUrl("https://"))
        assertFalse(UrlPolicy.isHttpUrl("https://.com/x"))
        assertFalse(UrlPolicy.isHttpUrl(""))
        assertFalse(UrlPolicy.isHttpUrl("https://example.com/" + "a".repeat(2048)))
    }

    // ───────── 還原前驗證（validateBackup / validateDatabase） ─────────

    private val gson = Gson()

    private fun withRequiredTables(db: JsonObject): JsonObject {
        BackupRestorePolicy.REQUIRED_DATABASE_KEYS.forEach { key ->
            if (!db.has(key)) db.add(key, com.google.gson.JsonArray())
        }
        return db
    }

    private fun jsonRoot(database: JsonObject): JsonObject =
        JsonObject().apply {
            addProperty("version", 1)
            add("database", withRequiredTables(database))
        }

    private fun rootOfWithRequired(json: String): JsonObject {
        val root = rootOf(json)
        withRequiredTables(root.getAsJsonObject("database"))
        return root
    }

    private fun databaseObject(vararg entries: Pair<String, Any?>): JsonObject {
        val db = JsonObject()
        entries.forEach { (key, value) -> db.add(key, gson.toJsonTree(value)) }
        return db
    }

    private fun rootOf(json: String): JsonObject = JsonParser.parseString(json).asJsonObject

    private fun assertRejected(root: JsonObject, vararg messageParts: String) {
        try {
            BackupRestorePolicy.validateBackup(root)
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            messageParts.forEach { part ->
                assertTrue(
                    "message '${expected.message}' should contain '$part'",
                    expected.message.orEmpty().contains(part)
                )
            }
        }
    }

    private fun validNote(id: Long = 1) =
        Note(id = id, title = "標題", content = "內容", createdAt = 1, updatedAt = 2)

    @Test
    fun `database node must be an object`() {
        listOf(
            """{"version":1}""",
            """{"version":1,"database":null}""",
            """{"version":1,"database":[]}""",
            """{"version":1,"database":"x"}"""
        ).forEach { json ->
            try {
                BackupRestorePolicy.validateBackup(rootOf(json))
                throw AssertionError("expected rejection for $json")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("database"))
            }
        }
    }

    @Test
    fun `database without any recognized data key is rejected`() {
        assertRejected(rootOf("""{"version":1,"database":{}}"""), "database")
        assertRejected(
            rootOf("""{"version":1,"database":{"settings":[],"unknown":{}}}"""),
            "database"
        )
    }

    @Test
    fun `recognized but malformed tables are rejected`() {
        assertRejected(rootOfWithRequired("""{"database":{"notes":{}}}"""), "notes", "陣列")
        assertRejected(rootOfWithRequired("""{"database":{"notes":null}}"""), "notes", "陣列")
        assertRejected(rootOfWithRequired("""{"database":{"notes":[null]}}"""), "notes", "物件")
        assertRejected(rootOfWithRequired("""{"database":{"notes":["x"]}}"""), "notes", "物件")
    }

    @Test
    fun `a recognized table with optional unknown keys is accepted`() {
        val db = databaseObject(
            "notes" to listOf(validNote()),
            "unknownFutureTable" to listOf(mapOf("x" to 1))
        )
        BackupRestorePolicy.validateBackup(jsonRoot(db))
        // 只含部分資料表（例如被截斷的備份）會清空其他表，必須拒絕
        assertRejected(rootOf("""{"database":{"notes":[]}}"""), "缺少必要資料表")
    }

    @Test
    fun `duplicate ids within one table are rejected but different tables may share ids`() {
        val duplicate = databaseObject("notes" to listOf(validNote(1), validNote(1)))
        assertRejected(jsonRoot(duplicate), "notes", "重複", "1")

        assertRejected(
            rootOfWithRequired(
                """{"database":{"books":[
                    {"id":5,"title":"A","author":"","description":"","createdAt":1,"updatedAt":2},
                    {"id":5,"title":"B","author":"","description":"","createdAt":1,"updatedAt":2}
                ]}}"""
            ),
            "books", "重複"
        )

        val distinct = databaseObject(
            "notes" to listOf(validNote(1)),
            "books" to listOf(Book(id = 1, title = "書"))
        )
        BackupRestorePolicy.validateBackup(jsonRoot(distinct))
    }

    @Test
    fun `blank required titles and names are rejected`() {
        val cases: List<Pair<String, Any>> = listOf(
            "notes" to Note(title = "  ", content = "c", createdAt = 1, updatedAt = 2),
            "books" to Book(title = " ", author = "", createdAt = 1, updatedAt = 2),
            "assistants" to Assistant(name = "\t"),
            "scheduledTasks" to ScheduledTask(name = " ", cronExpression = "* * * * *", action = "a"),
            "mcpServers" to McpServer(name = "", connectionType = "sse", url = "https://example.com/sse")
        )
        cases.forEach { (table, entity) ->
            assertRejected(jsonRoot(databaseObject(table to listOf(entity))), table)
        }
    }

    @Test
    fun `blank content and optional descriptions stay allowed`() {
        val db = databaseObject(
            "notes" to listOf(Note(title = "t", content = "", createdAt = 1, updatedAt = 2)),
            "assistants" to listOf(Assistant(name = "a", description = "", systemPrompt = "")),
            "books" to listOf(Book(id = 1, title = "b", author = "", description = "")),
            "chapters" to listOf(Chapter(bookId = 1, title = "", content = "")),
            "skills" to listOf(Skill(name = "s", trigger = "t", description = "", config = "")),
            "scheduledTasks" to listOf(ScheduledTask(name = "x", cronExpression = "* * * * *", action = "a", actionParams = "")),
            "mcpServers" to listOf(
                McpServer(
                    name = "m",
                    connectionType = "sse",
                    command = "",
                    args = "",
                    url = "https://example.com/sse",
                    headers = ""
                )
            )
        )
        BackupRestorePolicy.validateBackup(jsonRoot(db))
    }

    @Test
    fun `expiry epoch day must stay within 1900 to 2200`() {
        val minDay = LocalDate.of(1900, 1, 1).toEpochDay()
        val maxDay = LocalDate.of(2200, 1, 1).toEpochDay()

        // 邊界值（含端點）合法
        val bounds = databaseObject(
            "expiryItems" to listOf(
                ExpiryItem(id = 1, name = "舊", expiryEpochDay = minDay),
                ExpiryItem(id = 2, name = "新", expiryEpochDay = maxDay)
            )
        )
        BackupRestorePolicy.validateBackup(jsonRoot(bounds))

        listOf(minDay - 1, maxDay + 1, Long.MAX_VALUE, Long.MIN_VALUE).forEach { day ->
            val db = databaseObject(
                "expiryItems" to listOf(ExpiryItem(id = 1, name = "壞", expiryEpochDay = day))
            )
            assertRejected(jsonRoot(db), "expiryEpochDay")
        }
    }

    @Test
    fun `expiry epoch day must be an integer`() {
        assertRejected(
            rootOfWithRequired(
                """{"database":{"expiryItems":[{"id":1,"name":"n","expiryEpochDay":"not-a-day",
                "remindDaysBefore":30,"quantity":"","note":"","source":"manual","ocrRaw":"",
                "createdAt":1,"updatedAt":2}]}}"""
            ),
            "expiryEpochDay"
        )
    }

    @Test
    fun `legacy expiry items without v8 fields are accepted and sanitized`() {
        val legacy = rootOfWithRequired(
            """{"database":{"expiryItems":[{
                "id":1,"name":"舊冰箱","expiryEpochDay":20000,"remindDaysBefore":30,
                "quantity":"","note":"","photoPath":null,"source":"manual","ocrRaw":"",
                "createdAt":1,"updatedAt":2
            }]}}"""
        )
        BackupRestorePolicy.validateBackup(legacy)

        val parsed = gson.fromJson(
            legacy.getAsJsonObject("database").getAsJsonArray("expiryItems"),
            Array<ExpiryItem>::class.java
        ).toList()
        val sanitized = BackupRestorePolicy.sanitizeExpiryItems(parsed)
        assertEquals("other", sanitized.single().category)
        assertEquals(0, sanitized.single().warrantyMonths)
    }

    @Test
    fun `null in non-null fields is rejected`() {
        assertRejected(
            rootOfWithRequired(
                """{"database":{"notes":[{"id":1,"title":null,"content":"x","createdAt":1,"updatedAt":2}]}}"""
            ),
            "notes", "title"
        )
        // 缺少非空欄位（Gson 會留 null）也拒絕
        assertRejected(
            rootOfWithRequired("""{"database":{"notes":[{"id":1,"title":"t","content":"x","createdAt":1}]}}"""),
            "notes", "updatedAt"
        )
        // v8 才有的 expiry 欄位：缺鍵允許，但顯式 null 拒絕
        assertRejected(
            rootOfWithRequired(
                """{"database":{"expiryItems":[{
                    "id":1,"name":"n","expiryEpochDay":20000,"remindDaysBefore":30,
                    "quantity":"","note":"","source":"manual","ocrRaw":"","createdAt":1,"updatedAt":2,
                    "category":null
                }]}}"""
            ),
            "expiryItems", "category"
        )
    }

    @Test
    fun `nullable fields may be null or absent`() {
        val db = rootOfWithRequired(
            """{"database":{
                "expiryItems":[{
                    "id":1,"name":"n","expiryEpochDay":20000,"remindDaysBefore":30,
                    "quantity":"","note":"","photoPath":null,"source":"manual","ocrRaw":"",
                    "purchaseEpochDay":null,"createdAt":1,"updatedAt":2
                }],
                "books":[{"id":1,"title":"b","author":"","description":"","coverPath":null,"createdAt":1,"updatedAt":2}],
                "knowledgeDocuments":[{"id":1,"title":"t","content":"c","filePath":"","fileType":"","chunkCount":0,"categoryId":null,"createdAt":1}],
                "knowledgeCategories":[{"id":1,"name":"c","type":"rag","embeddingModel":null,"createdAt":1}]
            }}"""
        )
        BackupRestorePolicy.validateBackup(db)
    }

    @Test
    fun `chapters must reference a book in the same backup`() {
        val valid = databaseObject(
            "books" to listOf(Book(id = 3, title = "書")),
            "chapters" to listOf(Chapter(bookId = 3, title = "章"))
        )
        BackupRestorePolicy.validateBackup(jsonRoot(valid))

        val dangling = databaseObject(
            "books" to listOf(Book(id = 3, title = "書")),
            "chapters" to listOf(Chapter(bookId = 4, title = "章"))
        )
        assertRejected(jsonRoot(dangling), "chapters", "bookId")

        val noBooks = databaseObject(
            "chapters" to listOf(Chapter(bookId = 1, title = "章"))
        )
        assertRejected(jsonRoot(noBooks), "chapters", "bookId")
    }

    @Test
    fun `full backup produced from all entity snapshots is accepted`() {
        val db = databaseObject(
            "history" to listOf(
                DownloadHistory(
                    id = 1, title = "影片", platform = "youtube", filePath = "/f.mp4",
                    fileSize = 1, downloadTime = 2, videoUrl = "https://example.com/v"
                )
            ),
            "notes" to listOf(validNote()),
            "messages" to listOf(ChatMessage(id = 1, role = "user", content = "hi", timestamp = 2)),
            "mcpServers" to listOf(
                McpServer(id = 1, name = "m", connectionType = "sse", url = "https://example.com/sse")
            ),
            "skills" to listOf(Skill(id = 1, name = "s", trigger = "t")),
            "scheduledTasks" to listOf(
                ScheduledTask(id = 1, name = "t", cronExpression = "* * * * *", action = "a")
            ),
            "usageRecords" to listOf(UsageRecord(id = 1, model = "m", provider = "p")),
            "assistants" to listOf(Assistant(id = 1, name = "a")),
            "knowledgeDocuments" to listOf(KnowledgeDocument(id = 1, title = "t", content = "c")),
            "knowledgeCategories" to listOf(KnowledgeCategory(id = 1, name = "c")),
            "expiryItems" to listOf(ExpiryItem(id = 1, name = "e", expiryEpochDay = 20_000)),
            "books" to listOf(Book(id = 1, title = "b")),
            "chapters" to listOf(Chapter(id = 1, bookId = 1, title = "c"))
        )
        BackupRestorePolicy.validateBackup(jsonRoot(db))
    }

    @Test
    fun `restored expiry items get v8 defaults`() {
        val restored = listOf(
            com.spcrk.app.data.ExpiryItem(
                name = "冰箱",
                expiryEpochDay = 20_000,
                category = " ",
                warrantyMonths = -3
            ),
            com.spcrk.app.data.ExpiryItem(
                name = "冷氣",
                expiryEpochDay = 20_100,
                category = "AC",
                warrantyMonths = 24
            )
        )
        val sanitized = BackupRestorePolicy.sanitizeExpiryItems(restored)
        assertEquals("other", sanitized[0].category)
        assertEquals(0, sanitized[0].warrantyMonths)
        assertEquals("ac", sanitized[1].category)
        assertEquals(24, sanitized[1].warrantyMonths)
    }

    @Test
    fun `blank knowledge category name is rejected`() {
        assertRejected(
            jsonRoot(
                databaseObject(
                    "knowledgeCategories" to listOf(
                        mapOf("id" to 1, "name" to "  ", "type" to "rag", "createdAt" to 1)
                    )
                )
            ),
            "knowledgeCategories", "name"
        )
    }

    @Test
    fun `endpoint pref keys are recognized for preservation`() {
        listOf("hf_endpoint", "search_base_url", "ollama_url", "webdav_url").forEach { key ->
            assertTrue(BackupRestorePolicy.isEndpointPrefKey(key))
            assertFalse(BackupRestorePolicy.prefsAllowedForRestore(key))
        }
        assertFalse(BackupRestorePolicy.isEndpointPrefKey("theme_mode"))
    }
}
