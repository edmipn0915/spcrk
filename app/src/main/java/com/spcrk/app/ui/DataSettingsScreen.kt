package com.spcrk.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.spcrk.app.crypto.BackupCipher
import com.spcrk.app.data.WebDavClient
import com.spcrk.app.data.NoteSyncService
import com.spcrk.app.getAppContainer
import com.spcrk.app.ui.l10n.appStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataSettingsScreen(
    onBackClick: () -> Unit
) {
    val context = LocalContext.current
    val s = appStrings()
    val container = getAppContainer(context)
    val settingsStore = container.settingsStore
    val backupManager = container.backupManager
    val modelConfigStore = container.modelConfigStore
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val autoBackup by settingsStore.autoBackupFlow.collectAsState(initial = false)
    val backupPath by settingsStore.backupPathFlow.collectAsState(initial = "")
    val webDavUrl by settingsStore.webDavUrlFlow.collectAsState(initial = "")
    val webDavUser by settingsStore.webDavUserFlow.collectAsState(initial = "")
    val webDavPassword by settingsStore.webDavPasswordFlow.collectAsState(initial = "")
    val webDavLastBackup by settingsStore.webDavLastBackupFlow.collectAsState(initial = "")
    val webDavClient = remember { WebDavClient() }
    val noteSyncService = remember { NoteSyncService(container.repository) }
    var webDavMode by remember { mutableStateOf<String?>(null) }
    var webDavPassphrase by remember { mutableStateOf("") }
    var webDavBusy by remember { mutableStateOf(false) }

    // 待確認的還原內容 / 重置旗標
    var showRestoreDialog by remember { mutableStateOf(false) }
    var showWipeDialog by remember { mutableStateOf(false) }

    // 加密備份（AES-256）：密碼只在本次操作中存在，不落盤
    var exportPassphrase by remember { mutableStateOf<String?>(null) }
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var passphraseInput by remember { mutableStateOf("") }
    var passphraseError by remember { mutableStateOf<String?>(null) }
    var pendingRestoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingRestoreJson by remember { mutableStateOf<String?>(null) }

    // 選備份資料夾（SAF）。backupPath 存的是 tree Uri 字串。
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            settingsStore.setBackupPath(uri.toString())
            scope.launch { snackbarHostState.showSnackbar(s.backupPathSet) }
        }
    }

    // 選單一備份檔（還原）：先讀 bytes；若偵測到加密標頭則先問密碼
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val bytes = withContext(Dispatchers.IO) { backupManager.readBytesFromUri(uri) }
                    if (BackupCipher.isEncrypted(bytes)) {
                        pendingRestoreBytes = bytes
                        passphraseInput = ""
                        passphraseError = null
                        showPassphraseDialog = true
                    } else {
                        pendingRestoreJson = String(bytes, Charsets.UTF_8)
                        showRestoreDialog = true
                    }
                } catch (e: Exception) {
                    snackbarHostState.showSnackbar(s.restoreFail)
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val json = withContext(Dispatchers.IO) { backupManager.buildBackupJson() }
                    val passphrase = exportPassphrase
                    if (passphrase != null) {
                        val bytes = withContext(Dispatchers.IO) {
                            BackupCipher.encrypt(json, passphrase.toCharArray())
                        }
                        withContext(Dispatchers.IO) { backupManager.writeBytesToUri(uri, bytes) }
                    } else {
                        withContext(Dispatchers.IO) { backupManager.writeToUri(uri, json) }
                    }
                    snackbarHostState.showSnackbar(s.backupDone)
                } catch (e: Exception) {
                    snackbarHostState.showSnackbar(s.backupFail)
                } finally {
                    exportPassphrase = null
                }
            }
        }
    }

    fun doRestore(json: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { backupManager.restoreFromJson(json) }
                withContext(Dispatchers.Main) {
                    settingsStore.reload()
                    modelConfigStore.loadConfigs()
                }
                snackbarHostState.showSnackbar(s.restoreDone)
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(s.restoreFail)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text(s.dataTitle) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.Default.ArrowBack, contentDescription = s.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SettingsSection(title = s.backupSettings, icon = Icons.Outlined.Backup) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(s.autoBackup, style = MaterialTheme.typography.titleMedium)
                            Text(
                                s.autoBackupDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                        Switch(
                            checked = autoBackup,
                            onCheckedChange = { settingsStore.setAutoBackup(it) }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { folderPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(s.selectBackupFolder)
                    }
                    if (backupPath.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = backupPath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            maxLines = 2
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(onClick = { exportLauncher.launch(backupManager.backupFileName()) }) {
                            Text(s.backupNow)
                        }
                    }
                }
            }

            item {
                SettingsSection(title = s.importExport, icon = Icons.Outlined.ImportExport) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { filePicker.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.FileOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(s.importData)
                        }
                        OutlinedButton(
                            onClick = { exportLauncher.launch(backupManager.backupFileName()) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.SaveAlt, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(s.exportData)
                        }
                        OutlinedButton(
                            onClick = {
                                passphraseInput = ""
                                passphraseError = null
                                showPassphraseDialog = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Lock, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("加密備份")
                        }
                    }
                }
            }

            item {
                SettingsSection(title = s.webDavStorage, icon = Icons.Outlined.Cloud) {
                    OutlinedTextField(
                        value = webDavUrl,
                        onValueChange = { settingsStore.setWebDavUrl(it) },
                        label = { Text("WebDAV URL") },
                        placeholder = { Text("https://dav.example.com") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = webDavUser,
                        onValueChange = { settingsStore.setWebDavUser(it) },
                        label = { Text(s.username) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = webDavPassword,
                        onValueChange = { settingsStore.setWebDavPassword(it) },
                        label = { Text(s.password) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                webDavClient.testConnection(webDavUrl, webDavUser, webDavPassword)
                                    .onSuccess { snackbarHostState.showSnackbar("連線成功（HTTP $it）") }
                                    .onFailure { snackbarHostState.showSnackbar("連線失敗：${it.message}") }
                            }
                        }) {
                            Text(s.testConnection)
                        }
                        OutlinedButton(
                            onClick = { webDavMode = "upload" },
                            enabled = webDavUrl.isNotBlank()
                        ) { Text("上傳備份") }
                        OutlinedButton(
                            onClick = { webDavMode = "download" },
                            enabled = webDavUrl.isNotBlank() && webDavLastBackup.isNotBlank()
                        ) { Text("還原備份") }
                    }
                    if (webDavLastBackup.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "最近上傳：$webDavLastBackup",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                SettingsSection(title = s.noteSync, icon = Icons.Outlined.Note) {
                    Text(
                        "透過 WebDAV 同步所有筆記（以標題合併、較新的版本優先）。使用上方 WebDAV 設定，遠端檔名 ${NoteSyncService.REMOTE_FILE}。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            enabled = webDavUrl.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    noteSyncService.upload(webDavUrl, webDavUser, webDavPassword)
                                        .onSuccess { snackbarHostState.showSnackbar("已上傳 $it 則筆記") }
                                        .onFailure { snackbarHostState.showSnackbar("上傳失敗：${it.message}") }
                                }
                            }
                        ) { Text("上傳筆記") }
                        OutlinedButton(
                            enabled = webDavUrl.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    noteSyncService.sync(webDavUrl, webDavUser, webDavPassword)
                                        .onSuccess { plan ->
                                            snackbarHostState.showSnackbar(
                                                "同步完成：新增 ${plan.toInsert.size}、更新 ${plan.toUpdate.size}"
                                            )
                                        }
                                        .onFailure { snackbarHostState.showSnackbar("同步失敗：${it.message}") }
                                }
                            }
                        ) { Text("下載並合併") }
                    }
                }
            }

            item {
                SettingsSection(title = s.dataReset, icon = Icons.Outlined.DeleteForever) {
                    Text(
                        text = s.resetDataWarning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { showWipeDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text(s.resetAllData)
                    }
                }
            }
        }
    }

    // 還原警告對話框（10 秒倒數）
    if (showRestoreDialog) {
        CountdownConfirmDialog(
            title = s.restoreWarningTitle,
            body = s.restoreWarningBody,
            confirmLabel = s.restoreData,
            onConfirm = {
                showRestoreDialog = false
                pendingRestoreJson?.let { doRestore(it) }
            },
            onDismiss = { showRestoreDialog = false }
        )
    }

    // 密碼對話框：加密備份（設定密碼）／還原加密備份（輸入密碼）
    if (showPassphraseDialog) {
        val isRestore = pendingRestoreBytes != null
        AlertDialog(
            onDismissRequest = {
                showPassphraseDialog = false
                pendingRestoreBytes = null
            },
            title = { Text(if (isRestore) "輸入備份密碼" else "設定備份密碼（AES-256）") },
            text = {
                Column {
                    OutlinedTextField(
                        value = passphraseInput,
                        onValueChange = { passphraseInput = it },
                        label = { Text("密碼") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        isError = passphraseError != null,
                        modifier = Modifier.fillMaxWidth()
                    )
                    passphraseError?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!isRestore) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "密碼不會被儲存；忘記密碼將無法還原此備份。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pass = passphraseInput
                    if (pass.length < 6) {
                        passphraseError = "至少 6 個字元"
                    } else if (isRestore) {
                        val bytes = pendingRestoreBytes
                        if (bytes != null) {
                            scope.launch {
                                try {
                                    val json = withContext(Dispatchers.IO) {
                                        BackupCipher.decrypt(bytes, pass.toCharArray())
                                    }
                                    pendingRestoreBytes = null
                                    pendingRestoreJson = json
                                    showPassphraseDialog = false
                                    showRestoreDialog = true
                                } catch (e: Exception) {
                                    passphraseError = "密碼錯誤或檔案損毀"
                                }
                            }
                        }
                    } else {
                        exportPassphrase = pass
                        showPassphraseDialog = false
                        exportLauncher.launch(backupManager.encryptedBackupFileName())
                    }
                }) { Text("確定") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPassphraseDialog = false
                    pendingRestoreBytes = null
                }) { Text("取消") }
            }
        )
    }

    // 重置警告對話框（10 秒倒數）
    if (showWipeDialog) {
        CountdownConfirmDialog(
            title = s.resetWarningTitle,
            body = s.resetDataWarning,
            confirmLabel = s.resetAllData,
            isDanger = true,
            onConfirm = {
                showWipeDialog = false
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            container.repository.wipeAllData()
                            settingsStore.wipe()
                            modelConfigStore.wipe()
                        }
                        withContext(Dispatchers.Main) {
                            settingsStore.reload()
                            modelConfigStore.loadConfigs()
                        }
                        snackbarHostState.showSnackbar(s.resetDone)
                    } catch (e: Exception) {
                        snackbarHostState.showSnackbar(s.backupFail)
                    }
                }
            },
            onDismiss = { showWipeDialog = false }
        )
    }
    val activeWebDavMode = webDavMode
    if (activeWebDavMode != null) {
        AlertDialog(
            onDismissRequest = {
                if (!webDavBusy) {
                    webDavMode = null
                    webDavPassphrase = ""
                }
            },
            title = { Text(if (activeWebDavMode == "upload") "上傳加密備份到 WebDAV" else "從 WebDAV 還原") },
            text = {
                Column {
                    Text(
                        if (activeWebDavMode == "upload") {
                            "備份會先用密碼加密（AES-256-GCM）再上傳；密碼不會儲存。"
                        } else {
                            "輸入當初加密備份的密碼，解密後會覆蓋目前資料。"
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = webDavPassphrase,
                        onValueChange = { webDavPassphrase = it },
                        label = { Text("備份密碼") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = webDavPassphrase.isNotBlank() && !webDavBusy,
                    onClick = {
                        val passphrase = webDavPassphrase
                        webDavBusy = true
                        scope.launch {
                            try {
                                if (activeWebDavMode == "upload") {
                                    val bytes = BackupCipher.encrypt(
                                        backupManager.buildBackupJson(),
                                        passphrase.toCharArray()
                                    )
                                    val name = backupManager.encryptedBackupFileName()
                                    webDavClient.upload(
                                        webDavUrl, webDavUser, webDavPassword, name, bytes
                                    ).getOrThrow()
                                    settingsStore.setWebDavLastBackup(name)
                                    snackbarHostState.showSnackbar("已上傳 $name")
                                } else {
                                    val name = webDavLastBackup
                                    val bytes = webDavClient.download(
                                        webDavUrl, webDavUser, webDavPassword, name
                                    ).getOrThrow()
                                    val json = BackupCipher.decrypt(bytes, passphrase.toCharArray())
                                    backupManager.restoreFromJson(json)
                                    snackbarHostState.showSnackbar("已從 $name 還原")
                                }
                                webDavMode = null
                                webDavPassphrase = ""
                            } catch (t: Throwable) {
                                snackbarHostState.showSnackbar("失敗：${t.message ?: t.javaClass.simpleName}")
                            } finally {
                                webDavBusy = false
                            }
                        }
                    }
                ) { Text(if (webDavBusy) "處理中…" else "開始") }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (!webDavBusy) {
                        webDavMode = null
                        webDavPassphrase = ""
                    }
                }) { Text(s.cancel) }
            }
        )
    }
}

/** 通用倒數確認對話框：10 秒後才啟用確認按鈕。 */
@Composable
private fun CountdownConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    isDanger: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    var remaining by remember { mutableIntStateOf(10) }
    val mainColor = if (isDanger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary

    LaunchedEffect(Unit) {
        for (i in 10 downTo 1) {
            remaining = i
            delay(1000)
        }
        remaining = 0
    }

    AlertDialog(
        onDismissRequest = { },
        title = { Text(title) },
        text = {
            Column {
                Text(body)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (remaining > 0) "$confirmLabel ($remaining)" else confirmLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = mainColor
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = remaining == 0) {
                Text(confirmLabel, color = if (isDanger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(com.spcrk.app.ui.l10n.appStrings().cancel)
            }
        }
    )
}
