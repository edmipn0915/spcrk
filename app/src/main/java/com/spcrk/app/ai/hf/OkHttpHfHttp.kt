package com.spcrk.app.ai.hf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** 真正的網路實作。token 的 host 邊界統一交給 [HfAuth] 判斷。 */
class OkHttpHfHttp(private val client: OkHttpClient) : HfHttp {

    override suspend fun get(url: String, bearerToken: String?): HfHttpResponse =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url).header("Accept", "application/json")
            HfAuth.authorizationHeader(url, bearerToken)?.let { builder.header("Authorization", it) }
            client.newCall(builder.build()).execute().use { response ->
                HfHttpResponse(
                    code = response.code,
                    body = response.body?.string().orEmpty(),
                    linkHeader = response.header("Link")
                )
            }
        }
}
