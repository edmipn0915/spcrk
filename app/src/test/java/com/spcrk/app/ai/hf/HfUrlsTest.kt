package com.spcrk.app.ai.hf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HfUrlsTest {

    private val endpoint = "https://huggingface.co"

    @Test
    fun `builds a search url with every filter that was provided`() {
        val url = HfUrls.searchUrl(
            endpoint,
            HfSearchQuery(
                search = "qwen gguf",
                author = "Qwen",
                sort = HfSort.DOWNLOADS,
                descending = true,
                limit = 20
            )
        )

        assertEquals(
            "https://huggingface.co/api/models" +
                "?search=qwen+gguf&author=Qwen&sort=downloads&direction=-1&limit=20&filter=gguf&full=true",
            url
        )
    }

    @Test
    fun `omits search and author when they are blank`() {
        val url = HfUrls.searchUrl(endpoint, HfSearchQuery(limit = 10))

        assertEquals(
            "https://huggingface.co/api/models?sort=downloads&direction=-1&limit=10&filter=gguf&full=true",
            url
        )
    }

    @Test
    fun `omits sort and direction for relevance since it is the server default`() {
        val url = HfUrls.searchUrl(endpoint, HfSearchQuery(sort = HfSort.RELEVANCE, limit = 5))

        assertEquals("https://huggingface.co/api/models?limit=5&filter=gguf&full=true", url)
    }

    @Test
    fun `encodes ascending order as direction 1`() {
        val url = HfUrls.searchUrl(endpoint, HfSearchQuery(descending = false, limit = 5))

        assertEquals(
            "https://huggingface.co/api/models?sort=downloads&direction=1&limit=5&filter=gguf&full=true",
            url
        )
    }

    @Test
    fun `percent encodes characters that are unsafe in a query value`() {
        val url = HfUrls.searchUrl(endpoint, HfSearchQuery(search = "a&b=c"))

        assertEquals(
            "https://huggingface.co/api/models?search=a%26b%3Dc&sort=downloads&direction=-1" +
                "&limit=20&filter=gguf&full=true",
            url
        )
    }

    @Test
    fun `tolerates an endpoint with a trailing slash`() {
        val url = HfUrls.searchUrl("https://hf-mirror.com/", HfSearchQuery(limit = 1))

        assertEquals(
            "https://hf-mirror.com/api/models?sort=downloads&direction=-1&limit=1&filter=gguf&full=true",
            url
        )
    }

    @Test
    fun `requests blob sizes when reading a repo file list`() {
        assertEquals(
            "https://huggingface.co/api/models/Qwen/Qwen2.5-0.5B-Instruct-GGUF?blobs=true",
            HfUrls.detailUrl(endpoint, "Qwen/Qwen2.5-0.5B-Instruct-GGUF")
        )
    }

    @Test
    fun `builds a resolve url that keeps the repo path segments`() {
        assertEquals(
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/" +
                "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            HfUrls.resolveUrl(
                endpoint,
                "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
                "qwen2.5-0.5b-instruct-q4_k_m.gguf"
            )
        )
    }

    @Test
    fun `encodes spaces in a file name but keeps nested folder separators`() {
        assertEquals(
            "https://huggingface.co/acme/repo/resolve/main/sub/dir/my%20model.gguf",
            HfUrls.resolveUrl(endpoint, "acme/repo", "sub/dir/my model.gguf")
        )
    }

    @Test
    fun `honours a mirror endpoint for download urls too`() {
        assertEquals(
            "https://hf-mirror.com/acme/repo/resolve/main/m.gguf",
            HfUrls.resolveUrl("https://hf-mirror.com", "acme/repo", "m.gguf")
        )
    }

    @Test
    fun `picks the next link out of a combined link header`() {
        val header = "<https://huggingface.co/api/models?cursor=a>; rel=\"next\", " +
            "<https://huggingface.co/api/models?cursor=b>; rel=\"prev\""

        assertEquals(
            "https://huggingface.co/api/models?cursor=a",
            HfUrls.nextPageUrl(header, endpoint)
        )
    }

    @Test
    fun `returns null when there is no next link`() {
        assertNull(HfUrls.nextPageUrl("<https://huggingface.co/api/models?cursor=b>; rel=\"prev\"", endpoint))
        assertNull(HfUrls.nextPageUrl(null, endpoint))
        assertNull(HfUrls.nextPageUrl("", endpoint))
    }

    @Test
    fun `resolves a relative next link against the endpoint`() {
        assertEquals(
            "https://huggingface.co/api/models?cursor=a",
            HfUrls.nextPageUrl("</api/models?cursor=a>; rel=\"next\"", endpoint)
        )
    }
}
