package com.spcrk.app.ai.engine

import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 對應審計發現 F-03 的第二段：引擎 `.so` 被替換後仍可被 `System.load`。
 * 修復後載入前必須通過摘要比對。
 */
class EngineIntegrityTest {

    private val dir = File(System.getProperty("java.io.tmpdir"), "spcrk-engine-integrity-test")
    private val lib = File(dir, "libllamajni.so")

    private fun reset() {
        dir.mkdirs()
        lib.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
    }

    @After
    fun tearDown() {
        lib.delete()
        EngineIntegrity.sidecarFor(lib).delete()
    }

    @Test
    fun `record then verify succeeds`() {
        reset()
        assertTrue(EngineIntegrity.record(lib))
        assertNotNull(EngineIntegrity.sidecarFor(lib).let { if (it.isFile) it.readText() else null })
        assertTrue(EngineIntegrity.verify(lib))
    }

    @Test
    fun `tampered library fails verification`() {
        reset()
        assertTrue(EngineIntegrity.record(lib))
        lib.writeBytes(byteArrayOf(9, 9, 9, 9, 9))
        assertFalse(EngineIntegrity.verify(lib))
    }

    @Test
    fun `missing sidecar fails verification`() {
        reset()
        assertTrue(EngineIntegrity.record(lib))
        EngineIntegrity.sidecarFor(lib).delete()
        assertFalse(EngineIntegrity.verify(lib))
    }

    @Test
    fun `malformed sidecar fails verification`() {
        reset()
        EngineIntegrity.sidecarFor(lib).writeText("not-a-hash")
        assertFalse(EngineIntegrity.verify(lib))
    }

    @Test
    fun `missing library fails verification`() {
        lib.delete()
        assertFalse(EngineIntegrity.verify(lib))
    }

    @Test
    fun `digest is stable across runs`() {
        reset()
        val first = EngineIntegrity.sha256(lib)
        val second = EngineIntegrity.sha256(lib)
        assertNotNull(first)
        assertTrue(first == second)
        assertTrue(first!!.matches(Regex("^[a-f0-9]{64}$")))
    }
}
