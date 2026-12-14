package com.spcrk.app.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretPrefPolicyTest {

    @Test
    fun `known secret keys are recognised`() {
        assertTrue(BackupRestorePolicy.isSecretPrefKey("webdav_password"))
        assertTrue(BackupRestorePolicy.isSecretPrefKey("search_api_key"))
    }

    @Test
    fun `dynamic provider api keys are recognised by suffix`() {
        assertTrue(BackupRestorePolicy.isSecretPrefKey("model_abc_apiKey"))
        assertTrue(BackupRestorePolicy.isSecretPrefKey("model_1730000000000_apiKey"))
    }

    @Test
    fun `non secret keys are not flagged`() {
        assertFalse(BackupRestorePolicy.isSecretPrefKey("webdav_url"))
        assertFalse(BackupRestorePolicy.isSecretPrefKey("theme_mode"))
        assertFalse(BackupRestorePolicy.isSecretPrefKey("model_abc_provider"))
        assertFalse(BackupRestorePolicy.isSecretPrefKey("model_abc"))
    }

    @Test
    fun `secrets are never restored from a backup`() {
        assertFalse(BackupRestorePolicy.prefsAllowedForRestore("webdav_password"))
        assertFalse(BackupRestorePolicy.prefsAllowedForRestore("search_api_key"))
        assertFalse(BackupRestorePolicy.prefsAllowedForRestore("model_abc_apiKey"))
        assertTrue(BackupRestorePolicy.prefsAllowedForRestore("webdav_user"))
        assertTrue(BackupRestorePolicy.prefsAllowedForRestore("theme_mode"))
    }
}
