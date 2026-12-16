package com.spcrk.app.domain.expiry

/**
 * 保質期通知／桌面小工具開啟 App 時使用的深度連結 URI（純 Kotlin，可單元測試）。
 *
 * PendingIntent 的識別只看 `Intent.filterEquals`（action、data、category、component），
 * **不看 extras**。若多個通知／小工具列只靠 requestCode 區分、Intent 卻完全相同，
 * 系統仍可能把它們視為同一個 PendingIntent 而互相覆蓋（例如點第 2 列卻開到第 1 件）。
 * 因此每個入口都附上不同的 data URI：
 *  - 單一項目：[itemUri]（`spcrk://expiry/item/<id>`）
 *  - 清單／標頭：[listUri]（`spcrk://expiry/list`）
 */
object ExpiryLinks {

    const val SCHEME = "spcrk"
    const val HOST = "expiry"

    fun itemUri(itemId: Long): String = "$SCHEME://$HOST/item/$itemId"

    fun listUri(): String = "$SCHEME://$HOST/list"
}
