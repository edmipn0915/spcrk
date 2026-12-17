package com.spcrk.app.ui

import android.content.Intent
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
import com.spcrk.app.worker.AutoBackupPlanner
import com.spcrk.app.worker.WorkResync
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
    // WebDAV 還原時要下載的備份檔名（預設帶入最近一次上傳的檔名，可編輯）。
    var webDavRestoreName by remember { mutableStateOf("") }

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
            // 背景 Worker 之後要能寫入：必須取得持久化讀寫權限。失敗就不要存這個資料夾，
            // 否則會出現「開關是開的、但背景永遠無法寫入」的靜默失效（例如還原自其他裝置的設定）。
            val persisted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }.isSuccess
            if (persisted) {
                settingsStore.setBackupPath(uri.toString())
                // 已開啟自動備份時立即（重新）掛上／更新 auto_backup_daily
                AutoBackupPlanner.sync(context)
                scope.launch { snackbarHostState.showSnackbar(s.backupPathSet) }
            } else {
                scope.launch {
                    snackbarHostState.showSnackbar("此資料夾無法取得長期寫入權限，請改選其他資料夾（例如本機儲存空間）")
                }
            }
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
                // 還原後重新掛上背景工作（排程、保質期提醒、小工具…）。
                runCatching { WorkResync.afterRestore(context) }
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
                            onCheckedChange = { enabled ->
                                settingsStore.setAutoBackup(enabled)
                                if (enabled && backupPath.isBlank()) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("請先選擇備份資料夾，自動備份才會開始")
                                    }
                                } else if (enabled &&
                                    !AutoBackupPlanner.hasPersistedWritePermission(context, backupPath)
                                ) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("此備份資料夾沒有長期寫入權限，請重新選擇資料夾")
                                    }
                                }
                                // 未選資料夾或沒有持久化權限時 sync 會取消 auto_backup_daily
                                AutoBackupPlanner.sync(context)
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "自動備份每 24 小時把「未加密」JSON 備份寫入所選資料夾；需要加密請用「加密備份」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                    if (autoBackup && backupPath.isNotBlank() &&
                        !AutoBackupPlanner.hasPersistedWritePermission(context, backupPath)
                    ) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "此資料夾沒有長期寫入權限（可能來自其他裝置還原的設定），自動備份已暫停；請重新選擇資料夾。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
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
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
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
                            onClick = {
                                // 預設下載最近一次上傳的檔名；使用者仍可在對話框改成其他備份檔名。
                                webDavRestoreName = webDavLastBackup
                                webDavPassphrase = ""
                                webDavMode = "download"
                            },
                            enabled = webDavUrl.isNotBlank()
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
                        "只同步筆記本（標題「筆記」）。流程：下載遠端 → 合併（更新時間較新者勝；兩邊內容不同時，較舊的內容會完整保留成一本「衝突副本」頁，不會被蓋掉）→ 套用本機 → 上傳合併結果；其他筆記不參與同步。使用上方 WebDAV 設定，遠端檔名 ${NoteSyncService.REMOTE_FILE}。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = webDavUrl.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    noteSyncService.upload(webDavUrl, webDavUser, webDavPassword)
                                        .onSuccess { snackbarHostState.showSnackbar("已合併並上傳 $it 則筆記") }
                                        .onFailure { snackbarHostState.showSnackbar("同步上傳失敗：${it.message}") }
                                }
                            }
                        ) { Text("同步（合併後上傳）") }
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = webDavUrl.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    noteSyncService.sync(webDavUrl, webDavUser, webDavPassword)
                                        .onSuccess { plan ->
                                            snackbarHostState.showSnackbar(
                                                "同步完成：新增 ${plan.toInsert.size}、更新 ${plan.toUpdate.size}，已上傳合併結果"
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
                        // 清空後把殘留的排程工作取消/重掛並刷新小工具（與 doRestore 一致）
                        runCatching { WorkResync.afterRestore(context) }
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
        val uploadMode = activeWebDavMode == "upload"
        AlertDialog(
            onDismissRequest = {
                if (!webDavBusy) {
                    webDavMode = null
                    webDavPassphrase = ""
                }
            },
            title = { Text(if (uploadMode) "上傳加密備份到 WebDAV" else "從 WebDAV 還原") },
            text = {
                Column {
                    Text(
                        if (uploadMode) {
                            "備份會先用密碼加密（AES-256-GCM）再上傳；密碼至少 6 個字元，不會儲存。"
                        } else {
                            "輸入要下載的備份檔名與當初加密的密碼；解密成功後會先顯示 10 秒倒數確認，確認後才覆蓋目前資料。"
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (!uploadMode) {
                        OutlinedTextField(
                            value = webDavRestoreName,
                            onValueChange = { webDavRestoreName = it },
                            label = { Text("備份檔名") },
                            placeholder = { Text("sparck_backup_日期_時間.spbk") },
                            singleLine = true,
                            enabled = !webDavBusy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    OutlinedTextField(
                        value = webDavPassphrase,
                        onValueChange = { webDavPassphrase = it },
                        label = { Text("備份密碼") },
                        singleLine = true,
                        enabled = !webDavBusy,
                        visualTransformation = PasswordVisualTransformation(),
                        supportingText = {
                            if (uploadMode && webDavPassphrase.length < 6) {
                                Text("密碼至少 6 個字元")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                val passphraseOk = if (uploadMode) webDavPassphrase.length >= 6 else webDavPassphrase.isNotBlank()
                val fileNameOk = uploadMode || webDavRestoreName.isNotBlank()
                TextButton(
                    enabled = passphraseOk && fileNameOk && !webDavBusy,
                    onClick = {
                        val passphrase = webDavPassphrase
                        val passChars = passphrase.toCharArray()
                        val restoreName = webDavRestoreName.trim()
                        webDavBusy = true
                        scope.launch {
                            try {
                                if (uploadMode) {
                                    val name = backupManager.encryptedBackupFileName()
                                    // 備份序列化與加密都在 IO 執行緒（PBKDF2 15 萬次，不能卡主執行緒）。
                                    val bytes = withContext(Dispatchers.IO) {
                                        val json = backupManager.buildBackupJson()
                                        BackupCipher.encrypt(json, passChars)
                                    }
                                    withContext(Dispatchers.IO) {
                                        webDavClient.upload(
                                            webDavUrl, webDavUser, webDavPassword, name, bytes
                                        ).getOrThrow()
                                    }
                                    settingsStore.setWebDavLastBackup(name)
                                    webDavMode = null
                                    webDavPassphrase = ""
                                    snackbarHostState.showSnackbar("已上傳 $name")
                                } else {
                                    // 下載與解密在 IO 執行緒；解密成功只準備內容，不直接還原。
                                    val json = withContext(Dispatchers.IO) {
                                        val bytes = webDavClient.download(
                                            webDavUrl, webDavUser, webDavPassword, restoreName
                                        ).getOrThrow()
                                        BackupCipher.decrypt(bytes, passChars)
                                    }
                                    pendingRestoreJson = json
                                    webDavMode = null
                                    webDavPassphrase = ""
                                    // 走既有的 10 秒倒數確認 → doRestore（重新載入設定與模型設定）。
                                    showRestoreDialog = true
                                }
                            } catch (t: Throwable) {
                                snackbarHostState.showSnackbar("失敗：${t.message ?: t.javaClass.simpleName}")
                            } finally {
                                passChars.fill('\u0000')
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
