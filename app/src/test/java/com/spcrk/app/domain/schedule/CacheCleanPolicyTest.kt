package com.spcrk.app.domain.schedule

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CacheCleanPolicyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(relative: String, bytes: Int = 1): File {
        val f = File(tmp.root, relative)
        f.parentFile?.mkdirs()
        f.writeBytes(ByteArray(bytes) { 1 })
        return f
    }

    @Test
    fun `whitelist accepts only app-owned cache entries`() {
        assertTrue(CacheCleanPolicy.isCleanable("lan_out_123_photo.jpg"))
        assertTrue(CacheCleanPolicy.isCleanable("web_share_123.bin"))
        assertTrue(CacheCleanPolicy.isCleanable("compress_in_123.img"))
        assertTrue(CacheCleanPolicy.isCleanable("media_out/output.mp4"))
        assertTrue(CacheCleanPolicy.isCleanable("media_out/nested/deep/output.mp4"))
    }

    @Test
    fun `whitelist rejects other feature caches and paths outside the list`() {
        assertFalse(CacheCleanPolicy.isCleanable("downloads/video.mp4"))
        assertFalse(CacheCleanPolicy.isCleanable("downloads"))
        assertFalse(CacheCleanPolicy.isCleanable("media_out")) // 目錄本身不可清除
        assertFalse(CacheCleanPolicy.isCleanable("media_out_extra/a.bin")) // 同前綴的目錄不是 media_out
        assertFalse(CacheCleanPolicy.isCleanable("convert/out.pdf"))
        assertFalse(CacheCleanPolicy.isCleanable("convert_123.txt"))
        assertFalse(CacheCleanPolicy.isCleanable("expiry_x.jpg"))
        assertFalse(CacheCleanPolicy.isCleanable("ocr_photo_1.jpg"))
        assertFalse(CacheCleanPolicy.isCleanable("temp.mcpb"))
        assertFalse(CacheCleanPolicy.isCleanable("lan_out_")) // 只有前綴、沒有內容
        assertFalse(CacheCleanPolicy.isCleanable(""))
        // 路徑穿越／絕對路徑一律拒絕
        assertFalse(CacheCleanPolicy.isCleanable("media_out/../downloads/video.mp4"))
        assertFalse(CacheCleanPolicy.isCleanable("media_out/./a.bin"))
        assertFalse(CacheCleanPolicy.isCleanable("../lan_out_1.bin"))
        assertFalse(CacheCleanPolicy.isCleanable("/lan_out_1.bin"))
        assertFalse(CacheCleanPolicy.isCleanable("media_out/sub/../../x"))
    }

    @Test
    fun `clean removes only whitelisted files and sums deleted bytes`() {
        val lan = file("lan_out_1.bin", 5)
        val web = file("web_share_2.bin", 7)
        val compress = file("compress_in_3.img", 3)
        val mediaFlat = file("media_out/out.mp4", 11)
        val mediaNested = file("media_out/nested/deep.bin", 13)

        // 以下全部不可被刪（其他功能正在使用或非白名單）
        val download = file("downloads/video.mp4", 100)
        val downloadPart = file("downloads/video.mp4.part", 50)
        val convertDir = file("convert/out.pdf", 30)
        val convertFile = file("convert_123.txt", 20)
        val expiryPhoto = file("expiry_x.jpg", 40)
        val ocrPhoto = file("ocr_photo_1.jpg", 60)
        val mcpTemp = file("temp.dxt", 70)
        val dirWithOwnedPrefix = file("lan_out_dir/keep.bin", 80) // 目錄不是檔案，不因前綴被清
        val prefixedDirFile = file("web_share_dir/keep.bin", 90)
        val lookalike = file("media_out_extra/keep.bin", 110)

        val result = CacheCleanPolicy.clean(tmp.root)

        assertEquals(5, result.deletedFiles)
        assertEquals(5L + 7L + 3L + 11L + 13L, result.freedBytes)

        assertFalse(lan.exists())
        assertFalse(web.exists())
        assertFalse(compress.exists())
        assertFalse(mediaFlat.exists())
        assertFalse(mediaNested.exists())
        // media_out/nested 空目錄被清掉，media_out 本身保留
        assertTrue(File(tmp.root, "media_out").isDirectory)
        assertFalse(File(tmp.root, "media_out/nested").exists())

        listOf(
            download, downloadPart, convertDir, convertFile, expiryPhoto, ocrPhoto,
            mcpTemp, dirWithOwnedPrefix, prefixedDirFile, lookalike
        ).forEach { assertTrue("$it must survive", it.exists()) }
    }

    @Test
    fun `clean on empty or missing cache dir is a no-op`() {
        assertEquals(CacheCleanPolicy.CleanResult(0, 0L), CacheCleanPolicy.clean(tmp.root))
        val missing = File(tmp.root, "does_not_exist")
        assertEquals(CacheCleanPolicy.CleanResult(0, 0L), CacheCleanPolicy.clean(missing))
        assertTrue(CacheCleanPolicy.collectCleanableFiles(missing).isEmpty())
    }
}
