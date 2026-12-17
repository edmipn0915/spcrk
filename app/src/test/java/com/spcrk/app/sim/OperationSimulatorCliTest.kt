package com.spcrk.app.sim

import java.io.File
import java.io.FileOutputStream
import java.io.PrintStream
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 透過 AGP 的 unit-test classpath 執行操作模擬器（含 Compose runtime，免模擬器）。
 *
 * 用法：
 *   gradlew simulate
 *   gradlew simulate -PsimScript="notes add 第一頁; gif 160 5 2"
 * 輸出會寫到 `app/build/sim/simulation.txt`（UTF-8），避免 Windows 主控台編碼造成亂碼。
 * 未指定 `-PsimScript` 時執行預設情境（筆記新增/編輯/刪除、GIF 編碼與解碼驗證、同步、排程）。
 */
class OperationSimulatorCliTest {

    @Test
    fun `run simulation script`() {
        val script = System.getProperty("sim.script")?.takeIf { it.isNotBlank() }
            ?: DEFAULT_SCRIPT
        val outDir = File(System.getProperty("user.dir"), "build/sim").apply { mkdirs() }
        val outFile = File(outDir, "simulation.txt")
        val original = System.out
        System.setOut(PrintStream(FileOutputStream(outFile), true, "UTF-8"))
        try {
            Simulator().runScript(script)
        } finally {
            System.out.flush()
            System.setOut(original)
        }
        assertTrue("模擬輸出不存在", outFile.isFile && outFile.length() > 0)
        original.println("（模擬輸出已寫入 ${outFile.absolutePath}）")
    }

    private companion object {
        const val DEFAULT_SCRIPT =
            "notes add 第一頁; notes add 第二頁; notes add 第三頁; " +
                "notes edit 2 改過的第二頁; notes delete 1; notes list; " +
                "gif 160 5 2; image 4000 3000 1600 80; sync; backup; schedule 0 9 * * * 3; " +
                "notes reset; notes legacy 舊筆記內容; notes add 新的一頁; notes list; " +
                "notes edit 1 改過的舊筆記; notes list; notes delete 2; notes list; " +
                "notes legacy 孤頁; notes delete 1; notes list"
    }
}
