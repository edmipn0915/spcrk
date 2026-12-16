package com.spcrk.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.spcrk.app.ui.l10n.appStrings

/**
 * 外部環境依賴設定。
 *
 * Python / Node.js / Ollama / LM Studio 的整合目前**尚未實作**（設定值沒有任何消費者），
 * 因此不提供可編輯欄位、連線測試或模型拉取按鈕，只列出項目並標示「尚未支援」，
 * 避免介面承諾不存在的功能。App 的內建功能不需要這些外部環境。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DependenciesSettingsScreen(
    onBackClick: () -> Unit
) {
    val s = appStrings()

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text(s.dependenciesTitle) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.Default.ArrowBack, contentDescription = s.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "外部環境依賴",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "以下整合尚未實作：無法在 App 內設定路徑、測試連線或拉取模型。" +
                                "App 的內建功能（OCR、PDF 解析、本地模型等）不需要它們。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        UnsupportedDependencyRow(s.pythonEnvironment)
                        UnsupportedDependencyRow(s.nodeJsEnvironment)
                        UnsupportedDependencyRow(s.ollamaLocalModel)
                        UnsupportedDependencyRow(s.lmStudio)
                    }
                }
            }
        }
    }
}

@Composable
private fun UnsupportedDependencyRow(name: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "尚未支援",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
