package com.spcrk.app.ui.transfer

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.spcrk.app.transfer.LanPort
import com.spcrk.app.transfer.LanProtocol
import com.spcrk.app.transfer.NfcPairing
import com.spcrk.app.transfer.PairingInfo
import kotlinx.coroutines.delay

/**
 * 局域網傳輸（接收／發送／網頁下載）。
 *
 * 手動輸入 IP 或按「貼上配對連結」解析 `spcrk://lan?host=..&port=..&code=..`；
 * 發送前可先用「測試連線」（PING/PONG）確認 IP、連接埠與配對碼。
 * NFC 讀寫由本畫面的「寫入 NFC」／「用 NFC 讀取」按鈕啟動，30 秒內未感應到標籤會自動取消。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanTransferScreen(
    onBackClick: () -> Unit = {},
    viewModel: LanTransferViewModel = viewModel(
        factory = LanTransferViewModelFactory(LocalContext.current.applicationContext as Application)
    )
) {
    val state by viewModel.uiState.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("45900") }
    var code by remember { mutableStateOf("") }
    // 接收連接埠：畫面上用可自由編輯的文字草稿，按下「開始接收」時才驗證 1024–65535。
    var portDraft by remember { mutableStateOf(state.port.toString()) }
    var portError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val nfcAdapter = remember(context) { NfcAdapter.getDefaultAdapter(context) }
    var nfcMode by remember { mutableStateOf<NfcMode?>(null) }
    var nfcStatus by remember { mutableStateOf<String?>(null) }
    var nfcArmedAt by remember { mutableStateOf(0L) }

    val onTagDiscovered: (Tag) -> Unit = { tag ->
        when (nfcMode) {
            NfcMode.WRITE -> {
                // 先解除模式，避免同一個標籤觸發兩次。
                nfcMode = null
                // 寫入前重新掃描位址，避免 Wi-Fi 切換後寫入舊 IP。
                val addresses = viewModel.refreshAddresses()
                val ip = addresses.firstOrNull()?.ip
                if (ip == null) {
                    nfcStatus = "找不到區域網 IP（請先連上 Wi-Fi）"
                } else {
                    val writePort = state.port
                    val ok = NfcPairing.writeTag(tag, PairingInfo(ip, writePort, state.code))
                    nfcStatus = if (ok) "已寫入 NFC：$ip:$writePort" else "寫入失敗（標籤不可寫或容量不足）"
                }
            }
            NfcMode.READ -> {
                nfcMode = null
                val parsed = NfcPairing.readTag(tag)
                if (parsed != null) {
                    host = parsed.host
                    port = parsed.port.toString()
                    code = parsed.code
                    nfcStatus = "已讀取：${parsed.host}:${parsed.port}"
                } else {
                    nfcStatus = "標籤裡沒有 Sparck 配對資訊"
                }
            }
            null -> nfcStatus = "NFC 讀寫模式未啟用（已取消或逾時），標籤未被讀取或寫入"
        }
    }

    // NFC 回呼來自 ReaderCallback；用 rememberUpdatedState 讓它永遠呼叫最新組態的處理函式。
    val currentOnTagDiscovered by rememberUpdatedState(onTagDiscovered)
    DisposableEffect(activity, nfcAdapter) {
        val main = Handler(Looper.getMainLooper())
        val reader = NfcAdapter.ReaderCallback { tag -> main.post { currentOnTagDiscovered(tag) } }
        if (activity != null && nfcAdapter != null) {
            runCatching {
                nfcAdapter.enableReaderMode(
                    activity,
                    reader,
                    NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                        NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or
                        NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS,
                    null
                )
            }
        }
        onDispose {
            if (activity != null && nfcAdapter != null) {
                runCatching { nfcAdapter.disableReaderMode(activity) }
            }
        }
    }

    // 回到前景時重新整理區域網位址（可能剛連上 Wi-Fi 或切換網路）。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshAddresses()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // NFC 寫入/讀取模式 30 秒後自動取消：避免之後才靠近的標籤被默默寫入或讀取。
    LaunchedEffect(nfcMode, nfcArmedAt) {
        if (nfcMode != null) {
            delay(NFC_ARM_TIMEOUT_MS)
            nfcMode = null
            nfcStatus = "NFC 模式已自動取消（30 秒內未感應到標籤），標籤未被寫入或讀取"
        }
    }

    fun armNfc(mode: NfcMode) {
        nfcMode = mode
        nfcArmedAt = System.currentTimeMillis()
        nfcStatus = if (mode == NfcMode.WRITE) {
            "請將 NFC 標籤靠近手機背面（30 秒內有效）"
        } else {
            "請將 NFC 標籤靠近手機背面讀取（30 秒內有效）"
        }
    }

    // 切換頁籤時取消 NFC 模式，避免在別的分頁時被觸發。
    fun selectTab(index: Int) {
        if (index == tab) return
        if (nfcMode != null) {
            nfcMode = null
            nfcStatus = "已切換頁籤，NFC 模式已取消，標籤未被寫入或讀取"
        }
        tab = index
    }

    fun copy(label: String, value: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, value))
    }

    fun pastePairing() {
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        val text = clip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        val info = text?.let { PairingInfo.parse(it) }
        if (info != null) {
            host = info.host
            port = info.port.toString()
            code = info.code
            viewModel.clearStatus()
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.send(host, port, code, it) }
    }
    val webPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            viewModel.refreshAddresses()
            viewModel.startWebShare(it)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                // NavHost 已套用狀態列 inset；這裡歸零避免雙重留白。
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("局域網傳輸") },
                navigationIcon = {
                    IconButton(onClick = { viewModel.stopServer(); onBackClick() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { selectTab(0) }) { Text("接收", Modifier.padding(12.dp)) }
                Tab(selected = tab == 1, onClick = { selectTab(1) }) { Text("發送", Modifier.padding(12.dp)) }
                Tab(selected = tab == 2, onClick = { selectTab(2) }) { Text("網頁下載", Modifier.padding(12.dp)) }
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (tab == 0) {
                    Text("配對碼（10 位）", style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            state.code.chunked(5).joinToString(" "),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.headlineSmall
                        )
                        TextButton(onClick = { copy("Sparck 配對碼", state.code) }) { Text("複製") }
                    }
                    if (state.addresses.isEmpty()) {
                        Text("找不到區域網 IP（請先連上 Wi-Fi）", color = MaterialTheme.colorScheme.error)
                    } else {
                        state.addresses.forEach { address ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${address.ip}:${state.port}  (${address.interfaceName})",
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { copy("Sparck 位址", "${address.ip}:${state.port}") }) {
                                    Text("複製")
                                }
                            }
                        }
                        Text(
                            "請用 wlan0／ap0 的位址；rmnet／tun 對方連不到。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.serverRunning) {
                            OutlinedButton(onClick = viewModel::stopServer) { Text("停止接收") }
                        } else {
                            Button(onClick = {
                                val parsedPort = LanPort.parse(portDraft)
                                if (parsedPort == null) {
                                    portError = LanPort.INVALID_MESSAGE
                                } else {
                                    portError = null
                                    portDraft = parsedPort.toString()
                                    viewModel.setPort(parsedPort)
                                    viewModel.refreshAddresses()
                                    viewModel.startServer()
                                }
                            }) { Text("開始接收") }
                            OutlinedButton(onClick = viewModel::regenerateCode) { Text("換一組碼") }
                        }
                        OutlinedButton(onClick = {
                            // 複製前重新掃描位址，使用最新的 IP。
                            val addresses = viewModel.refreshAddresses()
                            addresses.firstOrNull()?.let {
                                copy("Sparck 配對連結", PairingInfo(it.ip, state.port, state.code).toUriString())
                            }
                        }) { Text("複製配對連結") }
                        if (nfcAdapter != null) {
                            OutlinedButton(onClick = { armNfc(NfcMode.WRITE) }) {
                                Text("寫入 NFC")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = portDraft,
                        onValueChange = { input ->
                            // 只保留數字、最多 5 位；不拒絕中間輸入（例如先打 8 再補成 8080）。
                            val digits = input.filter { it.isDigit() }.take(5)
                            portDraft = digits
                            portError = null
                            LanPort.parse(digits)?.let { viewModel.setPort(it) }
                        },
                        label = { Text("接收連接埠（1024–65535，啟動後不可改）") },
                        singleLine = true,
                        enabled = !state.serverRunning && !state.webRunning,
                        isError = portError != null,
                        supportingText = {
                            val message = portError
                            if (message != null) {
                                Text(message, color = MaterialTheme.colorScheme.error)
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    nfcStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (state.status.isNotBlank()) Text(state.status, style = MaterialTheme.typography.bodySmall)
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                } else if (tab == 1) {
                    OutlinedTextField(
                        value = host, onValueChange = { host = it },
                        label = { Text("IP 或 IP:連接埠") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = port, onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                        label = { Text("連接埠") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.filter { c -> c.isDigit() }.take(LanProtocol.CODE_LENGTH) },
                        label = { Text("對方的配對碼（10 位）") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { filePicker.launch("*/*") }, enabled = !state.busy) {
                            Text("選擇檔案並傳送")
                        }
                        OutlinedButton(
                            onClick = { viewModel.testConnection(host, port, code) },
                            enabled = !state.testing && !state.busy
                        ) { Text(if (state.testing) "測試中…" else "測試連線") }
                        TextButton(onClick = { pastePairing() }) { Text("貼上配對連結") }
                        if (nfcAdapter != null) {
                            TextButton(onClick = { armNfc(NfcMode.READ) }) { Text("用 NFC 讀取") }
                        }
                    }
                    nfcStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    state.testResult?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (it.startsWith("連線成功")) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error
                        )
                    }
                    if (state.busy) LinearProgressIndicator(progress = state.progress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                    if (state.status.isNotBlank()) Text(state.status, style = MaterialTheme.typography.bodySmall)
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                } else {
                    Text(
                        "手機開 HTTPS 服務；用瀏覽器開啟網址並輸入配對碼，由瀏覽器以 WebCrypto 解密（不會把配對碼送到手機）。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { webPicker.launch("*/*") }, enabled = !state.webRunning) {
                            Text("選擇要分享的檔案")
                        }
                        if (state.webRunning) OutlinedButton(onClick = viewModel::stopWebShare) { Text("停止分享") }
                    }
                    if (state.webRunning) {
                        SelectionContainer {
                            Text(state.webUrl, fontFamily = FontFamily.Monospace)
                        }
                        Text("瀏覽器輸入配對碼：${state.code}", style = MaterialTheme.typography.bodySmall)
                        if (state.webTotal > 0) {
                            LinearProgressIndicator(
                                progress = (state.webServed.toFloat() / state.webTotal).coerceIn(0f, 1f),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("已送 ${state.webServed} / ${state.webTotal} bytes", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    state.webError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.status.isNotBlank()) Text(state.status, style = MaterialTheme.typography.bodySmall)
                    state.receivedName?.let { Text("已收到：$it") }
                    if (state.receivedName != null) {
                        TextButton(onClick = viewModel::shareReceived) { Text("分享收到的檔案") }
                    }
                }
            }
        }
    }
}

private const val NFC_ARM_TIMEOUT_MS = 30_000L

private enum class NfcMode { WRITE, READ }

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
