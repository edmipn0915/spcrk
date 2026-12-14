package com.spcrk.app.transfer

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import java.nio.charset.StandardCharsets

/**
 * 配對資訊（IP / 連接埠 / 配對碼）。
 *
 * 純資料 + 純解析，可在 JVM 單元測試；NDEF 的讀寫在 [NfcPairing] 內（需要 Android）。
 */
data class PairingInfo(
    val host: String,
    val port: Int,
    val code: String
) {
    fun toUriString(): String = "spcrk://lan?host=$host&port=$port&code=$code"

    companion object {
        private val HOST = Regex("""^[A-Za-z0-9][A-Za-z0-9.\-]{0,63}$""")

        /** 解析 `spcrk://lan?host=..&port=..&code=..`；不合法回 null。 */
        fun parse(uriString: String): PairingInfo? {
            val trimmed = uriString.trim()
            if (!trimmed.startsWith("spcrk://lan?", ignoreCase = true)) return null
            val query = trimmed.substringAfter('?', "")
            val params = query.split('&')
                .mapNotNull { part ->
                    val key = part.substringBefore('=', "")
                    val value = part.substringAfter('=', "")
                    if (key.isBlank()) null else key to value
                }
                .toMap()

            val host = params["host"]?.trim().orEmpty()
            val port = params["port"]?.toIntOrNull() ?: return null
            val code = params["code"]?.filter { it.isDigit() }.orEmpty()
            if (!HOST.matches(host)) return null
            if (port !in 1..65535) return null
            if (code.length != LanProtocol.CODE_LENGTH) return null
            return PairingInfo(host, port, code)
        }
    }
}

/**
 * NFC 配對備援：把「IP／連接埠／配對碼」寫進 NFC 標籤，另一端貼近即可自動填入。
 *
 * 標籤內容用 external record（`spcrk.app:lan`），不依賴 Android Beam（已廢棄）。
 */
object NfcPairing {

    private const val EXTERNAL_DOMAIN = "spcrk.app"
    private const val EXTERNAL_TYPE = "lan"

    fun encodePayload(info: PairingInfo): ByteArray =
        info.toUriString().toByteArray(StandardCharsets.UTF_8)

    fun decodePayload(payload: ByteArray): PairingInfo? =
        PairingInfo.parse(String(payload, StandardCharsets.UTF_8))

    fun toMessage(info: PairingInfo): NdefMessage = NdefMessage(
        arrayOf(
            NdefRecord.createExternal(
                EXTERNAL_DOMAIN,
                EXTERNAL_TYPE,
                encodePayload(info)
            )
        )
    )

    /** 從 NDEF 訊息取出配對資訊（找不到我們家的 record 回 null）。 */
    fun fromMessage(message: NdefMessage?): PairingInfo? {
        if (message == null) return null
        message.records.forEach { record ->
            if (record.tnf == NdefRecord.TNF_EXTERNAL_TYPE &&
                record.type != null &&
                String(record.type, StandardCharsets.US_ASCII).equals("$EXTERNAL_DOMAIN:$EXTERNAL_TYPE", ignoreCase = true)
            ) {
                decodePayload(record.payload)?.let { return it }
            }
        }
        return null
    }

    /** 把配對資訊寫進標籤；標籤不可寫或容量不足回 false。 */
    fun writeTag(tag: Tag, info: PairingInfo): Boolean {
        val message = toMessage(info)
        return runCatching {
            val ndef = Ndef.get(tag)
            if (ndef != null) {
                if (!ndef.isWritable) return false
                if (ndef.maxSize < message.toByteArray().size) return false
                ndef.connect()
                try {
                    ndef.writeNdefMessage(message)
                } finally {
                    runCatching { ndef.close() }
                }
                return true
            }
            val formatable = NdefFormatable.get(tag) ?: return false
            formatable.connect()
            try {
                formatable.format(message)
            } finally {
                runCatching { formatable.close() }
            }
            true
        }.getOrDefault(false)
    }

    /** 讀取標籤上的配對資訊（不可讀或沒有我們的 record 回 null）。 */
    fun readTag(tag: Tag): PairingInfo? = runCatching {
        val ndef = Ndef.get(tag) ?: return null
        ndef.connect()
        try {
            fromMessage(ndef.ndefMessage)
        } finally {
            runCatching { ndef.close() }
        }
    }.getOrNull()
}
