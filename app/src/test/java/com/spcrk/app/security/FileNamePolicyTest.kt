package com.spcrk.app.security

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 對應審計發現 F-03：模型匯入檔名穿越（CWE-22）。
 *
 * 政策分工：
 *  - [FileNamePolicy.sanitizeModelFileName]：把任意顯示名稱收斂成「不含分隔符的 basename」，
 *    且必須是 `.gguf`；
 *  - [FileNamePolicy.resolveInside]：真正的越界防護（`..`、絕對路徑、符號連結）。
 */
class FileNamePolicyTest {

    @Test
    fun `path-like input is reduced to a safe basename`() {
        val cases = mapOf(
            "sub/../../x.gguf" to "x.gguf",
            "/sdcard/Download/qwen.gguf" to "qwen.gguf",
            "C:\\Windows\\system32\\evil.gguf" to "evil.gguf"
        )
        cases.forEach { (input, expected) ->
            val out = FileNamePolicy.sanitizeModelFileName(input)
            assertEquals("input=$input", expected, out)
            assertFalse("must not contain separators: $out", out!!.contains('/') || out.contains('\\'))
        }
    }

    @Test
    fun `inputs that carry a foreign extension are rejected`() {
        val attacks = listOf(
            "../../shared_prefs/hf_auth.xml",
            "../engine/arm64-v8a/libllamajni.so",
            "..\\..\\databases\\app.db",
            "payload.so",
            "script.sh",
            "no-extension",
            "..",
            "."
        )
        attacks.forEach { assertNull("should reject: $it", FileNamePolicy.sanitizeModelFileName(it)) }
    }

    @Test
    fun `plain gguf names are accepted`() {
        assertEquals("qwen.gguf", FileNamePolicy.sanitizeModelFileName("qwen.gguf"))
        assertEquals("qwen.gguf", FileNamePolicy.sanitizeModelFileName("  qwen.gguf  "))
        assertEquals("模型.gguf", FileNamePolicy.sanitizeModelFileName("模型.gguf"))
    }

    @Test
    fun `control characters are rejected`() {
        assertNull(FileNamePolicy.sanitizeModelFileName("qwen\u0000.gguf"))
        assertNull(FileNamePolicy.sanitizeModelFileName("qwen\n.gguf"))
        assertNull(FileNamePolicy.sanitizeModelFileName("qwen\u007F.gguf"))
    }

    @Test
    fun `oversized names are rejected`() {
        assertNull(FileNamePolicy.sanitizeModelFileName("q".repeat(130) + ".gguf"))
    }

    @Test
    fun `resolveInside stays inside the base directory`() {
        val base = File(System.getProperty("java.io.tmpdir"), "spcrk-file-policy-test")
        base.mkdirs()

        assertEquals(File(base, "a.gguf").canonicalFile, FileNamePolicy.resolveInside(base, "a.gguf"))
        assertNull(FileNamePolicy.resolveInside(base, "../escape.gguf"))
        assertNull(FileNamePolicy.resolveInside(base, "../../shared_prefs/app_settings.xml"))
        assertNull(FileNamePolicy.resolveInside(base, ""))

        if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            assertNull(FileNamePolicy.resolveInside(base, "C:\\Windows\\system32\\evil.gguf"))
        } else {
            assertNull(FileNamePolicy.resolveInside(base, "/etc/passwd"))
        }
    }

    @Test
    fun `resolveInside refuses a symlink that points outside`() {
        val base = File(System.getProperty("java.io.tmpdir"), "spcrk-file-policy-link-test")
        base.mkdirs()
        val outside = File(base.parentFile, "spcrk-outside-target.gguf").apply { writeText("x") }
        val link = File(base, "link.gguf")
        link.delete()
        val created = try {
            java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath())
            true
        } catch (e: Exception) {
            false // Windows 需開發者模式/管理員權限才能建 symlink
        }
        if (!created) {
            assertTrue("symlink not supported on this host (skipped)", true)
            return
        }
        assertNull(FileNamePolicy.resolveInside(base, "link.gguf"))
    }
}
