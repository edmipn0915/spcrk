package com.spcrk.app.util

import android.os.Build
import android.os.Process

object DeviceCapability {

    private val ENGINE_ABIS = listOf("arm64-v8a", "x86_64")

    fun is64BitProcess(): Boolean = Process.is64Bit()

    /** 引擎支援的 ABI（僅 64 位），不支援時回傳 null。 */
    fun engineAbi(): String? = Build.SUPPORTED_ABIS.firstOrNull { it in ENGINE_ABIS }

    fun supportsLocalEngine(): Boolean {
        if (!is64BitProcess()) return false
        return engineAbi() != null
    }
}
