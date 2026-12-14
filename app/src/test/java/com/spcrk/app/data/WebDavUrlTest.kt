package com.spcrk.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
