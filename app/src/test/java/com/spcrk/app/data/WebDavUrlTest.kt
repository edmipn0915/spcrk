package com.spcrk.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavUrlTest {

    @Test
    fun `normalize adds exactly one trailing slash`() {
        assertEquals("https://dav.example.com/", WebDavUrl.normalize("https://dav.example.com"))
        assertEquals("https://dav.example.com/", WebDavUrl.normalize("https://dav.example.com/"))
        assertEquals("https://dav.example.com/backups/", WebDavUrl.normalize("https://dav.example.com/backups"))
    }

    @Test
    fun `join appends file name without duplicate slash`() {
        assertEquals(
            "https://dav.example.com/sparck_backup_20261213.spbk",
            WebDavUrl.join("https://dav.example.com", "sparck_backup_20261213.spbk")
        )
        assertEquals(
            "https://dav.example.com/dir/sparck_backup.spbk",
            WebDavUrl.join("https://dav.example.com/dir/", "/sparck_backup.spbk")
        )
    }

    @Test
    fun `only http and https with host are supported`() {
        assertTrue(WebDavUrl.isSupported("https://dav.example.com"))
        assertTrue(WebDavUrl.isSupported("http://192.168.1.5:8080/dav"))
        assertFalse(WebDavUrl.isSupported("ftp://dav.example.com"))
        assertFalse(WebDavUrl.isSupported("https://"))
        assertFalse(WebDavUrl.isSupported(""))
        assertFalse(WebDavUrl.isSupported("not a url"))
    }

    @Test
    fun `http with credentials requires https but plain http without credentials is allowed`() {
        assertTrue(WebDavUrl.requiresHttpsWithAuth("http://192.168.1.5:8080/dav", "alice"))
        assertTrue(WebDavUrl.requiresHttpsWithAuth("http://dav.example.com", "alice", "secret"))
        assertTrue(WebDavUrl.requiresHttpsWithAuth("http://dav.example.com", "", "secret"))
        assertTrue(WebDavUrl.requiresHttpsWithAuth("HTTP://dav.example.com", "alice"))

        assertFalse(WebDavUrl.requiresHttpsWithAuth("http://192.168.1.5:8080/dav", ""))
        assertFalse(WebDavUrl.requiresHttpsWithAuth("http://192.168.1.5:8080/dav", "", ""))
        assertFalse(WebDavUrl.requiresHttpsWithAuth("https://dav.example.com", "alice", "secret"))
        assertFalse(WebDavUrl.requiresHttpsWithAuth("https://dav.example.com", ""))
    }

    @Test
    fun `validate rejects http with credentials with a chinese message`() {
        val error = WebDavUrl.validate("http://dav.example.com", "alice", "secret")
        assertNotNull(error)
        assertTrue(error!!.contains("https://"))
        assertNull(WebDavUrl.validate("http://192.168.1.5:8080", "", ""))
        assertNull(WebDavUrl.validate("https://dav.example.com", "alice", "secret"))
        assertNotNull(WebDavUrl.validate("ftp://dav.example.com", "", ""))
    }

    @Test
    fun `dav propfind success accepts 207 or 2xx with dav header but rejects html login pages`() {
        assertTrue(WebDavUrl.isDavSuccess(207, null))
        assertTrue(WebDavUrl.isDavSuccess(207, "1, 2", "application/xml"))
        assertTrue(WebDavUrl.isDavSuccess(200, "1, 2", "application/xml"))
        assertTrue(WebDavUrl.isDavSuccess(200, "1", null))

        // 200 的 HTML 登入頁（沒有 DAV 標頭，或就算是 HTML 內容）都不算成功。
        assertFalse(WebDavUrl.isDavSuccess(200, null, "text/html; charset=utf-8"))
        assertFalse(WebDavUrl.isDavSuccess(200, "", "text/html"))
        assertFalse(WebDavUrl.isDavSuccess(200, "1", "text/html; charset=UTF-8"))
        assertFalse(WebDavUrl.isDavSuccess(200, null, "application/xml"))
        // 非 2xx 一律失敗，即使有 DAV 標頭（401 等）。
        assertFalse(WebDavUrl.isDavSuccess(401, "1, 2", "application/xml"))
        assertFalse(WebDavUrl.isDavSuccess(404, "1"))
        assertFalse(WebDavUrl.isDavSuccess(500, null))
    }

    @Test
    fun `http failures are described in chinese`() {
        assertTrue(WebDavUrl.describeHttpFailure(401).contains("401"))
        assertTrue(WebDavUrl.describeHttpFailure(401).contains("帳號或密碼"))
        assertTrue(WebDavUrl.describeHttpFailure(404).contains("404"))
        assertTrue(WebDavUrl.describeHttpFailure(200).contains("不是 WebDAV"))
        assertTrue(WebDavUrl.describeHttpFailure(503).contains("503"))
    }

    @Test
    fun `download cap allows exactly 64 mib and rejects anything larger`() {
        val max = WebDavUrl.MAX_DOWNLOAD_BYTES
        assertEquals(64L * 1024 * 1024, max)
        assertFalse(WebDavUrl.exceedsDownloadCap(0L))
        assertFalse(WebDavUrl.exceedsDownloadCap(max))
        assertFalse(WebDavUrl.exceedsDownloadCap(-1L))
        assertTrue(WebDavUrl.exceedsDownloadCap(max + 1))
        assertTrue(WebDavUrl.exceedsDownloadCap(max * 2))
    }
}
