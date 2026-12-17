package com.spcrk.app.worker

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.spcrk.app.getAppContainer
import java.io.IOException
import java.io.OutputStream

/**
 * 自動備份 Worker：把目前資料以「未加密」JSON 寫成所選 SAF 資料夾裡的新檔案
 * （`spcrk_auto_yyyyMMdd_HHmmss.json`）。
 *
 * 設計取捨：
 *  - 執行前重新讀設定：開關已關或資料夾空白 → success（不做事）。
 *  - 只寫入使用者已授權「持久化寫入權限」的 tree Uri；tree Uri 無效或沒有持久化權限
 *    → success（永久性設定/權限錯誤，不重試、不崩潰）。
 *  - 寫入時 SecurityException → success；暫時性 IOException → 最多重試一次，之後 failure。
 *    WorkManager 的週期工作不論 success/failure 都會在下一週期再跑（fail 不會無限重試）。
 *  - 每次都建立新文件（createDocument；同名時由系統自動改名），不覆蓋既有備份。
 */
class AutoBackupWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val settings = try {
            AutoBackupPlanner.readSettings(context)
        } catch (t: Throwable) {
            // 設定讀不到（例如 Keystore 初始化失敗）：永久性錯誤，不重試
            return Result.success()
        }
        if (!AutoBackupPolicy.shouldSchedule(settings.enabled, settings.backupPath)) {
            return Result.success()
        }

        val treeUri = Uri.parse(settings.backupPath)
        if (treeUri.scheme != ContentResolver.SCHEME_CONTENT) {
            // 舊版可能存了非 content:// 的字串，無法當 SAF tree 使用
            return Result.success()
        }
        val resolver = context.contentResolver
        val treeDocumentUri = try {
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
        } catch (t: Throwable) {
            // 不是合法的 tree Uri
            return Result.success()
        }

        if (!AutoBackupPlanner.hasPersistedWritePermission(context, settings.backupPath)) {
            // 沒授予（或系統已收回）持久化寫入權限：例如選資料夾時取權限失敗、事後被撤銷，
            // 或設定是從其他裝置還原而來（授權不會跟著備份檔走）
            return Result.success()
        }

        return try {
            val json = getAppContainer(context).backupManager.buildBackupJson()
            writeNewDocument(resolver, treeDocumentUri, json)
            Result.success()
        } catch (e: SecurityException) {
            // 權限在檢查之後被收回，或提供者拒絕寫入：永久性錯誤，不重試
            Result.success()
        } catch (e: IOException) {
            // 空間不足、提供者暫時不可用等：有限次重試，之後等下一週期
            if (runAttemptCount < MAX_IO_RETRIES) Result.retry() else Result.failure()
        } catch (t: Throwable) {
            // 提供者丟出的其他例外（例如 createDocument 拒絕檔名）：不重試、不崩潰
            Result.success()
        }
    }

    /** 在 tree 下建立新文件並寫入 UTF-8 JSON；失敗時盡力刪掉剛建立的文件。 */
    private fun writeNewDocument(resolver: ContentResolver, treeDocumentUri: Uri, json: String) {
        val fileName = AutoBackupPolicy.fileName(System.currentTimeMillis())
        val documentUri = DocumentsContract.createDocument(
            resolver,
            treeDocumentUri,
            MIME_TYPE_JSON,
            fileName
        ) ?: throw IOException("無法在備份資料夾建立文件")
        try {
            val bytes = json.toByteArray(Charsets.UTF_8)
            val out = openForWrite(resolver, documentUri)
                ?: throw IOException("無法開啟自動備份文件")
            out.use { stream ->
                stream.write(bytes)
                stream.flush()
            }
        } catch (t: Throwable) {
            // 不留下空檔/半截檔；下一輪（或重試）會用新檔名重寫
            runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }
            throw t
        }
    }

    /** 優先以 "wt"（截斷）開啟；提供者不支援時退回 "w"。 */
    private fun openForWrite(resolver: ContentResolver, documentUri: Uri): OutputStream? {
        val truncating = try {
            resolver.openOutputStream(documentUri, "wt")
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return truncating ?: resolver.openOutputStream(documentUri, "w")
    }

    companion object {
        private const val MIME_TYPE_JSON = "application/json"

        /** IOException 最多重試次數（runAttemptCount 從 0 開始）。 */
        private const val MAX_IO_RETRIES = 1
    }
}
