package com.spcrk.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.spcrk.app.ui.l10n.appStrings

/**
 * 文件處理設定。
 *
 * OCR 與 PDF 引擎在程式內沒有可切換的實作（也沒有任何消費者讀取引擎設定），
 * 因此只保留唯讀說明：OCR 一律使用 ML Kit、PDF 一律使用 PDFBox。
 * 「文件解析」的三個開關同樣沒有接入實際流程，已移除，僅留下說明。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileProcessingSettingsScreen(
    onBackClick: () -> Unit
) {
    val s = appStrings()

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text(s.fileProcessingTitle) },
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
                SettingsSection(title = s.pdfProcessing, icon = Icons.Outlined.PictureAsPdf) {
                    Text(
                        "PDF 解析一律使用 PDFBox（Apache PdfBox）。MuPDF 與系統內建渲染器尚未實作，因此不提供引擎切換。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        s.pdfBoxDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }

            item {
                SettingsSection(title = s.ocrSettings, icon = Icons.Outlined.DocumentScanner) {
                    Text(
                        "OCR 一律使用 Google ML Kit。PaddleOCR 與 Tesseract 尚未實作，因此不提供引擎切換。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        s.mlKitDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }

            item {
                SettingsSection(title = s.documentParsing, icon = Icons.Outlined.Description) {
                    Text(
                        "文件解析由內建流程固定處理，沒有可調整的選項。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }

            item {
                SettingsSection(title = s.fileLimits, icon = Icons.Outlined.DataUsage) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(s.maxFileSize, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                s.maxFileSizeDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                        Text("10 MB", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(s.maxFileCount, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                s.maxFileCountDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                        Text("20", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
