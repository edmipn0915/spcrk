package com.spcrk.app.ai.download

import android.content.Context
import com.spcrk.app.crypto.KeystoreSecrets
import com.spcrk.app.crypto.SecretCodec

/**
 * HuggingFace access token，用於下載 gated / 私有 repo。
 *
 * 以 Android Keystore 的 AES-256 金鑰加密後存放（`enc:v1:` 前綴）；
 * 舊版明文值會在第一次讀取時就地改寫成密文。
 *
 * 使用上的安全邊界不在這裡，而是在發出請求的一方：
 * 只有目標 host 是 huggingface.co 時才會附上此 token。
 */
class HuggingFaceTokenStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secrets = KeystoreSecrets(appContext)

    var token: String?
        get() {
            val stored = prefs.getString(KEY_TOKEN, null) ?: return null
            val value = secrets.decrypt(stored)
            if (stored.isNotBlank() && !SecretCodec.isEncrypted(stored)) {
                // 明文 → 密文遷移（只會發生一次）
                prefs.edit().putString(KEY_TOKEN, secrets.encrypt(value)).apply()
            }
            return value.takeIf { it.isNotBlank() }
        }
        set(value) {
            prefs.edit().apply {
                if (value.isNullOrBlank()) remove(KEY_TOKEN)
                else putString(KEY_TOKEN, secrets.encrypt(value.trim()))
            }.apply()
        }

    val isConfigured: Boolean get() = token != null

    companion object {
        private const val PREFS_NAME = "hf_auth"
        private const val KEY_TOKEN = "token"
    }
}
