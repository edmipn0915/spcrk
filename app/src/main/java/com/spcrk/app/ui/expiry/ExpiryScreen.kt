package com.spcrk.app.ui.expiry

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.spcrk.app.data.ExpiryItem
import com.spcrk.app.domain.expiry.ExpiryBucket
import com.spcrk.app.domain.expiry.ExpiryCategory
import com.spcrk.app.domain.expiry.ExpiryStatus
import com.spcrk.app.domain.expiry.ExpiryText
import com.spcrk.app.domain.expiry.ParsedExpiry
import com.spcrk.app.domain.expiry.WarrantyMath
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpiryScreen(
    onBackClick: () -> Unit = {},
    focusItemId: Long? = null,
    onFocusConsumed: () -> Unit = {},
    viewModel: ExpiryViewModel = viewModel(
        factory = ExpiryViewModelFactory(LocalContext.current.applicationContext as Application)
    )
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    var showSourceMenu by remember { mutableStateOf(false) }
    var tempPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingDelete by remember { mutableStateOf<ExpiryItem?>(null) }

    LaunchedEffect(Unit) {
        viewModel.observe()
        viewModel.ensureReminderScheduled()
    }

    // 通知/桌面小工具的深連結：資料載入後自動打開該項目（找不到就只留在列表）
    LaunchedEffect(focusItemId, state.loaded) {
        val targetId = focusItemId ?: return@LaunchedEffect
        if (!state.loaded) return@LaunchedEffect
        state.items.firstOrNull { it.id == targetId }?.let { viewModel.openEditor(it) }
        onFocusConsumed()
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.capture(it) }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = tempPhotoUri
        if (success && uri != null) viewModel.capture(uri)
    }

    // 需在 cameraLauncher 之後宣告：區域函式只能引用先宣告的區域變數
    fun startCamera() {
        val file = File(context.cacheDir, "expiry_${UUID.randomUUID()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        tempPhotoUri = uri
        cameraLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera()
        else Toast.makeText(context, "需要相機權限才能拍照", Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("保質期管理", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showSourceMenu = true }) {
                Icon(Icons.Default.Add, contentDescription = "新增")
            }
        }
    ) { padding ->
        when {
            state.ocrRunning -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("辨識中…", style = MaterialTheme.typography.bodyMedium)
                }
            }

            state.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("還沒有保質期項目", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text("拍下包裝上的有效日期，或手動新增", style = MaterialTheme.typography.bodySmall)
                }
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val grouped = state.items.groupBy {
                    ExpiryStatus.bucket(it.expiryEpochDay, state.todayEpochDay)
                }
                listOf(
                    ExpiryBucket.EXPIRED,
                    ExpiryBucket.WITHIN_7,
                    ExpiryBucket.WITHIN_30,
                    ExpiryBucket.LATER
                ).forEach { bucket ->
                    val bucketItems = grouped[bucket].orEmpty()
                    if (bucketItems.isEmpty()) return@forEach
                    item(key = "header-$bucket") {
                        Text(
                            text = "${bucketLabel(bucket)}（${bucketItems.size}）",
                            style = MaterialTheme.typography.titleSmall,
                            color = bucketColor(bucket),
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                        )
                    }
                    items(bucketItems, key = { it.id }) { item ->
                        ExpiryRow(
                            item = item,
                            todayEpochDay = state.todayEpochDay,
                            onClick = { viewModel.openEditor(item) },
                            onDelete = { pendingDelete = item }
                        )
                    }
                }
            }
        }
    }

    if (showSourceMenu) {
        AlertDialog(
            onDismissRequest = { showSourceMenu = false },
            title = { Text("新增保質期項目") },
            text = { Text("要用相機掃描日期，還是手動輸入？") },
            confirmButton = {
                TextButton(onClick = {
                    showSourceMenu = false
                    cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
                }) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("拍照")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showSourceMenu = false
                        galleryLauncher.launch("image/*")
                    }) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("相簿")
                    }
                    TextButton(onClick = {
                        showSourceMenu = false
                        viewModel.startManualEntry()
                    }) { Text("手動") }
                }
            }
        )
    }

    val editorItem = state.editorItem
    if (state.showEditor && editorItem != null) {
        ExpiryEditDialog(
            initial = editorItem,
            candidates = state.candidates,
            error = state.error,
            onDismiss = viewModel::dismissEditor,
            onApplyCandidate = viewModel::applyCandidate,
            onClearError = viewModel::clearError,
            onSave = viewModel::save
        )
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("刪除項目") },
            text = { Text("確定刪除「${item.name}」？") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(item)
                    pendingDelete = null
                }) { Text("刪除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ExpiryRow(
    item: ExpiryItem,
    todayEpochDay: Long,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val left = ExpiryStatus.daysLeft(item.expiryEpochDay, todayEpochDay)
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${ExpiryCategory.fromKey(item.category).emoji} ${item.name}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${ExpiryText.rowSubtitle(item.expiryEpochDay, item.purchaseEpochDay)} · ${leftText(left)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (left < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                val extra = listOf(item.quantity, item.note).filter { it.isNotBlank() }.joinToString(" · ")
                if (extra.isNotBlank()) {
                    Text(extra, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "刪除", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpiryEditDialog(
    initial: ExpiryItem,
    candidates: List<ParsedExpiry>,
    error: String?,
    onDismiss: () -> Unit,
    onApplyCandidate: (ParsedExpiry) -> Unit,
    onClearError: () -> Unit,
    onSave: (ExpiryItem) -> Unit
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var quantity by remember(initial.id) { mutableStateOf(initial.quantity) }
    var note by remember(initial.id) { mutableStateOf(initial.note) }
    var remindDays by remember(initial.id) { mutableStateOf(initial.remindDaysBefore.toString()) }
    var expiryEpochDay by remember(initial.id, initial.expiryEpochDay) { mutableStateOf(initial.expiryEpochDay) }
    var purchaseEpochDay by remember(initial.id) { mutableStateOf(initial.purchaseEpochDay) }
    var warrantyMonths by remember(initial.id) { mutableStateOf(initial.warrantyMonths.toString()) }
    var category by remember(initial.id) { mutableStateOf(initial.category) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showPurchasePicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "新增項目" else "編輯項目") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("品名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showDatePicker = true }) {
                        Icon(Icons.Default.DateRange, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("到期日：${formatEpochDay(expiryEpochDay)}")
                    }
                }
                if (candidates.isNotEmpty()) {
                    Text("OCR 候選日期", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        candidates.take(3).forEach { candidate ->
                            FilterChip(
                                selected = candidate.epochDay == expiryEpochDay,
                                onClick = { onApplyCandidate(candidate) },
                                label = { Text(formatEpochDay(candidate.epochDay)) }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showPurchasePicker = true }) {
                        Text(
                            "購買日期：" + (purchaseEpochDay?.let { formatEpochDay(it) } ?: "未填")
                        )
                    }
                    if (purchaseEpochDay != null) {
                        TextButton(onClick = { purchaseEpochDay = null }) { Text("清除") }
                    }
                }
                OutlinedTextField(
                    value = warrantyMonths,
                    onValueChange = { input -> warrantyMonths = input.filter { it.isDigit() }.take(3) },
                    label = { Text("保固月數（選填，0 = 不推算）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                val computedExpiry = WarrantyMath.expiryFromPurchase(
                    purchaseEpochDay,
                    warrantyMonths.toIntOrNull() ?: 0
                )
                if (computedExpiry != null) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { expiryEpochDay = computedExpiry }) {
                        Text("依購買日推算到期日：${formatEpochDay(computedExpiry)}")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("分類", style = MaterialTheme.typography.labelMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    ExpiryCategory.values().forEach { option ->
                        FilterChip(
                            selected = option.key == category,
                            onClick = { category = option.key },
                            label = { Text("${option.emoji} ${option.label}") }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = remindDays,
                    onValueChange = { input -> remindDays = input.filter { it.isDigit() }.take(3) },
                    label = { Text("提前提醒天數") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = { Text("數量（選填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("備註（選填）") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onClearError()
                onSave(
                    initial.copy(
                        name = name,
                        quantity = quantity,
                        note = note,
                        remindDaysBefore = remindDays.toIntOrNull() ?: 30,
                        expiryEpochDay = expiryEpochDay,
                        purchaseEpochDay = purchaseEpochDay,
                        warrantyMonths = warrantyMonths.toIntOrNull() ?: 0,
                        category = category
                    )
                )
            }) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )

    if (showDatePicker) {
        val initialMillis = expiryEpochDay * 86_400_000L
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { millis ->
                        expiryEpochDay = Instant.ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                    }
                    showDatePicker = false
                }) { Text("確定") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("取消") } }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showPurchasePicker) {
        val initialMillis = (purchaseEpochDay ?: LocalDate.now().toEpochDay()) * 86_400_000L
        val purchasePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showPurchasePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    purchasePickerState.selectedDateMillis?.let { millis ->
                        purchaseEpochDay = Instant.ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                    }
                    showPurchasePicker = false
                }) { Text("確定") }
            },
            dismissButton = { TextButton(onClick = { showPurchasePicker = false }) { Text("取消") } }
        ) {
            DatePicker(state = purchasePickerState)
        }
    }
}

private fun formatEpochDay(epochDay: Long): String =
    LocalDate.ofEpochDay(epochDay).format(DATE_FORMATTER)

private fun leftText(daysLeft: Long): String = when {
    daysLeft < 0 -> "已過期 ${-daysLeft} 天"
    daysLeft == 0L -> "今天到期"
    else -> "剩 $daysLeft 天"
}

private fun bucketLabel(bucket: ExpiryBucket): String = when (bucket) {
    ExpiryBucket.EXPIRED -> "已過期"
    ExpiryBucket.WITHIN_7 -> "7 天內到期"
    ExpiryBucket.WITHIN_30 -> "30 天內到期"
    ExpiryBucket.LATER -> "較晚到期"
}

@Composable
private fun bucketColor(bucket: ExpiryBucket) = when (bucket) {
    ExpiryBucket.EXPIRED -> MaterialTheme.colorScheme.error
    ExpiryBucket.WITHIN_7 -> MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
    ExpiryBucket.WITHIN_30 -> MaterialTheme.colorScheme.primary
    ExpiryBucket.LATER -> MaterialTheme.colorScheme.onSurfaceVariant
}
