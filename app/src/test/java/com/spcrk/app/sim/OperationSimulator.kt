package com.spcrk.app.sim

import com.spcrk.app.data.Note
import com.spcrk.app.domain.note.NotePager
import com.spcrk.app.domain.note.NoteSync
import com.spcrk.app.domain.note.NotebookEngine
import com.spcrk.app.domain.note.NotebookStorage
import com.spcrk.app.domain.schedule.CronSchedule
import com.spcrk.app.media.GifEncoder
import com.spcrk.app.media.GifPalette
import com.spcrk.app.media.GifPlan
import com.spcrk.app.media.GifReader
import com.spcrk.app.media.ImageScaling
import com.spcrk.app.worker.AutoBackupPolicy
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking

/**
 * 「Sparck 操作模擬器」：純 JVM、不開模擬器、不接手機。
 *
 * 用與 App **同一份**純 Kotlin 邏輯（NotebookEngine / NotePager / NoteSync / GifEncoder /
 * GifPlan / ImageScaling / CronSchedule）重播操作，並用完整的 [GifReader] 解碼驗證輸出。
 *
 * 用法：
 *   gradlew simulate                                  # 互動模式（輸入 help）
 *   gradlew simulate --args="notes add 第一頁; notes add 第二頁; notes list"
 *   gradlew simulate --args="--script \"notes add A; gif 160 5 2\""
 */
class Simulator {

    private class Stem(val name: String) {
        var now: Long = 1_700_000_000_000L
        var content: String? = null
        val engine = NotebookEngine(
            storage = object : NotebookStorage {
                override suspend fun loadContent(): String? = content
                override suspend fun saveContent(content: String, timestamp: Long) {
                    this@Stem.content = content
                }

                override suspend fun clear() {
                    this@Stem.content = null
                }
            },
            clock = {
                now += 60_000L
                now
            }
        )
    }

    private val notebook = Stem("本機")

    fun runLine(raw: String): Boolean {
        val line = raw.trim()
        if (line.isEmpty()) return true
        val command = line.substringBefore(' ').lowercase()
        val rest = line.substringAfter(' ', "").trim()
        when (command) {
            "exit", "quit" -> return false
            "help", "?" -> printHelp()
            "notes" -> notes(rest)
            "gif" -> gif(rest)
            "image" -> image(rest)
            "sync" -> sync()
            "backup" -> backup()
            "schedule" -> schedule(rest)
            else -> println("未知指令：$command（輸入 help）")
        }
        return true
    }

    private fun notes(rest: String) {
        val sub = rest.substringBefore(' ').lowercase()
        val arg = rest.substringAfter(' ', "").trim()
        runBlocking {
            when (sub) {
                "add" -> {
                    val ok = notebook.engine.appendPage(arg)
                    println(if (ok) "已新增一頁" else "新增被忽略（空白或已達頁數上限）")
                }
                "edit" -> {
                    val number = arg.substringBefore(' ').toIntOrNull()
                    val text = arg.substringAfter(' ', "")
                    if (number == null) {
                        println("用法：notes edit <頁碼> <內容>")
                    } else {
                        val ok = notebook.engine.updatePage(number, text)
                        println(if (ok) "已編輯第 $number 頁" else "編輯被忽略（頁碼越界或內容空白）")
                    }
                }
                "delete" -> {
                    val number = arg.toIntOrNull()
                    if (number == null) {
                        println("用法：notes delete <頁碼>")
                    } else {
                        val ok = notebook.engine.deletePage(number)
                        println(if (ok) "已刪除第 $number 頁" else "刪除被忽略（頁碼越界）")
                    }
                }
                "reset" -> {
                    notebook.content = null
                    println("已清空筆記本")
                }
                "legacy" -> {
                    // 模擬舊版（P3 之前）沒有頁面標記的單頁筆記
                    notebook.content = arg.ifEmpty { null }
                    println(if (arg.isEmpty()) "已清空筆記本" else "已設為舊版無標記筆記（模擬舊資料）")
                }
                "list" -> Unit
                else -> {
                    println("用法：notes add|edit|delete|legacy|list|reset")
                    return@runBlocking
                }
            }
        }
        printNotebook()
    }

    private fun printNotebook() {
        val pages = NotePager.pages(notebook.content ?: "")
        println("筆記本（${pages.size} 頁）：")
        if (pages.isEmpty()) {
            println("  （空白）")
        } else {
            pages.forEachIndexed { index, text -> println("  ${index + 1}. $text") }
        }
    }

    private fun gif(rest: String) {
        val parts = rest.split(Regex("\\s+")).filter { it.isNotBlank() }
        val width = (parts.getOrNull(0)?.toIntOrNull() ?: 160).coerceIn(16, 640)
        val fps = (parts.getOrNull(1)?.toIntOrNull() ?: 5).coerceIn(1, 30)
        val seconds = (parts.getOrNull(2)?.toIntOrNull() ?: 2).coerceIn(1, 30)
        val loop = !(parts.getOrNull(3)?.lowercase() in setOf("once", "0", "false"))
        val height = maxOf(9, width * 9 / 16)
        val times = GifPlan.frameTimesUs(seconds * 1000L, fps, seconds)
        if (times.isEmpty()) {
            println("參數無效")
            return
        }
        val encoder = GifEncoder(width, height, GifPlan.delayCentiseconds(fps), loop = loop)
        val background = GifPalette.colorAt(0)
        val barColor = GifPalette.colorAt(200)
        val expected = ArrayList<IntArray>()
        for (index in times.indices) {
            val pixels = IntArray(width * height) { background }
            val barWidth = maxOf(1, width / 8)
            val barStart = (index * width / times.size) % width
            for (y in 0 until height) {
                for (dx in 0 until barWidth) {
                    pixels[y * width + (barStart + dx) % width] = barColor
                }
            }
            encoder.addFrame(pixels)
            expected += pixels
        }
        val bytes = encoder.toByteArray()
        val decoded = try {
            GifReader.decode(bytes)
        } catch (t: Throwable) {
            println("GIF 驗證失敗：${t.message}")
            return
        }
        val problems = mutableListOf<String>()
        if (decoded.width != width || decoded.height != height) problems += "尺寸 ${decoded.width}×${decoded.height}"
        if (decoded.frames.size != times.size) problems += "幀數 ${decoded.frames.size}/${times.size}"
        if (decoded.loop != loop) problems += "loop 旗標 ${decoded.loop}"
        if (decoded.delaysCs.any { it != GifPlan.delayCentiseconds(fps) }) problems += "延遲 ${decoded.delaysCs}"
        decoded.frames.forEachIndexed { index, pixels ->
            if (!pixels.contentEquals(expected[index])) problems += "第 ${index + 1} 幀像素"
        }
        if (problems.isEmpty()) {
            println(
                "GIF 模擬完成：${times.size} 幀、${width}×${height}、延遲 ${GifPlan.delayCentiseconds(fps)}cs、" +
                    "loop=$loop、${bytes.size} bytes → 解碼驗證通過（像素全數一致）"
            )
        } else {
            println("GIF 驗證失敗：" + problems.joinToString("、"))
        }
    }

    private fun image(rest: String) {
        val parts = rest.split(Regex("\\s+")).filter { it.isNotBlank() }.mapNotNull { it.toIntOrNull() }
        val rawWidth = parts.getOrNull(0) ?: 4000
        val rawHeight = parts.getOrNull(1) ?: 3000
        val rawMax = parts.getOrNull(2) ?: 1600
        if (rawWidth <= 0 || rawHeight <= 0 || rawMax <= 0) {
            println("寬、高、長邊上限需為正整數，已改用預設值 4000×3000、長邊 1600")
        }
        val width = if (rawWidth > 0) rawWidth else 4000
        val height = if (rawHeight > 0) rawHeight else 3000
        val maxDimension = if (rawMax > 0) rawMax else 1600
        val quality = (parts.getOrNull(3) ?: 80).coerceIn(30, 95)
        val sample = ImageScaling.sampleSizeFor(width, height, maxDimension)
        val decodedW = (width / sample).coerceAtLeast(1)
        val decodedH = (height / sample).coerceAtLeast(1)
        val (finalW, finalH) = ImageScaling.fitSize(decodedW, decodedH, maxDimension)
        println(
            "圖片壓縮模擬（實際 Android Bitmap 編碼不在 JVM 模擬範圍）：" +
                "來源 ${width}×${height} → inSampleSize=$sample、解碼 ${decodedW}×${decodedH} → 輸出 ${finalW}×${finalH}" +
                "（JPEG 品質 $quality；EXIF 轉正/透明填白由裝置端處理）"
        )
    }

    private fun sync() {
        val base = 1_700_000_000_000L
        val local = listOf(
            Note(id = 1, title = "筆記", content = "本機內容", createdAt = base, updatedAt = base + 1_000),
            Note(id = 2, title = "購物清單", content = "牛奶", createdAt = base, updatedAt = base + 2_000)
        )
        val remote = listOf(
            Note(title = "筆記", content = "本機內容", createdAt = base, updatedAt = base + 1_000),
            Note(title = "購物清單", content = "牛奶＋麵包", createdAt = base, updatedAt = base + 2_500),
            Note(title = "想法", content = "新想法", createdAt = base, updatedAt = base + 3_000)
        )
        val plan = NoteSync.merge(local, remote)
        println("筆記同步模擬（本機 2 則、遠端 3 則）：")
        println("  更新 ${plan.toUpdate.size} 則：${plan.toUpdate.joinToString("、") { it.title + " → " + it.content }}")
        println("  新增 ${plan.toInsert.size} 則：${plan.toInsert.joinToString("、") { it.title }}")
        println("  保留本機 ${plan.localKept} 則")

        // 筆記本衝突：本機較新、遠端較舊且內容不同 → 保留本機內容，遠端舊內容另存為衝突頁
        val notebookLocal = Note(
            id = 1,
            title = NotePager.NOTEBOOK_TITLE,
            content = NotePager.appendPage("", "本機新頁", base + 5_000),
            createdAt = base,
            updatedAt = base + 5_000
        )
        val notebookRemote = Note(
            id = 0,
            title = NotePager.NOTEBOOK_TITLE,
            content = NotePager.appendPage("", "遠端舊頁", base + 1_000),
            createdAt = base,
            updatedAt = base + 1_000
        )
        val conflictMerge = NoteSync.mergeNotebook(notebookLocal, notebookRemote, base + 9_000, ZoneOffset.UTC)
        println("筆記本衝突模擬（本機較新、遠端內容不同）：")
        println("  衝突頁追加=${conflictMerge.conflictAdded}、合併後頁數=${conflictMerge.merged?.let { NotePager.pageCount(it.content) }}")
        NotePager.pages(conflictMerge.merged?.content.orEmpty()).forEachIndexed { index, page ->
            println("  第 ${index + 1} 頁：${page.lineSequence().first()}")
        }
        val retryMerge = NoteSync.mergeNotebook(conflictMerge.merged, notebookRemote, base + 10_000, ZoneOffset.UTC)
        println("  上傳失敗後重試再合併：衝突頁追加=${retryMerge.conflictAdded}（應為 false）")
    }

    private fun backup() {
        println("自動備份策略模擬（未加密 JSON 寫入 SAF 資料夾，每 24 小時）：")
        val cases = listOf(
            Triple("已啟用＋已選資料夾", true, "content://com.example.tree/backup"),
            Triple("已啟用＋未選資料夾", true, ""),
            Triple("未啟用＋已選資料夾", false, "content://com.example.tree/backup")
        )
        cases.forEach { (label, enabled, path) ->
            println("  $label：安排背景備份=${AutoBackupPolicy.shouldSchedule(enabled, path)}")
        }
        println("  備份檔名（UTC 2023-11-14 22:13:20）：${AutoBackupPolicy.fileName(1_700_000_000_000L, ZoneOffset.UTC)}")
    }

    private fun schedule(rest: String) {
        val parts = rest.split(Regex("\\s+")).filter { it.isNotBlank() }
        val cron = parts.take(5).joinToString(" ").ifBlank { "0 9 * * *" }
        val count = (parts.getOrNull(5)?.toIntOrNull() ?: 3).coerceIn(1, 10)
        var time = LocalDateTime.of(2026, 12, 16, 21, 0)
        println("cron 「$cron」從 $time 起算的接下來 $count 次執行：")
        repeat(count) { index ->
            val next = CronSchedule.nextRun(cron, time)
            if (next == null) {
                println("  運算式無效")
                return
            }
            println("  ${index + 1}. $next")
            time = next
        }
    }

    private fun printHelp() {
        println(
            """
            可用指令：
              notes add <內容>
              notes edit <頁碼> <內容>
              notes delete <頁碼>
              notes legacy <內容>   （模擬舊版無標記筆記）
              notes list | notes reset
              gif <寬度> <fps> <秒數> [loop|once]
              image <寬> <高> <長邊上限> [品質]
              sync
              backup              （自動備份排程策略與檔名模擬）
              schedule <cron 5 欄位> [次數]
              help | exit
            """.trimIndent()
        )
    }

    fun runScript(script: String) {
        script.split(';', '\n').forEach { line ->
            if (line.isNotBlank()) runLine(line)
        }
    }
}

fun main(args: Array<String>) {
    val simulator = Simulator()
    when {
        args.isEmpty() -> {
            println("Sparck 操作模擬器（純 JVM，不需要模擬器）。輸入 help 看指令，exit 結束。")
            while (true) {
                print("sparck-sim> ")
                System.out.flush()
                val line = readLine() ?: break
                if (!simulator.runLine(line)) break
            }
        }
        args[0] == "--script" -> simulator.runScript(args.drop(1).joinToString(" "))
        else -> simulator.runScript(args.joinToString(" "))
    }
}
