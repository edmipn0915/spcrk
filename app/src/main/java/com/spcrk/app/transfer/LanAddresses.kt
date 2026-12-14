package com.spcrk.app.transfer

/** 一個本機可被區域網連到的 IPv4 位址（含介面名稱，方便使用者辨認 Wi-Fi）。 */
data class LanAddress(val interfaceName: String, val ip: String)

/**
 * 本機位址排序（純 Kotlin，可單元測試）。
 *
 * 手機常同時有 Wi-Fi、行動網路（rmnet/ccmni）、VPN（tun）多個 IPv4；
 * 只有 Wi-Fi 的位址才是另一支手機連得到的。排序規則：
 *   1. Wi-Fi 類介面 + 私有網段（192.168/10/172.16-31）
 *   2. Wi-Fi 類介面
 *   3. 其他私有網段（可能是熱點/行動網路）
 *   4. 其餘（公網、VPN 等）
 */
object LanAddressSelector {

    fun sort(addresses: List<LanAddress>): List<LanAddress> =
        addresses
            .distinctBy { it.ip }
            .sortedWith(compareByDescending<LanAddress> { score(it) }.thenBy { it.ip })

    fun preferred(addresses: List<LanAddress>): LanAddress? = sort(addresses).firstOrNull()

    fun score(address: LanAddress): Int {
        val wifi = isWifiLike(address.interfaceName)
        val private = isPrivateIpv4(address.ip)
        return when {
            wifi && private -> 4
            wifi -> 3
            private -> 2
            else -> 1
        }
    }

    fun isWifiLike(interfaceName: String): Boolean {
        val name = interfaceName.lowercase()
        return name.startsWith("wlan") ||
            name.startsWith("ap") ||
            name.startsWith("swlan") ||
            name.startsWith("p2p") ||
            name.contains("wifi")
    }

    fun isPrivateIpv4(ip: String): Boolean {
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return when {
            parts[0] == 10 -> true
            parts[0] == 192 && parts[1] == 168 -> true
            parts[0] == 172 && parts[1] in 16..31 -> true
            else -> false
        }
    }
}
