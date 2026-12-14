package com.spcrk.app.crypto

import java.util.Base64

/**
 * 敏感字串在 SharedPreferences 中的存放格式（純 JVM，可單元測試）。
 *
 * 格式：`enc:v1:` + Base64(`[ver=1][12B IV][ciphertext + GCM tag]`)
 *
 * 行為：
 *  - [encode] 空字串 → 空字串（避免無意義密文）；
 *  - [decode] 遇到**沒有前綴的舊明文** → 原樣回傳（讓舊安裝可以無痛升級）；
 *  - [decode] 解密失敗（金鑰失效／資料損毀）→ 回空字串，要求使用者重新輸入，
 *    而不是崩潰或把密文當密碼用。
 */
object SecretCodec {

    const val PREFIX = "enc:v1:"

    fun isEncrypted(stored: String?): Boolean = stored?.startsWith(PREFIX) == true

    fun encode(key: AeadKey, plain: String): String {
        if (plain.isEmpty()) return ""
        val envelope = key.seal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().encodeToString(envelope)
    }

    fun decode(key: AeadKey, stored: String?): String {
        if (stored.isNullOrEmpty()) return ""
        if (!isEncrypted(stored)) return stored
        return try {
            val envelope = Base64.getDecoder().decode(stored.removePrefix(PREFIX))
            String(key.open(envelope), Charsets.UTF_8)
        } catch (t: Throwable) {
            ""
        }
    }
}
