package com.spcrk.app.ai.hf

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class HuggingFaceApiTest {

    private val searchBody = """
        [
          {"id":"Qwen/Qwen2.5-0.5B-Instruct-GGUF","downloads":10,"likes":1,"gated":false}
        ]
    """.trimIndent()

    private val detailBody = """
        {"siblings":[{"rfilename":"m-q4_k_m.gguf","size":100},
                     {"rfilename":"m-q8_0.gguf","size":200}]}
    """.trimIndent()

    private class RecordingHttp(
        private val handler: (String) -> HfHttpResponse
    ) : HfHttp {
        val urls = mutableListOf<String>()
        val tokens = mutableListOf<String?>()

        override suspend fun get(url: String, bearerToken: String?): HfHttpResponse {
            urls += url
            tokens += bearerToken
            return handler(url)
        }
    }

    private fun api(
        http: HfHttp,
        endpoint: String = "https://huggingface.co",
        token: String? = null
    ) = HuggingFaceApi(endpoint = { endpoint }, token = { token }, http = http)

    @Test
    fun `search builds the url from the query and parses the page`() = runTest {
        val http = RecordingHttp {
            HfHttpResponse(
                code = 200,
                body = searchBody,
                linkHeader = "<https://huggingface.co/api/models?cursor=a>; rel=\"next\""
            )
        }

        val page = api(http).search(HfSearchQuery(search = "qwen", limit = 7))

        assertEquals(
            "https://huggingface.co/api/models?search=qwen&sort=downloads&direction=-1" +
                "&limit=7&filter=gguf&full=true",
            http.urls.single()
        )
        assertEquals(1, page.repos.size)
        assertEquals("Qwen", page.repos[0].author)
        assertEquals("https://huggingface.co/api/models?cursor=a", page.nextPageUrl)
    }

    @Test
    fun `search follows a paging url verbatim instead of rebuilding it`() = runTest {
        val http = RecordingHttp { HfHttpResponse(200, "[]", null) }

        val page = api(http).search(
            HfSearchQuery(search = "qwen"),
            pageUrl = "https://huggingface.co/api/models?cursor=c2Vjb25k"
        )

        assertEquals("https://huggingface.co/api/models?cursor=c2Vjb25k", http.urls.single())
        assertTrue(page.repos.isEmpty())
        assertNull(page.nextPageUrl)
    }

    @Test
    fun `search reports http failures instead of pretending the list is empty`() = runTest {
        val http = RecordingHttp { HfHttpResponse(403, "forbidden", null) }

        try {
            api(http).search(HfSearchQuery())
            fail("expected HfException")
        } catch (e: HfException) {
            assertEquals(403, e.code)
        }
    }

    @Test
    fun `search reports a transport failure as code zero`() = runTest {
        val http = RecordingHttp { throw IOException("no route to host") }

        try {
            api(http).search(HfSearchQuery())
            fail("expected HfException")
        } catch (e: HfException) {
            assertEquals(0, e.code)
        }
    }

    @Test
    fun `files asks for blob sizes and keeps the gguf entries`() = runTest {
        val http = RecordingHttp { HfHttpResponse(200, detailBody, null) }

        val files = api(http).files("Qwen/Qwen2.5-0.5B-Instruct-GGUF")

        assertEquals(
            "https://huggingface.co/api/models/Qwen/Qwen2.5-0.5B-Instruct-GGUF?blobs=true",
            http.urls.single()
        )
        assertEquals(listOf("m-q4_k_m.gguf", "m-q8_0.gguf"), files.map { it.path })
        assertEquals(100L, files[0].sizeBytes)
    }

    @Test
    fun `passes the configured token to the transport`() = runTest {
        val http = RecordingHttp { HfHttpResponse(200, "[]", null) }

        api(http, token = "hf_secret").search(HfSearchQuery())

        assertEquals("hf_secret", http.tokens.single())
    }

    @Test
    fun `falls back to the official endpoint when none is configured`() = runTest {
        val http = RecordingHttp { HfHttpResponse(200, "[]", null) }

        api(http, endpoint = "  ").search(HfSearchQuery(limit = 3))

        assertTrue(http.urls.single().startsWith("https://huggingface.co/api/models?"))
    }

    @Test
    fun `builds download urls against the configured endpoint`() {
        val http = RecordingHttp { HfHttpResponse(200, "[]", null) }

        assertEquals(
            "https://hf-mirror.com/acme/repo/resolve/main/sub/m.gguf",
            api(http, endpoint = "https://hf-mirror.com")
                .downloadUrl("acme/repo", "sub/m.gguf")
        )
        assertEquals(
            "https://huggingface.co/acme/repo/resolve/main/m.gguf",
            api(http, endpoint = "").downloadUrl("acme/repo", "m.gguf")
        )
        assertTrue(http.urls.isEmpty())
    }

    private val layerPackageDetailBody = """
        {"siblings":[{"rfilename":"README.md"},
                     {"rfilename":"model-package.json","size":8490},
                     {"rfilename":"layers/layer-000.gguf","size":15872736},
                     {"rfilename":"shared/embeddings.gguf","size":133560480}]}
    """.trimIndent()

    private val layerPackageManifest = """
        {"schema_version":1,
         "source_model":{"repo":"unsloth/Qwen3-0.6B-GGUF",
                         "primary_file":"Qwen3-0.6B-Q4_K_M.gguf",
                         "files":[{"path":"Qwen3-0.6B-Q4_K_M.gguf"}]},
         "format":"layer-package","layer_count":28}
    """.trimIndent()

    @Test
    fun `redirects a layer package repo to its original single gguf`() = runTest {
        val http = RecordingHttp { url ->
            if (url.endsWith("/model-package.json")) {
                HfHttpResponse(200, layerPackageManifest, null)
            } else {
                HfHttpResponse(200, layerPackageDetailBody, null)
            }
        }

        val files = api(http).files("meshllm/Qwen3-0.6B-Q4_K_M-layers")

        assertEquals(1, files.size)
        assertEquals("Qwen3-0.6B-Q4_K_M.gguf", files[0].path)
        assertEquals("unsloth/Qwen3-0.6B-GGUF", files[0].sourceRepoId)
        assertEquals(
            "https://huggingface.co/api/models/meshllm/Qwen3-0.6B-Q4_K_M-layers?blobs=true",
            http.urls[0]
        )
        assertEquals(
            "https://huggingface.co/meshllm/Qwen3-0.6B-Q4_K_M-layers/resolve/main/model-package.json",
            http.urls[1]
        )
    }

    @Test
    fun `hides the per layer artifacts when the manifest cannot be read`() = runTest {
        val http = RecordingHttp { url ->
            if (url.endsWith("/model-package.json")) {
                HfHttpResponse(404, "not found", null)
            } else {
                HfHttpResponse(200, layerPackageDetailBody, null)
            }
        }

        assertTrue(api(http).files("meshllm/Qwen3-0.6B-Q4_K_M-layers").isEmpty())
    }

    @Test
    fun `uses a configured mirror for both search and files`() = runTest {
        val http = RecordingHttp { HfHttpResponse(200, "[]", null) }

        api(http, endpoint = "https://hf-mirror.com").search(HfSearchQuery(limit = 1))
        api(http, endpoint = "https://hf-mirror.com").files("a/b")

        assertEquals(
            "https://hf-mirror.com/api/models?sort=downloads&direction=-1&limit=1&filter=gguf&full=true",
            http.urls[0]
        )
        assertEquals("https://hf-mirror.com/api/models/a/b?blobs=true", http.urls[1])
    }
}
