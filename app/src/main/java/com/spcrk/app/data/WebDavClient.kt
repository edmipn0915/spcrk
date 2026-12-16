package com.spcrk.app.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** WebDAV 路徑與回應處理（純 Kotlin，可單元測試）。 */
object WebDavUrl {
    /** 單次下載（備份、筆記同步）允許的最大大小：64 MiB。 */
    const val MAX_DOWNLOAD_BYTES: Long = 64L * 1024 * 1024

    fun normalize(base: String): String {
        val trimmed = base.trim()
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    fun join(base: String, fileName: String): String =
        normalize(base) + fileName.trimStart('/')

    /** 只接受 http/https 且有 host 的網址。 */
    fun isSupported(base: String): Boolean {
        val url = base.trim()
        return (url.startsWith("https://") || url.startsWith("http://")) &&
            url.substringAfter("://").substringBefore('/').isNotBlank()
    }

    /** 是否為明文 http://。 */
    fun isPlainHttp(base: String): Boolean = base.trim().startsWith("http://", ignoreCase = true)

    /**
     * 是否「填了帳號或密碼卻使用 http://」。
     *
     * Basic Auth 的帳密在明文 HTTP 上等於公開傳送，因此只要有帳號或密碼就必須用 HTTPS；
     * 不帶帳密的 http://（例如區網內不設密的 WebDAV）仍允許。
     */
    fun requiresHttpsWithAuth(base: String, user: String, password: String = ""): Boolean =
        isPlainHttp(base) && (user.isNotBlank() || password.isNotBlank())

    /** 驗證 URL 與帳密組合；合法回傳 null，否則回中文錯誤訊息。 */
    fun validate(base: String, user: String, password: String = ""): String? = when {
        !isSupported(base) -> "請輸入 http(s):// 開頭的 WebDAV URL"
        requiresHttpsWithAuth(base, user, password) ->
            "已填寫帳號或密碼：為避免帳密以明文傳輸，WebDAV URL 必須使用 https://（不帶帳密的 http:// 才可使用）"
        else -> null
    }

    /**
     * PROPFIND 是否算連線成功：
     *  - HTTP 207 Multi-Status 一定算成功；
     *  - 其他 2xx 只有在回應帶有 `DAV` 標頭（部分伺服器）且不是 HTML 頁面時才算成功；
     *  - 200 + HTML（例如登入頁）不算成功，避免把登入頁誤判成可用的 WebDAV。
     */
    fun isDavSuccess(statusCode: Int, davHeader: String?, contentType: String? = null): Boolean {
        if (statusCode == 207) return true
        if (statusCode !in 200..299) return false
        if (davHeader.isNullOrBlank()) return false
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return mime != "text/html"
    }

    /** 下載大小上限檢查：位元組數超過 64 MiB 即為 true。 */
    fun exceedsDownloadCap(bytes: Long, maxBytes: Long = MAX_DOWNLOAD_BYTES): Boolean =
        bytes > maxBytes

    /** 把 HTTP 失敗狀態碼翻成中文錯誤說明。 */
    fun describeHttpFailure(statusCode: Int, davHeader: String? = null): String = when (statusCode) {
        401 -> "驗證失敗（HTTP 401）：帳號或密碼錯誤"
        403 -> "沒有權限存取（HTTP 403）：請確認帳號對這個 WebDAV 路徑有讀寫權限"
        404 -> "找不到 WebDAV 路徑或檔案（HTTP 404）"
        405 -> "伺服器不支援 WebDAV（HTTP 405）"
        409 -> "WebDAV 路徑不存在或衝突（HTTP 409）"
        423 -> "檔案被鎖定（HTTP 423）"
        507 -> "WebDAV 儲存空間不足（HTTP 507）"
        in 200..299 -> "伺服器的回應不是 WebDAV（HTTP $statusCode）：可能是 HTML 登入頁或路徑錯誤" +
            if (davHeader.isNullOrBlank()) "（缺少 DAV 標頭）" else ""
        else -> "WebDAV 伺服器回應 HTTP $statusCode"
    }
}

/** WebDAV 伺服器回傳非成功狀態時丟出的例外；保留狀態碼讓呼叫端分辨 404 等情況。 */
class WebDavHttpException(val code: Int, message: String) : IOException(message) {
    val isNotFound: Boolean get() = code == 404
}

/**
 * 最小 WebDAV 用戶端（Basic Auth、PUT/GET/PROPFIND），使用既有的 OkHttp，不新增依賴。
 *
 * 只做本 App 需要的三件事：測連線、上傳加密備份、下載加密備份。
 * 伺服器若使用 Digest/OAuth 或需要憑證，會以 HTTP 401 失敗並回報。
 */
class WebDavClient(private val client: OkHttpClient = OkHttpClient()) {

    suspend fun testConnection(baseUrl: String, user: String, password: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                requireValid(baseUrl, user, password)
                val request = Request.Builder()
                    .url(WebDavUrl.normalize(baseUrl))
                    .header("Depth", "0")
                    .apply { auth(user, password) }
                    .method(
                        "PROPFIND",
                        PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
                    )
                    .build()
                client.newCall(request).execute().use { response ->
                    val davHeader = response.header("DAV")
                    val contentType = response.header("Content-Type")
                    if (!WebDavUrl.isDavSuccess(response.code, davHeader, contentType)) {
                        // 207 以外、沒有 DAV 標頭的回應（例如 200 HTML 登入頁）都算失敗。
                        throw WebDavHttpException(response.code, WebDavUrl.describeHttpFailure(response.code, davHeader))
                    }
                    response.code
                }
            }
        }

    suspend fun upload(
        baseUrl: String,
        user: String,
        password: String,
        fileName: String,
        bytes: ByteArray
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            requireValid(baseUrl, user, password)
            val target = WebDavUrl.join(baseUrl, fileName)
            val request = Request.Builder()
                .url(target)
                .apply { auth(user, password) }
                .put(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw WebDavHttpException(response.code, WebDavUrl.describeHttpFailure(response.code))
                }
            }
            target
        }
    }

    suspend fun download(
        baseUrl: String,
        user: String,
        password: String,
        fileName: String
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            requireValid(baseUrl, user, password)
            val request = Request.Builder()
                .url(WebDavUrl.join(baseUrl, fileName))
                .apply { auth(user, password) }
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw WebDavHttpException(response.code, WebDavUrl.describeHttpFailure(response.code))
                }
                val body = response.body ?: throw IOException("WebDAV 伺服器回應為空")
                val declared = body.contentLength()
                // 先看 Content-Length，過大就不必下載；未知長度時在串流過程逐次檢查。
                if (WebDavUrl.exceedsDownloadCap(declared)) {
                    throw IOException("遠端檔案過大（Content-Length $declared bytes，超過 64 MiB 下載上限）")
                }
                val source = body.source()
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    total += read
                    if (WebDavUrl.exceedsDownloadCap(total)) {
                        throw IOException("遠端檔案超過 64 MiB 下載上限，已中止下載")
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    private fun requireValid(baseUrl: String, user: String, password: String) {
        val problem = WebDavUrl.validate(baseUrl, user, password)
        require(problem == null) { problem ?: "" }
    }

    private fun Request.Builder.auth(user: String, password: String): Request.Builder =
        if (user.isBlank()) this else header("Authorization", Credentials.basic(user, password))

    private companion object {
        const val PROPFIND_BODY =
            "<?xml version=\"1.0\"?><D:propfind xmlns:D=\"DAV:\"><D:prop><D:resourcetype/></D:prop></D:propfind>"
    }
}
