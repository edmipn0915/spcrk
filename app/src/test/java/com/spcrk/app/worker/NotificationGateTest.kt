package com.spcrk.app.worker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationGateTest {

    private fun allowed(
        settingEnabled: Boolean = true,
        systemNotificationsEnabled: Boolean = true,
        permissionGranted: Boolean = true,
        sdkInt: Int = 34
    ): Boolean = NotificationGate.shouldNotify(
        settingEnabled = settingEnabled,
        systemNotificationsEnabled = systemNotificationsEnabled,
        permissionGranted = permissionGranted,
        sdkInt = sdkInt
    )

    @Test
    fun `notifies when setting system and permission all allow`() {
        assertTrue(allowed())
    }

    @Test
    fun `app notification switch off blocks notification`() {
        assertFalse(allowed(settingEnabled = false))
        // 即使系統通知與權限都正常，App 內開關關掉就不發
        assertFalse(allowed(settingEnabled = false, systemNotificationsEnabled = true, permissionGranted = true))
    }

    @Test
    fun `system level notifications disabled blocks notification`() {
        assertFalse(allowed(systemNotificationsEnabled = false))
    }

    @Test
    fun `api 33 and above requires post notifications permission`() {
        assertFalse(allowed(permissionGranted = false, sdkInt = 33))
        assertFalse(allowed(permissionGranted = false, sdkInt = 34))
        assertTrue(allowed(permissionGranted = true, sdkInt = 33))
    }

    @Test
    fun `below api 33 permission flag is not required`() {
        assertTrue(allowed(permissionGranted = false, sdkInt = 32))
        assertTrue(allowed(permissionGranted = false, sdkInt = 26))
    }

    @Test
    fun `below api 33 still respects setting and system switches`() {
        assertFalse(allowed(settingEnabled = false, sdkInt = 32))
        assertFalse(allowed(systemNotificationsEnabled = false, sdkInt = 32))
    }
}
