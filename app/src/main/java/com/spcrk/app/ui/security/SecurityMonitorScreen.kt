package com.spcrk.app.ui.security

import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.spcrk.app.domain.security.AdbCommands
import com.spcrk.app.domain.security.SensitivePermissions
import com.spcrk.app.domain.security.UsageRanking

/**
 * 安全監控：使用時間、自啟動、敏感權限統計、網路用量與裝置管理員狀態。
 *
 * 邊界（UI 也寫明）：只做可觀測與引導，**不**攔截其他 App、不修改套件、不 root。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityMonitorScreen(
    onBackClick: () -> Unit = {},
    viewModel: SecurityMonitorViewModel = viewModel(
        factory = SecurityMonitorViewModelFactory(LocalContext.current.applicationContext as Application)
    )
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var copied by remember { mutableStateOf<String?>(null) }

    fun copy(label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        copied = label
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("安全監控") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    IconButton(onClick = viewModel::refresh) { Icon(Icons.Default.Refresh, contentDescription = "重新整理") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.loading) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            }

            item {
                SectionCard("授權狀態") {
                    StatusRow("使用狀況存取", state.usageAccessGranted)
                    if (!state.usageAccessGranted) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Android 沒有 API 可以自己取得這個權限；請用 ADB 執行一次：",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            AdbCommands.grantUsageAccess(context.packageName),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(onClick = {
                            copy("ADB 授權指令", AdbCommands.grantUsageAccess(context.packageName))
                        }) { Text("複製指令") }
                    }
                    Spacer(Modifier.height(8.dp))
                    StatusRow("裝置管理員", state.deviceAdminActive)
                    if (!state.deviceAdminActive) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(onClick = {
                            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, viewModel.adminComponentName())
                                putExtra(
                                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                                    "啟用後可用來防止未授權解除安裝；Sparck 不會讀取你的個人資料。"
                                )
                            }
                            runCatching { context.startActivity(intent) }
                        }) { Text("啟用裝置管理員") }
                    }
                    copied?.let { label ->
                        Spacer(Modifier.height(6.dp))
                        Text("已複製：$label", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            item {
                SectionCard("今日使用時間前 ${state.usage.size} 名") {
                    if (state.usage.isEmpty()) {
                        Text(
                            if (state.usageAccessGranted) "沒有資料" else "需要「使用狀況存取」授權後才有資料",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        state.usage.forEach { entry ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Text(UsageRanking.formatDuration(entry.totalTimeMs), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            item {
                SectionCard("自啟動 App（BOOT_COMPLETED）") {
                    if (state.bootApps.isEmpty()) {
                        Text(
                            "查不到（可能未授予套件可見性權限，或系統限制）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text("共 ${state.bootApps.size} 個", style = MaterialTheme.typography.bodySmall)
                        state.bootApps.take(15).forEach { app ->
                            Text("· $app", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            item {
                SectionCard("敏感權限統計（持有 App 數）") {
                    if (state.permissions.isEmpty()) {
                        Text("沒有資料（需要套件可見性）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        state.permissions.forEach { usage ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(SensitivePermissions.shortName(usage.permission), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Text("${usage.appCount} 個 App", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            item {
                SectionCard("今日 Wi-Fi 網路用量") {
                    if (state.network.isEmpty()) {
                        Text(
                            "沒有資料（需要「使用狀況存取」授權；僅顯示 Wi-Fi）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        state.network.forEach { entry ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(entry.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                Text(
                                    "↓${UsageRanking.formatBytes(entry.receivedBytes)} ↑${UsageRanking.formatBytes(entry.transmittedBytes)}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }

            state.error?.let { error ->
                item { Text("讀取失敗：$error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }

            item {
                Text(
                    "說明：這裡只做「可觀測性」——顯示用量、自啟動、權限統計與管理員狀態。" +
                        "Sparck 不會攔截其他 App 的網路內容、不會修改任何套件、也不需要 root。" +
                        "Android 11+ 對套件可見性有限制，某些清單可能不完整。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun StatusRow(label: String, granted: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(
            if (granted) "已授權" else "未授權",
            color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelMedium
        )
    }
}
