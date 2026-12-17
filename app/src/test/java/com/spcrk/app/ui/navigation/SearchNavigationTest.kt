package com.spcrk.app.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 搜尋結果導航參數（純邏輯）測試：不依賴 Android / Compose runtime。
 */
class SearchNavigationTest {

    @Test
    fun `chat route without conversation id stays on the base route`() {
        assertEquals("chat", Screen.Chat.route)
        assertEquals("chat", Screen.Chat.routeFor(null))
        assertEquals("chat", Screen.Chat.routeFor(""))
        assertEquals("chat", Screen.Chat.routeFor("   "))
    }

    @Test
    fun `chat route carries conversation id`() {
        val convId = "3f2b1c9e-8d7a-4b6c-9e1f-0a1b2c3d4e5f"
        assertEquals("chat?convId=$convId", Screen.Chat.routeFor(convId))
    }

    @Test
    fun `chat route percent-encodes reserved characters`() {
        assertEquals("chat?convId=a%20b%2Fc%3Fd%26e", Screen.Chat.routeFor("a b/c?d&e"))
    }

    @Test
    fun `history route carries id and omits absent id`() {
        assertEquals("history", Screen.History.route)
        assertEquals("history", Screen.History.routeFor(null))
        assertEquals("history?historyId=42", Screen.History.routeFor(42L))
    }

    @Test
    fun `route patterns match the helpers`() {
        assertEquals("chat?convId={convId}", Screen.Chat.ROUTE_PATTERN)
        assertEquals("history?historyId={historyId}", Screen.History.ROUTE_PATTERN)
    }

    @Test
    fun `base route strips query so tab matching works for parameterized top-level routes`() {
        assertEquals("chat", Screen.baseRouteOf("chat?convId={convId}"))
        assertEquals("history", Screen.baseRouteOf("history?historyId={historyId}"))
        assertEquals("home", Screen.baseRouteOf("home"))
        assertEquals("", Screen.baseRouteOf(null))
    }
}
