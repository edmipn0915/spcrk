package com.spcrk.app.data

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** WebDAV 路徑處理（純 Kotlin，可單元測試）。 */
object WebDavUrl {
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
                require(WebDavUrl.isSupported(baseUrl)) { "請輸入 http(s):// 開頭的 WebDAV URL" }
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
                    if (!response.isSuccessful && response.code != 207) {
                        throw IOException("HTTP ${response.code}")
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
            require(WebDavUrl.isSupported(baseUrl)) { "請輸入 http(s):// 開頭的 WebDAV URL" }
            val target = WebDavUrl.join(baseUrl, fileName)
            val request = Request.Builder()
                .url(target)
                .apply { auth(user, password) }
                .put(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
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
            require(WebDavUrl.isSupported(baseUrl)) { "請輸入 http(s):// 開頭的 WebDAV URL" }
            val request = Request.Builder()
                .url(WebDavUrl.join(baseUrl, fileName))
                .apply { auth(user, password) }
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                response.body?.bytes() ?: throw IOException("空回應")
            }
        }
    }

    private fun Request.Builder.auth(user: String, password: String): Request.Builder =
        if (user.isBlank()) this else header("Authorization", Credentials.basic(user, password))

    private companion object {
        const val PROPFIND_BODY =
            "<?xml version=\"1.0\"?><D:propfind xmlns:D=\"DAV:\"><D:prop><D:resourcetype/></D:prop></D:propfind>"
    }
}
