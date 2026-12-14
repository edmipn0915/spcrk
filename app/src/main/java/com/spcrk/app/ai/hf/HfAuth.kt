package com.spcrk.app.ai.hf

import java.net.URI

/**
 * HuggingFace token 的唯一使用邊界。
 *
 * 只有目標 host 正是 huggingface.co 才會附上 token；鏡像站、CDN、任何第三方網域一律不附，
 * 避免 token 被引導到非官方端點而外洩。
 * 額外保險：OkHttp 在跨網域轉址時會自動剝除 Authorization 標頭。
 */
object HfAuth {

    const val HF_HOST = "huggingface.co"

    fun authorizationHeader(url: String, token: String?): String? {
        val value = token?.trim().orEmpty()
        if (value.isEmpty()) return null
        val host = runCatching { URI(url).host }.getOrNull() ?: return null
        if (!host.equals(HF_HOST, ignoreCase = true)) return null
        return "Bearer $value"
    }
}
