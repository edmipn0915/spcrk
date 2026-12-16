package com.spcrk.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import com.spcrk.app.data.SettingsStore
import com.spcrk.app.ui.l10n.LocalAppStrings
import com.spcrk.app.ui.navigation.AppNavigation
import com.spcrk.app.ui.theme.VideoDownloaderTheme
import com.spcrk.app.worker.WorkResync

class MainActivity : ComponentActivity() {

    /** 通知／桌面小工具帶進來的保質期項目 id；導航消費後清空。 */
    private var pendingExpiryItemId by mutableStateOf<Long?>(null)

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 只在真正新建 Activity 時讀取 deep link；轉屏/重建（savedInstanceState != null）沿用已消費狀態，
        // 不因 intent 仍帶著 extra 而重新打開編輯器。
        pendingExpiryItemId = if (savedInstanceState == null) intent.expiryItemId() else null

        SettingsStore.initInstance(applicationContext)
        // 啟動時在背景重掛排程任務、保質期提醒與小工具刷新（冪等、不阻塞 UI）
        WorkResync.onAppStart(applicationContext)
        checkAndRequestPermissions()

        setContent {
            val settingsStore = SettingsStore.getInstance()
            val selectedColor by settingsStore.selectedColorFlow.collectAsState(initial = 0xFF00BCD4)
            val fontSize by settingsStore.fontSizeFlow.collectAsState(initial = 14)
            val zoomFactor by settingsStore.zoomFactorFlow.collectAsState(initial = 1.0f)
            val language by settingsStore.languageFlow.collectAsState(initial = "zh")
            val background by settingsStore.backgroundFlow.collectAsState(initial = "bg1")
            val customBackgroundUri by settingsStore.customBackgroundUriFlow.collectAsState(initial = "")

            // 介面縮放：調整整棵 UI 的 Density（含 dp/sp），
            // 與字體大小設置（Typography 縮放）疊加。
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalAppStrings provides com.spcrk.app.ui.l10n.appStringsFor(language),
                LocalDensity provides Density(
                    density = baseDensity.density * zoomFactor,
                    fontScale = baseDensity.fontScale
                )
            ) {
                VideoDownloaderTheme(
                    selectedColor = Color(selectedColor),
                    fontSize = fontSize
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        com.spcrk.app.ui.AppBackground(
                            background = background,
                            customUri = customBackgroundUri
                        )
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            // 背景交由底层 AppBackground 渲染，根 Surface 保持透明
                            color = Color.Transparent
                        ) {
                            AppNavigation(
                                initialExpiryItemId = pendingExpiryItemId,
                                onExpiryLinkConsumed = {
                                    pendingExpiryItemId = null
                                    // 把 deep link extra 從當前 intent 移除，避免轉屏/重建後再次開啟同一項目
                                    clearExpiryExtraFromIntent()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingExpiryItemId = intent.expiryItemId()
    }

    private fun clearExpiryExtraFromIntent() {
        val current = intent
        if (current.hasExtra(EXTRA_EXPIRY_ITEM_ID)) {
            current.removeExtra(EXTRA_EXPIRY_ITEM_ID)
            setIntent(current)
        }
    }

    private fun Intent.expiryItemId(): Long? =
        getLongExtra(EXTRA_EXPIRY_ITEM_ID, -1L).takeIf { it > 0L }

    private fun checkAndRequestPermissions() {
        val permissionsToRequest = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionsToRequest.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }

        if (permissionsToRequest.isNotEmpty()) {
            requestPermissionLauncher.launch(permissionsToRequest.toTypedArray())
        }
    }

    companion object {
        const val EXTRA_EXPIRY_ITEM_ID = "extra_expiry_item_id"
    }
}
