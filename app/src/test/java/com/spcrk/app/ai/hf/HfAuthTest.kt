package com.spcrk.app.ai.hf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HfAuthTest {

    private val token = "hf_abc123"

    @Test
    fun `attaches the bearer header for the official host`() {
        assertEquals(
            "Bearer hf_abc123",
            HfAuth.authorizationHeader("https://huggingface.co/api/models?limit=1", token)
        )
    }

    @Test
    fun `never leaks the token to a mirror host`() {
        assertNull(HfAuth.authorizationHeader("https://hf-mirror.com/api/models", token))
        assertNull(HfAuth.authorizationHeader("https://evil.example/huggingface.co", token))
    }

    @Test
    fun `returns null when no token is configured`() {
        assertNull(HfAuth.authorizationHeader("https://huggingface.co/api/models", null))
        assertNull(HfAuth.authorizationHeader("https://huggingface.co/api/models", "   "))
    }

    @Test
    fun `tolerates a port and uppercase host`() {
        assertEquals(
            "Bearer hf_abc123",
            HfAuth.authorizationHeader("https://HuggingFace.co:443/api/models", token)
        )
    }

    @Test
    fun `returns null for a url it cannot parse`() {
        assertNull(HfAuth.authorizationHeader("not a url", token))
        assertNull(HfAuth.authorizationHeader("", token))
    }

    @Test
    fun `does not match a host that merely ends with the official name`() {
        assertNull(HfAuth.authorizationHeader("https://nothuggingface.co/api", token))
    }
}
