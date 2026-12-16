package com.spcrk.app.transfer

import java.util.concurrent.atomic.AtomicLong

/** 接收連接埠的驗證規則（純 Kotlin，可單元測試）。 */
object LanPort {
    const val MIN = 1024
    const val MAX = 65535
    const val INVALID_MESSAGE = "接收連接埠必須是 1024–65535 的整數"

    fun isValid(port: Int): Boolean = port in MIN..MAX

    /** 解析輸入文字；空白、非數字、超出範圍都回傳 null（不丟例外）。 */
    fun parse(text: String): Int? = text.trim().toIntOrNull()?.takeIf(::isValid)
}

/**
 * 工作階段代號閘門（純 Kotlin，可單元測試）。
 *
 * 每次啟動新工作階段時呼叫 [begin] 取得新代號；停止或工作階段結束時呼叫 [invalidate]。
 * 非同步回呼（狀態、錯誤、檔案、進度…）都必須先以 [isActive] 比對自己的代號，
 * 舊工作階段的回呼就會被忽略，不會覆寫新工作階段的狀態。
 */
class SessionGate {
    private val current = AtomicLong(0L)

    /** 開始新工作階段並回傳它的代號（必為正數）。 */
    fun begin(): Long = current.incrementAndGet()

    /** 讓目前的工作階段代號失效（舊回呼從此被忽略）。 */
    fun invalidate() {
        current.incrementAndGet()
    }

    /** 該代號是否仍是目前的工作階段。 */
    fun isActive(token: Long): Boolean = token != 0L && current.get() == token
}
