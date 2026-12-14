package com.spcrk.app.ai.hf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HfParsingTest {

    private val detailJson = """
        {
          "id": "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
          "siblings": [
            {"rfilename": "README.md"},
            {"rfilename": "config.json"},
            {"rfilename": "qwen2.5-0.5b-instruct-q4_k_m.gguf", "size": 491400032},
            {"rfilename": "qwen2.5-0.5b-instruct-q8_0.gguf", "size": 531000000},
            {"rfilename": "qwen2.5-0.5b-instruct-q4_k_m-00001-of-00002.gguf", "size": 250000000},
            {"rfilename": "qwen2.5-0.5b-instruct-q4_k_m-00002-of-00002.gguf", "size": 241400032},
            {"rfilename": "Qwen2.5-0.5B-Instruct.Q4_K_M.GGUF", "size": 100},
            {"rfilename": "model.safetensors"}
          ]
        }
    """.trimIndent()

    @Test
    fun `keeps only gguf files and drops every shard part`() {
        val files = HfParsing.parseGgufFiles(detailJson)

        assertEquals(
            listOf(
                "Qwen2.5-0.5B-Instruct.Q4_K_M.GGUF",
                "qwen2.5-0.5b-instruct-q4_k_m.gguf",
                "qwen2.5-0.5b-instruct-q8_0.gguf"
            ),
            files.map { it.path }
        )
    }

    @Test
    fun `sorts files by size ascending so the smallest candidates come first`() {
        val files = HfParsing.parseGgufFiles(detailJson)

        assertEquals(listOf(100L, 491400032L, 531000000L), files.map { it.sizeBytes })
    }

    @Test
    fun `treats a missing size as unknown instead of crashing`() {
        val json = """{"siblings":[{"rfilename":"a.gguf"}]}"""

        val files = HfParsing.parseGgufFiles(json)

        assertEquals(1, files.size)
        assertEquals(0L, files[0].sizeBytes)
    }

    @Test
    fun `returns empty list when siblings are absent`() {
        assertTrue(HfParsing.parseGgufFiles("""{"id":"x/y"}""").isEmpty())
    }

    @Test
    fun `detects shard files case insensitively`() {
        assertTrue(HfParsing.isShardedGgufFile("model-00001-of-00003.gguf"))
        assertTrue(HfParsing.isShardedGgufFile("Model-00001-Of-00003.GGUF"))
        assertFalse(HfParsing.isShardedGgufFile("model-q4_k_m.gguf"))
        assertFalse(HfParsing.isShardedGgufFile("model-00001-of-00003.gguf.txt"))
    }

    @Test
    fun `rejects non gguf files`() {
        assertTrue(HfParsing.isGgufFile("model.gguf"))
        assertTrue(HfParsing.isGgufFile("MODEL.GGUF"))
        assertFalse(HfParsing.isGgufFile("model.safetensors"))
        assertFalse(HfParsing.isGgufFile("gguf"))
    }

    private val layerPackageDetail = """
        {
          "siblings": [
            {"rfilename": "README.md"},
            {"rfilename": "model-package.json", "size": 8490},
            {"rfilename": "layers/layer-000.gguf", "size": 15872736},
            {"rfilename": "shared/embeddings.gguf", "size": 133560480}
          ]
        }
    """.trimIndent()

    private val layerPackageManifest = """
        {
          "schema_version": 1,
          "model_id": "unsloth/Qwen3-0.6B-GGUF:Q4_K_M",
          "source_model": {
            "repo": "unsloth/Qwen3-0.6B-GGUF",
            "revision": "main",
            "primary_file": "Qwen3-0.6B-Q4_K_M.gguf",
            "files": [{"path": "Qwen3-0.6B-Q4_K_M.gguf"}]
          },
          "format": "layer-package",
          "layer_count": 28
        }
    """.trimIndent()

    @Test
    fun `flags a repo that ships a layer package manifest`() {
        assertTrue(HfParsing.hasLayerPackage(layerPackageDetail))
        assertFalse(HfParsing.hasLayerPackage(detailJson))
        assertFalse(HfParsing.hasLayerPackage("not json"))
    }

    @Test
    fun `reads the original single gguf out of a layer package manifest`() {
        val file = HfParsing.layerPackageSource(layerPackageManifest)

        assertEquals("Qwen3-0.6B-Q4_K_M.gguf", file?.path)
        assertEquals("unsloth/Qwen3-0.6B-GGUF", file?.sourceRepoId)
    }

    @Test
    fun `falls back to the first listed source file when primary_file is absent`() {
        val json = """{"source_model":{"repo":"acme/m","files":[{"path":"sub/m-q4.gguf"}]}}"""

        assertEquals("sub/m-q4.gguf", HfParsing.layerPackageSource(json)?.path)
    }

    @Test
    fun `gives up on a manifest without a usable source`() {
        assertNull(HfParsing.layerPackageSource("""{"format":"layer-package"}"""))
        assertNull(HfParsing.layerPackageSource("""{"source_model":{"files":[]}}"""))
        assertNull(HfParsing.layerPackageSource("not json"))
    }

    private val searchJson = """
        [
          {
            "id": "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            "downloads": 12345,
            "likes": 67,
            "lastModified": "2025-01-02T03:04:05.000Z",
            "gated": false
          },
          {
            "id": "meta-llama/Llama-3.2-1B-Instruct",
            "downloads": 999,
            "lastModified": "2024-11-11T00:00:00.000Z",
            "gated": true
          },
          {
            "id": "broken-entry"
          }
        ]
    """.trimIndent()

    @Test
    fun `splits repo id into author and name and reads counters`() {
        val repos = HfParsing.parseSearchResults(searchJson)

        val first = repos.first()
        assertEquals("Qwen/Qwen2.5-0.5B-Instruct-GGUF", first.id)
        assertEquals("Qwen", first.author)
        assertEquals("Qwen2.5-0.5B-Instruct-GGUF", first.name)
        assertEquals(12345L, first.downloads)
        assertEquals(67L, first.likes)
        assertFalse(first.gated)
    }

    @Test
    fun `defaults missing likes to zero and keeps gated flag`() {
        val repos = HfParsing.parseSearchResults(searchJson)

        val llama = repos.first { it.id == "meta-llama/Llama-3.2-1B-Instruct" }
        assertEquals(0L, llama.likes)
        assertTrue(llama.gated)
    }

    @Test
    fun `skips entries without a usable repo id`() {
        val repos = HfParsing.parseSearchResults(searchJson)

        assertEquals(2, repos.size)
        assertTrue(repos.none { it.id == "broken-entry" })
    }

    @Test
    fun `uses the whole id as name when there is no author segment`() {
        val repos = HfParsing.parseSearchResults("""[{"id":"solo-model","downloads":1}]""")

        assertEquals("", repos[0].author)
        assertEquals("solo-model", repos[0].name)
    }
}
