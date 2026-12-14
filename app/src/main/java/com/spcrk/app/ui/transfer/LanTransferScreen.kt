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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.spcrk.app.transfer.LanProtocol
import com.spcrk.app.transfer.NfcPairing
import com.spcrk.app.transfer.PairingInfo

/**
 * 局域網傳輸（接收／發送／網頁下載）。
 *
 * 手動輸入 IP 或按「貼上配對連結」解析 `spcrk://lan?host=..&port=..&code=..`；
 * 發送前可先用「測試連線」（PING/PONG）確認 IP、連接埠與配對碼。
 * NFC 讀寫功能保留在 `NfcPairing`，此精簡版畫面不提供按鈕。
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
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val nfcAdapter = remember(context) { NfcAdapter.getDefaultAdapter(context) }
    var nfcMode by remember { mutableStateOf<NfcMode?>(null) }
    var nfcStatus by remember { mutableStateOf<String?>(null) }

    fun onTagDiscovered(tag: Tag) {
        when (nfcMode) {
            NfcMode.WRITE -> {
                val ip = state.addresses.firstOrNull()?.ip
                if (ip == null) {
                    nfcStatus = "找不到區域網 IP（請先連上 Wi-Fi）"
                } else {
                    val ok = NfcPairing.writeTag(tag, PairingInfo(ip, state.port, state.code))
                    nfcStatus = if (ok) "已寫入 NFC：$ip:${state.port}" else "寫入失敗（標籤不可寫或容量不足）"
                }
                nfcMode = null
            }
            NfcMode.READ -> {
                val parsed = NfcPairing.readTag(tag)
                if (parsed != null) {
                    host = parsed.host
                    port = parsed.port.toString()
                    code = parsed.code
                    nfcStatus = "已讀取：${parsed.host}:${parsed.port}"
                } else {
                    nfcStatus = "標籤裡沒有 Sparck 配對資訊"
                }
                nfcMode = null
            }
            null -> nfcStatus = "請先按寫入或讀取"
        }
    }

    DisposableEffect(activity, nfcAdapter) {
        val main = Handler(Looper.getMainLooper())
        val reader = NfcAdapter.ReaderCallback { tag -> main.post { onTagDiscovered(tag) } }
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
        uri?.let { viewModel.startWebShare(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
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
                Tab(selected = tab == 0, onClick = { tab = 0 }) { Text("接收", Modifier.padding(12.dp)) }
                Tab(selected = tab == 1, onClick = { tab = 1 }) { Text("發送", Modifier.padding(12.dp)) }
                Tab(selected = tab == 2, onClick = { tab = 2 }) { Text("網頁下載", Modifier.padding(12.dp)) }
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
                            Button(onClick = viewModel::startServer) { Text("開始接收") }
                            OutlinedButton(onClick = viewModel::regenerateCode) { Text("換一組碼") }
                        }
                        OutlinedButton(onClick = {
                            state.addresses.firstOrNull()?.let {
                                copy("Sparck 配對連結", PairingInfo(it.ip, state.port, state.code).toUriString())
                            }
                        }) { Text("複製配對連結") }
                        if (nfcAdapter != null) {
                            OutlinedButton(onClick = { nfcMode = NfcMode.WRITE }) {
                                Text("寫入 NFC")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = state.port.toString(),
                        onValueChange = { input ->
                            input.filter { it.isDigit() }.take(5).toIntOrNull()?.let { viewModel.setPort(it) }
                        },
                        label = { Text("接收連接埠（1024–65535，啟動後不可改）") },
                        singleLine = true,
                        enabled = !state.serverRunning && !state.webRunning,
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
                            TextButton(onClick = { nfcMode = NfcMode.READ }) { Text("用 NFC 讀取") }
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

private enum class NfcMode { WRITE, READ }

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
