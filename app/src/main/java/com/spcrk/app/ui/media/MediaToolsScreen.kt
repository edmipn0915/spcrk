package com.spcrk.app.ui.media

import android.Manifest
import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * 媒體工具：影片→音訊（M4A）、影片→GIF、圖片壓縮。
 *
 * 全部在本機完成、無網路、無第三方依賴；可調尺寸／品質／fps／長度，
 * 輸出可分享或另存到裝置（Pictures/Sparck、Music/Sparck）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaToolsScreen(
    onBackClick: () -> Unit = {},
    viewModel: MediaToolsViewModel = viewModel(
        factory = MediaToolsViewModelFactory(LocalContext.current.applicationContext as Application)
    )
) {
    val state by viewModel.uiState.collectAsState()

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.extractAudio(it) }
    }
    val gifPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.videoToGif(it) }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.compressImage(it) }
    }
    // API 26–28 儲存到公共目錄需要 WRITE_EXTERNAL_STORAGE：按下儲存時才請求，授權後自動重試。
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.saveLast()
        } else {
            viewModel.reportSavePermissionDenied()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("媒體工具") },
                navigationIcon = {
                    IconButton(onClick = onBackClick) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") }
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
            item {
                ToolCard(
                    title = "影片 → 音訊（M4A）",
                    description = "直接抽出 AAC 音軌，不失真、速度最快。\n" +
                        "注意：Android 沒有系統 MP3 編碼器；非 AAC 音軌（Opus/Vorbis…）不支援。",
                    buttonLabel = "選擇影片",
                    enabled = !state.busy,
                    onClick = { audioPicker.launch("video/*") }
                )
            }
            item {
                ToolCard(
                    title = "影片 → GIF",
                    description = "擷取前段影片製成 GIF，會依影片方向自動轉正；照片類內容會有輕微色階。",
                    buttonLabel = "選擇影片",
                    enabled = !state.busy,
                    onClick = { gifPicker.launch("video/*") }
                ) {
                    OptionRow(
                        label = "長邊上限",
                        options = listOf(240, 360, 480, 640),
                        selected = state.gifWidth,
                        suffix = "px",
                        enabled = !state.busy,
                        onSelect = viewModel::setGifWidth
                    )
                    OptionRow(
                        label = "影格率",
                        options = listOf(3, 5, 8, 10),
                        selected = state.gifFps,
                        suffix = "fps",
                        enabled = !state.busy,
                        onSelect = viewModel::setGifFps
                    )
                    OptionRow(
                        label = "最長",
                        options = listOf(5, 10, 15, 30),
                        selected = state.gifMaxSeconds,
                        suffix = "秒",
                        enabled = !state.busy,
                        onSelect = viewModel::setGifMaxSeconds
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "循環播放",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = state.gifLoop,
                            onCheckedChange = { if (!state.busy) viewModel.setGifLoop(it) },
                            enabled = !state.busy
                        )
                    }
                }
            }
            item {
                ToolCard(
                    title = "圖片壓縮",
                    description = "縮到指定長邊重新編碼，會依 EXIF Orientation 自動轉正（其餘 EXIF 中繼資料不保留）；" +
                        "JPEG 透明背景填白，可選 JPEG 或 PNG。",
                    buttonLabel = "選擇圖片",
                    enabled = !state.busy,
                    onClick = { imagePicker.launch("image/*") }
                ) {
                    OptionRow(
                        label = "長邊上限",
                        options = listOf(1080, 1600, 2560, 4096),
                        selected = state.imageMaxDimension,
                        suffix = "px",
                        enabled = !state.busy,
                        onSelect = viewModel::setImageMaxDimension
                    )
                    OptionRow(
                        label = "JPEG 品質",
                        options = listOf(60, 75, 80, 85, 95),
                        selected = state.imageQuality,
                        suffix = "",
                        enabled = !state.busy && state.imageFormat == "jpg",
                        onSelect = viewModel::setImageQuality
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("格式", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("jpg" to "JPEG（有損）", "png" to "PNG（無損）").forEach { (id, label) ->
                            FilterChip(
                                selected = state.imageFormat == id,
                                onClick = { if (!state.busy) viewModel.setImageFormat(id) },
                                enabled = !state.busy,
                                label = { Text(label, style = MaterialTheme.typography.bodySmall) }
                            )
                        }
                    }
                }
            }

            if (state.busy) {
                item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        LinearProgressIndicator(
                            progress = state.progress.coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("處理中… ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            state.message?.let { message ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Text(message, style = MaterialTheme.typography.bodyMedium)
                            Spacer(modifier = Modifier.height(4.dp))
                            state.outputPath?.let { path ->
                                Text(
                                    path.substringAfterLast('/'),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = viewModel::shareLast, enabled = state.outputPath != null) {
                                    Text("分享")
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (viewModel.needsLegacyStoragePermission()) {
                                            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                        } else {
                                            viewModel.saveLast()
                                        }
                                    },
                                    enabled = state.outputPath != null && !state.saving
                                ) { Text(if (state.saving) "儲存中…" else "儲存到裝置") }
                                TextButton(onClick = viewModel::clear) { Text("清除") }
                            }
                            state.savedMessage?.let { saved ->
                                Spacer(Modifier.height(4.dp))
                                Text(saved, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }

            state.error?.let { error ->
                item {
                    Text(
                        "失敗：$error",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolCard(
    title: String,
    description: String,
    buttonLabel: String,
    enabled: Boolean,
    onClick: () -> Unit,
    controls: @Composable ColumnScope.() -> Unit = {}
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            controls()
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = onClick, enabled = enabled) { Text(buttonLabel) }
            }
        }
    }
}

@Composable
private fun OptionRow(
    label: String,
    options: List<Int>,
    selected: Int,
    suffix: String,
    enabled: Boolean,
    onSelect: (Int) -> Unit
) {
    Spacer(Modifier.height(8.dp))
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { value ->
            FilterChip(
                selected = selected == value,
                onClick = { if (enabled) onSelect(value) },
                enabled = enabled,
                label = { Text("$value$suffix", style = MaterialTheme.typography.bodySmall) }
            )
        }
    }
}
