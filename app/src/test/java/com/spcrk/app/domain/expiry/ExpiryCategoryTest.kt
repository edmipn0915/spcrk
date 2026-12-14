package com.spcrk.app.domain.expiry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ExpiryCategoryTest {

    @Test
    fun `known keys map to categories`() {
        assertEquals(ExpiryCategory.FRIDGE, ExpiryCategory.fromKey("fridge"))
        assertEquals(ExpiryCategory.AC, ExpiryCategory.fromKey("ac"))
        assertEquals(ExpiryCategory.TV, ExpiryCategory.fromKey("tv"))
        assertEquals(ExpiryCategory.WASHER, ExpiryCategory.fromKey("washer"))
        assertEquals(ExpiryCategory.PHONE, ExpiryCategory.fromKey("phone"))
        assertEquals(ExpiryCategory.OTHER, ExpiryCategory.fromKey("other"))
    }

    @Test
    fun `unknown blank or null keys fall back to other`() {
        assertEquals(ExpiryCategory.OTHER, ExpiryCategory.fromKey(null))
        assertEquals(ExpiryCategory.OTHER, ExpiryCategory.fromKey(""))
        assertEquals(ExpiryCategory.OTHER, ExpiryCategory.fromKey("spaceship"))
    }

    @Test
    fun `keys are case and whitespace tolerant`() {
        assertEquals(ExpiryCategory.FRIDGE, ExpiryCategory.fromKey(" FRIDGE "))
    }

    @Test
    fun `every category has a unique key and emoji`() {
        val keys = ExpiryCategory.values().map { it.key }
        assertEquals(keys.size, keys.distinct().size)
        ExpiryCategory.values().forEach { category ->
            assertNotEquals("", category.emoji)
            assertNotEquals("", category.label)
        }
    }

    @Test
    fun `display combines emoji and label`() {
        assertEquals("🧊 冰箱", ExpiryCategory.display("fridge"))
        assertEquals("📦 其他", ExpiryCategory.display("unknown"))
    }
}
