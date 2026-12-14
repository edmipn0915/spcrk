package com.spcrk.app.ai.hf

/** 一次 GET 的回應。只保留 API 層需要的三樣東西，方便用假的傳輸層測試。 */
data class HfHttpResponse(
    val code: Int,
    val body: String,
    val linkHeader: String?
)

/** HuggingFace API 的傳輸層。抽出來是為了讓 [HuggingFaceApi] 在單元測試裡能餵假資料。 */
interface HfHttp {
    suspend fun get(url: String, bearerToken: String?): HfHttpResponse
}

/** code = 0 代表連線層失敗（DNS、逾時、斷線），其餘為 HTTP 狀態碼。 */
class HfException(val code: Int, message: String) : Exception(message)
