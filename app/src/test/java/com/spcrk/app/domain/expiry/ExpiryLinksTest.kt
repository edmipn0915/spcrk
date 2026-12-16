package com.spcrk.app.domain.expiry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ExpiryLinksTest {

    @Test
    fun `item uri embeds the item id`() {
        assertEquals("spcrk://expiry/item/42", ExpiryLinks.itemUri(42L))
        assertEquals("spcrk://expiry/item/1", ExpiryLinks.itemUri(1L))
    }

    @Test
    fun `list uri is stable and has no item id`() {
        assertEquals("spcrk://expiry/list", ExpiryLinks.listUri())
    }

    @Test
    fun `every item uri differs from other items and from the list uri`() {
        // PendingIntent 以 data URI 區分，不同項目/清單入口必須彼此不同才不會互相覆蓋
        assertNotEquals(ExpiryLinks.itemUri(1L), ExpiryLinks.itemUri(2L))
        assertNotEquals(ExpiryLinks.itemUri(1L), ExpiryLinks.listUri())
        assertEquals(ExpiryLinks.itemUri(7L), ExpiryLinks.itemUri(7L))
    }
}
