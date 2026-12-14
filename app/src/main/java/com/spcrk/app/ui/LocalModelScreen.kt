package com.spcrk.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.spcrk.app.ai.CustomModelSlot
import com.spcrk.app.ai.LocalModelManager
import com.spcrk.app.ai.api.LocalModelInfo
import com.spcrk.app.ai.download.DownloadEvent
import com.spcrk.app.ai.download.ModelMeta
import com.spcrk.app.ai.download.PartialDownload
import com.spcrk.app.ai.engine.LoadFailure
import com.spcrk.app.ui.l10n.AppStrings
import com.spcrk.app.ui.l10n.appStrings
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalModelScreen(
    onBackClick: () -> Unit,
    viewModel: LocalModelViewModel = viewModel(factory = LocalModelViewModelFactory(LocalContext.current.applicationContext as android.app.Application))
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val s = appStrings()
    val deviceSupported = remember { viewModel.isDeviceSupported() }
    val engineFailure by viewModel.engineFailure.collectAsState()

    var engineReady by remember { mutableStateOf(viewModel.isEngineInstalled()) }
    var showInstallDialog by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var installProgress by remember { mutableStateOf(0f) }
    val supported = deviceSupported && engineReady

    LaunchedEffect(deviceSupported, engineReady) {
        if (deviceSupported && !engineReady && !installing) {
            showInstallDialog = true
        }
    }

    LaunchedEffect(engineFailure) {
        when (engineFailure) {
            LoadFailure.INSUFFICIENT_MEMORY -> snackbarHostState.showSnackbar(s.insufficientMemory)
            LoadFailure.UNSUPPORTED_DEVICE -> snackbarHostState.showSnackbar(s.arm32Unsupported)
            else -> Unit
        }
    }

    var selectedTab by remember { mutableStateOf(0) }
    var showImportMenu by remember { mutableStateOf(false) }
    var showUrlDownloadDialog by remember { mutableStateOf(false) }
    var showHfSettings by remember { mutableStateOf(false) }
    var downloadUrl by remember { mutableStateOf("") }
    var downloadFileName by remember { mutableStateOf("") }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            scope.launch {
                val success = viewModel.importLocalFile(it)
                if (success) {
                    snackbarHostState.showSnackbar(s.modelImportSuccess)
                } else {
                    snackbarHostState.showSnackbar(s.modelImportFailed)
                }
            }
        }
    }

    val customSlotPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            scope.launch {
                val success = viewModel.importCustomSlot(it)
                snackbarHostState.showSnackbar(
                    if (success) s.modelImportSuccess else s.modelImportFailed
                )
            }
        }
    }

    fun loadAndUseModel(model: LocalModelInfo) {
        scope.launch {
            val ok = viewModel.loadAndUse(model)
            snackbarHostState.showSnackbar(
                if (ok) "${model.name} ${s.localModelLoaded}" else s.arm32Unsupported
            )
        }
    }

    // 下載在前景服務中執行，狀態由 Store 的 StateFlow / SharedFlow 推回來
    LaunchedEffect(Unit) {
        viewModel.downloadEvents.collect { event ->
            when (event) {
                is DownloadEvent.Finished -> {
                    viewModel.refreshModelsAfterDownload()
                    snackbarHostState.showSnackbar("${event.displayName} ${s.downloadComplete}")
                }
                is DownloadEvent.Cancelled -> {
                    viewModel.refreshModelsAfterDownload()
                    snackbarHostState.showSnackbar(s.cancel)
                }
                is DownloadEvent.Failed -> {
                    viewModel.refreshModelsAfterDownload()
                    snackbarHostState.showSnackbar(
                        downloadErrorText(s, event.errorCode ?: viewModel.lastDownloadError())
                    )
                }
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        // 使用者拒絕時下載照常進行，只是看不到進度通知
    }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun downloadModelById(
        modelId: String,
        url: String,
        fileName: String,
        displayName: String,
        repoId: String = "",
        type: String = ModelMeta.TYPE_UNKNOWN
    ) {
        scope.launch {
            if (viewModel.isModelDownloaded(fileName)) {
                snackbarHostState.showSnackbar(s.modelExists)
                return@launch
            }
            ensureNotificationPermission()
            viewModel.startDownload(modelId, url, fileName, displayName, repoId, type)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text(s.localModelsManagerTitle) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.Default.ArrowBack, contentDescription = s.back)
                    }
                },
                actions = {
                    IconButton(onClick = { showHfSettings = true }) {
                        Icon(Icons.Outlined.Settings, contentDescription = s.settings)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (deviceSupported) {
                Box {
                    FloatingActionButton(
                        onClick = { showImportMenu = true }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = s.addModel)
                    }
                    DropdownMenu(
                        expanded = showImportMenu,
                        onDismissRequest = { showImportMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(s.downloadFromHuggingFace) },
                            onClick = {
                                showImportMenu = false
                                selectedTab = 0
                            },
                            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text(s.pasteUrlDownload) },
                            onClick = {
                                showImportMenu = false
                                downloadUrl = ""
                                downloadFileName = ""
                                showUrlDownloadDialog = true
                            },
                            leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text(s.importLocalGguf) },
                            onClick = {
                                showImportMenu = false
                                filePickerLauncher.launch("*/*")
                            },
                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (!deviceSupported) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Text(
                        text = s.arm32Unsupported,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(s.hfSearchTab) },
                    icon = { Icon(Icons.Outlined.Search, contentDescription = null) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text(s.downloaded) },
                    icon = { Icon(Icons.Outlined.DownloadDone, contentDescription = null) }
                )
            }

            when (selectedTab) {
                0 -> HfSearchTab(
                    customSlot = uiState.customSlot,
                    downloadingIds = uiState.downloadingIds,
                    downloadProgress = uiState.downloadProgress,
                    downloadEnabled = deviceSupported,
                    supported = supported,
                    isDownloaded = { fileName -> viewModel.isModelDownloaded(fileName) },
                    onImportCustom = { customSlotPickerLauncher.launch("*/*") },
                    onLoadAndUse = { loadAndUseModel(it) },
                    onCancelDownload = { modelId -> viewModel.cancelDownload(modelId) },
                    onDownload = { modelId, url, fileName, displayName, repoId ->
                        downloadModelById(modelId, url, fileName, displayName, repoId)
                    }
                )
                else -> DownloadedModelTab(
                    models = uiState.downloadedModels,
                    partials = uiState.partials,
                    customSlot = uiState.customSlot,
                    downloadingIds = uiState.downloadingIds,
                    downloadProgress = uiState.downloadProgress,
                    downloadSpeed = uiState.downloadSpeed,
                    downloadEta = uiState.downloadEta,
                    supported = supported,
                    onLoadAndUse = { loadAndUseModel(it) },
                    onImportCustom = { customSlotPickerLauncher.launch("*/*") },
                    onResume = { partial ->
                        ensureNotificationPermission()
                        viewModel.resumeDownload(partial)
                    },
                    onCancel = { modelId -> viewModel.cancelDownload(modelId) },
                    onDeletePartial = { fileName -> viewModel.deletePartial(fileName) },
                    onDelete = { model ->
                        val fileName = model.filePath.substringAfterLast("/")
                        if (viewModel.deleteModel(fileName)) {
                            scope.launch {
                                snackbarHostState.showSnackbar("${model.name} ${s.deleted}")
                            }
                        }
                    }
                )
            }
        }
    }

    if (showUrlDownloadDialog) {
        UrlDownloadDialog(
            initialUrl = downloadUrl,
            onDismiss = { showUrlDownloadDialog = false },
            onConfirm = { url, fileName ->
                showUrlDownloadDialog = false
                val actualFileName = if (fileName.isBlank()) "downloaded_model.gguf" else fileName
                ensureNotificationPermission()
                viewModel.startDownload(
                    modelId = actualFileName.removeSuffix(".gguf"),
                    url = url,
                    fileName = actualFileName,
                    displayName = actualFileName
                )
            }
        )
    }

    if (showHfSettings) {
        HfSettingsDialog(
            initialEndpoint = viewModel.hfEndpoint(),
            initialToken = viewModel.hfToken(),
            onDismiss = { showHfSettings = false },
            onConfirm = { endpoint, token ->
                showHfSettings = false
                viewModel.setHfEndpoint(endpoint)
                viewModel.setHfToken(token)
            }
        )
    }

    if (showInstallDialog) {
        AlertDialog(
            onDismissRequest = { showInstallDialog = false },
            title = { Text(s.engineInstallTitle) },
            text = { Text(s.engineInstallBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showInstallDialog = false
                        scope.launch {
                            installing = true
                            installProgress = 0f
                            val ok = viewModel.installEngine { p -> installProgress = p }
                            installing = false
                            engineReady = ok
                            snackbarHostState.showSnackbar(
                                if (ok) s.engineInstallDone else s.engineInstallFailed
                            )
                        }
                    }
                ) {
                    Text(s.confirm)
                }
            },
            dismissButton = {
                TextButton(onClick = { showInstallDialog = false }) {
                    Text(s.cancel)
                }
            }
        )
    }

    if (installing) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text(s.engineInstalling) },
            text = {
                Column {
                    LinearProgressIndicator(
                        progress = installProgress,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("${(installProgress * 100).toInt()}%")
                }
            },
            confirmButton = {}
        )
    }
}

@Composable
private fun DownloadedModelTab(
    models: List<LocalModelInfo>,
    partials: List<PartialDownload>,
    customSlot: LocalModelInfo?,
    downloadingIds: Set<String>,
    downloadProgress: Map<String, Float>,
    downloadSpeed: Map<String, Long>,
    downloadEta: Map<String, Long>,
    supported: Boolean,
    onLoadAndUse: (LocalModelInfo) -> Unit,
    onImportCustom: () -> Unit,
    onResume: (PartialDownload) -> Unit,
    onCancel: (String) -> Unit,
    onDeletePartial: (String) -> Unit,
    onDelete: (LocalModelInfo) -> Unit
) {
    val s = appStrings()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        customSlot?.let { slot ->
            item {
                CustomSlotCard(
                    slot = slot,
                    supported = supported,
                    onImport = onImportCustom,
                    onLoadAndUse = onLoadAndUse
                )
            }
        }
        items(partials) { partial ->
            val modelId = partial.meta.modelId
            PartialDownloadCard(
                partial = partial,
                isDownloading = downloadingIds.contains(modelId),
                progress = downloadProgress[modelId] ?: partial.fraction,
                speedBytesPerSec = downloadSpeed[modelId] ?: 0L,
                etaSeconds = downloadEta[modelId] ?: -1L,
                supported = supported,
                onResume = { onResume(partial) },
                onCancel = { onCancel(modelId) },
                onDelete = { onDeletePartial(partial.meta.fileName) }
            )
        }
        if (models.isEmpty()) {
            item {
                Box(modifier = Modifier.fillParentMaxHeight(0.6f)) {
                    EmptyStateView(s.noDownloadedModels)
                }
            }
        } else {
            items(models) { model ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (model.type == "embedding") Icons.Outlined.Schema else Icons.Outlined.Psychology,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(model.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${model.sizeMB} MB · ${if (model.type == "embedding") s.embeddingModel else "LLM"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (model.type != "embedding") {
                            TextButton(
                                onClick = { onLoadAndUse(model) },
                                enabled = supported
                            ) {
                                Text(s.loadAndUse)
                            }
                        }
                        IconButton(onClick = { onDelete(model) }) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = s.delete,
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 專屬模型預留位。永遠釘在清單最上方：
 * status = reserved 時顯示尚未放入與匯入入口；ready 時等同一般模型可直接載入使用。
 * 需要的檔名直接取自 CustomModelSlot.FILE_NAME，改常數即可同步 UI。
 */
@Composable
internal fun CustomSlotCard(
    slot: LocalModelInfo,
    supported: Boolean,
    onImport: () -> Unit,
    onLoadAndUse: (LocalModelInfo) -> Unit
) {
    val s = appStrings()
    val reserved = slot.status == CustomModelSlot.STATUS_RESERVED
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (reserved) {
                MaterialTheme.colorScheme.surfaceVariant
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.BookmarkBorder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(slot.name, style = MaterialTheme.typography.titleMedium)
                        if (reserved) {
                            Spacer(modifier = Modifier.width(8.dp))
                            SuggestionChip(
                                onClick = {},
                                label = {
                                    Text(
                                        s.customSlotReserved,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                modifier = Modifier.height(20.dp)
                            )
                        }
                    }
                    if (reserved) {
                        Text(
                            text = s.customSlotHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "${slot.sizeMB} MB · LLM",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!reserved) {
                    TextButton(
                        onClick = { onLoadAndUse(slot) },
                        enabled = supported
                    ) {
                        Text(s.loadAndUse)
                    }
                }
            }
            if (reserved) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = CustomModelSlot.FILE_NAME,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onImport,
                    enabled = supported
                ) {
                    Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(s.customSlotImport)
                }
            }
        }
    }
}

/**
 * 未完成、可續傳的下載。
 *
 * 閒置時顯示已下載的量並提供「繼續下載」（會以 Range 從現有位置接續，不從 0 重來）；
 * 正在續傳時改顯示即時進度與「取消」，避免對同一個下載同時出現兩種互相矛盾的操作。
 */
@Composable
private fun PartialDownloadCard(
    partial: PartialDownload,
    isDownloading: Boolean,
    progress: Float,
    speedBytesPerSec: Long,
    etaSeconds: Long,
    supported: Boolean,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val s = appStrings()
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = partial.meta.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${formatBytes(partial.bytesDownloaded)} / " +
                            "${formatBytes(partial.meta.totalBytes)} · " +
                            "${(partial.fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!isDownloading) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Outlined.Delete,
                            contentDescription = s.delete,
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = if (isDownloading) progress else partial.fraction,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (isDownloading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = downloadStatusText(s, progress, speedBytesPerSec, etaSeconds),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onCancel) {
                        Text(s.cancel)
                    }
                }
            } else {
                OutlinedButton(onClick = onResume, enabled = supported) {
                    Text(s.resumeDownload)
                }
            }
        }
    }
}

@Composable
internal fun EmptyStateView(message: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun UrlDownloadDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var url by remember { mutableStateOf(initialUrl) }
    var fileName by remember { mutableStateOf("") }
    val s = appStrings()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.downloadModelTitle) },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(s.downloadUrlLabel) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text(s.fileNameOptional) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    s.ggufDownloadHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (url.isNotBlank()) onConfirm(url, fileName) },
                enabled = url.isNotBlank()
            ) {
                Text(s.download)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(s.cancel)
            }
        }
    )
}

/**
 * HuggingFace 端點與 Access Token。
 *
 * Token 只在 host 為 huggingface.co 時才會附上（見 HfAuth），
 * 所以填了也不怕被導到鏡像站或第三方網域時外洩。
 */
@Composable
private fun HfSettingsDialog(
    initialEndpoint: String,
    initialToken: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var endpoint by remember { mutableStateOf(initialEndpoint) }
    var token by remember { mutableStateOf(initialToken) }
    val s = appStrings()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.hfSettingsTitle) },
        text = {
            Column {
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text(s.hfEndpointLabel) },
                    placeholder = { Text("https://huggingface.co") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text(s.hfTokenLabel) },
                    placeholder = { Text("hf_...") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    s.hfSettingsHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(endpoint, token) }) {
                Text(s.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(s.cancel)
            }
        }
    )
}

private fun downloadErrorText(s: AppStrings, code: String?): String = when (code) {
    LocalModelManager.ERROR_INSUFFICIENT_STORAGE -> s.errorInsufficientStorage
    LocalModelManager.ERROR_INCOMPLETE -> s.downloadInterrupted
    else -> s.downloadFailed
}

private fun downloadStatusText(
    s: AppStrings,
    progress: Float,
    speedBytesPerSec: Long,
    etaSeconds: Long
): String {
    val parts = mutableListOf("${(progress * 100).toInt()}%")
    formatSpeed(speedBytesPerSec).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
    formatEta(s, etaSeconds).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
    return parts.joinToString(" · ")
}

private fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return ""
    val mb = bytesPerSec.toDouble() / (1024 * 1024)
    return if (mb >= 1.0) String.format("%.1f MB/s", mb)
    else String.format("%.0f KB/s", bytesPerSec / 1024.0)
}

private fun formatEta(s: AppStrings, etaSeconds: Long): String {
    if (etaSeconds < 0L) return ""
    val text = when {
        etaSeconds >= 3600L -> "${etaSeconds / 3600}h ${(etaSeconds % 3600) / 60}m"
        etaSeconds >= 60L -> "${etaSeconds / 60}m ${etaSeconds % 60}s"
        else -> "${etaSeconds}s"
    }
    return "${s.etaLabel} $text"
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024 * 1024)
    return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0)
    else String.format("%.0f MB", mb)
}
