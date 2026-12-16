package com.spcrk.app.ui.transfer

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.media.MediaConverter
import com.spcrk.app.transfer.LanAddress
import com.spcrk.app.transfer.LanPort
import com.spcrk.app.transfer.LanProtocol
import com.spcrk.app.transfer.LanTransferService
import com.spcrk.app.transfer.SessionGate
import com.spcrk.app.transfer.WebTransferProtocol
import com.spcrk.app.transfer.WebTransferServer
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LanUiState(
    val code: String = LanProtocol.generateCode(),
    val localIps: List<String> = emptyList(),
    val addresses: List<LanAddress> = emptyList(),
    val port: Int = LanProtocol.DEFAULT_PORT,
    val serverRunning: Boolean = false,
    val status: String = "",
    val busy: Boolean = false,
    val progress: Float = 0f,
    val receivedName: String? = null,
    val receivedPath: String? = null,
    val error: String? = null,
    val testing: Boolean = false,
    val testResult: String? = null,
    val webRunning: Boolean = false,
    val webUrl: String = "",
    val webFileName: String = "",
    val webServed: Long = 0L,
    val webTotal: Long = 0L,
    val webError: String? = null
)

class LanTransferViewModel(application: Application) : AndroidViewModel(application) {

    private val service = LanTransferService(application)
    private var handle: LanTransferService.ServerHandle? = null
    private var webServer: WebTransferServer? = null

    /** 接收工作階段的代號閘門：舊工作階段的回呼一律忽略。 */
    private val gate = SessionGate()
    private val sessionLock = Any()
    private var handleToken: Long = 0L

    /** 網頁分享工作階段的代號閘門與鎖（回呼來自 IO 執行緒）。 */
    private val webGate = SessionGate()
    private val webLock = Any()

    private val _uiState = MutableStateFlow(
        run {
            val addresses = service.localAddresses()
            LanUiState(localIps = addresses.map { it.ip }, addresses = addresses)
        }
    )
    val uiState: StateFlow<LanUiState> = _uiState.asStateFlow()

    /** 重新掃描本機區域網 IPv4（Wi-Fi 可能剛連上/切換），並回傳最新清單。 */
    fun refreshAddresses(): List<LanAddress> {
        val addresses = service.localAddresses()
        _uiState.update {
            it.copy(localIps = addresses.map { address -> address.ip }, addresses = addresses)
        }
        return addresses
    }

    fun startServer() {
        refreshAddresses()
        val snapshot = _uiState.value
        val alreadyRunning = synchronized(sessionLock) { handle != null }
        if (alreadyRunning) return
        if (!LanPort.isValid(snapshot.port)) {
            _uiState.update { it.copy(error = LanPort.INVALID_MESSAGE) }
            return
        }

        val token = gate.begin()
        synchronized(sessionLock) { handleToken = token }
        _uiState.update {
            it.copy(serverRunning = true, status = "啟動中…", error = null, receivedName = null, receivedPath = null)
        }

        val started = try {
            service.startServer(
                scope = viewModelScope,
                code = snapshot.code,
                port = snapshot.port,
                onStatus = { message ->
                    synchronized(sessionLock) {
                        if (gate.isActive(token)) _uiState.update { it.copy(status = message) }
                    }
                },
                onFile = { incoming ->
                    synchronized(sessionLock) {
                        if (gate.isActive(token)) {
                            _uiState.update {
                                it.copy(
                                    serverRunning = false,
                                    status = "已收到檔案",
                                    receivedName = incoming.name,
                                    receivedPath = incoming.file.absolutePath
                                )
                            }
                            endSessionLocked(token)
                        }
                    }
                },
                onError = { message ->
                    synchronized(sessionLock) {
                        if (gate.isActive(token)) {
                            _uiState.update { it.copy(serverRunning = false, error = message) }
                            endSessionLocked(token)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            // 同步綁定失敗（例如連接埠被占用）：沒有背景工作階段，直接回報錯誤。
            synchronized(sessionLock) {
                if (gate.isActive(token)) {
                    _uiState.update { it.copy(serverRunning = false, error = t.message ?: "無法啟動接收器") }
                    endSessionLocked(token)
                }
            }
            null
        }

        if (started != null) {
            val keep = synchronized(sessionLock) {
                if (gate.isActive(token) && handleToken == token) {
                    handle = started
                    true
                } else {
                    false
                }
            }
            // 工作階段在 handle 指派前就結束了：停止它，避免留下過期的 handle。
            if (!keep) started.stop()
        }
    }

    /** 必須在持有 [sessionLock] 時呼叫：只清除仍屬於這個 token 的 handle。 */
    private fun endSessionLocked(token: Long) {
        if (handleToken == token) {
            handleToken = 0L
            handle = null
        }
        gate.invalidate()
    }

    fun stopServer() {
        val current: LanTransferService.ServerHandle?
        synchronized(sessionLock) {
            gate.invalidate()
            handleToken = 0L
            current = handle
            handle = null
        }
        current?.stop()
        _uiState.update { it.copy(serverRunning = false, status = "已停止") }
    }

    fun regenerateCode() {
        if (_uiState.value.serverRunning || _uiState.value.webRunning) return
        _uiState.update { it.copy(code = LanProtocol.generateCode()) }
    }

    /** 接收連接埠（1024–65535）；接收中或網頁分享中不可改。 */
    fun setPort(port: Int) {
        val state = _uiState.value
        if (state.serverRunning || state.webRunning) return
        if (!LanPort.isValid(port)) return
        _uiState.update { it.copy(port = port) }
    }

    // ---- 網頁下載（HTTPS + WebCrypto） ----

    fun startWebShare(uri: Uri) {
        refreshAddresses()
        if (_uiState.value.webRunning) return
        val host = _uiState.value.addresses.firstOrNull()?.ip
        if (host == null) {
            _uiState.update { it.copy(webError = "找不到區域網 IP（請先連上 Wi-Fi）") }
            return
        }
        val url = "https://$host:${WebTransferProtocol.DEFAULT_PORT}/"

        synchronized(webLock) {
            if (webServer != null || _uiState.value.webRunning) return
            val token = webGate.begin()
            // 在 onStarted 之前不宣告 webRunning/webUrl：伺服器真的開始監聽後才顯示。
            _uiState.update {
                it.copy(
                    webRunning = false,
                    webUrl = "",
                    webFileName = displayName(uri),
                    webServed = 0L,
                    webTotal = 0L,
                    webError = null
                )
            }
            lateinit var server: WebTransferServer
            server = WebTransferServer(
                context = getApplication(),
                source = uri,
                code = _uiState.value.code,
                scope = viewModelScope,
                onStatus = { message ->
                    synchronized(webLock) {
                        if (webGate.isActive(token)) _uiState.update { it.copy(status = message) }
                    }
                },
                onProgress = { served, total ->
                    synchronized(webLock) {
                        if (webGate.isActive(token)) _uiState.update { it.copy(webServed = served, webTotal = total) }
                    }
                },
                onError = { message ->
                    synchronized(webLock) {
                        if (webGate.isActive(token)) _uiState.update { it.copy(webError = message) }
                    }
                },
                onStarted = {
                    synchronized(webLock) {
                        if (webGate.isActive(token)) _uiState.update { it.copy(webRunning = true, webUrl = url) }
                    }
                },
                onStopped = {
                    synchronized(webLock) {
                        if (webGate.isActive(token)) {
                            if (webServer === server) webServer = null
                            _uiState.update {
                                it.copy(webRunning = false, webUrl = "", webServed = 0L, webTotal = 0L)
                            }
                        }
                    }
                }
            )
            webServer = server
            // start() 只會把工作丟到 IO 執行緒；回呼若要拿 webLock 會等這裡離開 synchronized。
            server.start()
        }
    }

    fun stopWebShare() {
        val current: WebTransferServer?
        synchronized(webLock) {
            webGate.invalidate()
            current = webServer
            webServer = null
            _uiState.update { it.copy(webRunning = false, webUrl = "", webServed = 0L, webTotal = 0L) }
        }
        current?.stop()
    }

    fun send(host: String, portText: String, codeText: String, uri: Uri) {
        if (_uiState.value.busy) return
        val code = LanProtocol.normalizeCode(codeText)
        if (code == null) {
            _uiState.update { it.copy(error = "配對碼必須是 10 位數字") }
            return
        }
        if (host.isBlank()) {
            _uiState.update { it.copy(error = "請輸入對方的 IP") }
            return
        }
        val target = parseTarget(host, portText)
        val name = displayName(uri)

        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, progress = 0f, error = null, status = "連線中…") }
            try {
                val message = service.sendFile(target.host, target.port, code, uri, name) { progress ->
                    _uiState.update { it.copy(progress = progress) }
                }
                _uiState.update { it.copy(busy = false, progress = 1f, status = message) }
            } catch (t: Throwable) {
                _uiState.update { it.copy(busy = false, error = t.message ?: t.javaClass.simpleName) }
            }
        }
    }

    /** 先測 TCP 連線與配對碼，成功才選檔傳送（不用先傳大檔才發現 IP/碼錯）。 */
    fun testConnection(host: String, portText: String, codeText: String) {
        if (_uiState.value.testing) return
        val code = LanProtocol.normalizeCode(codeText)
        if (code == null) {
            _uiState.update { it.copy(testResult = "配對碼必須是 10 位數字") }
            return
        }
        if (host.isBlank()) {
            _uiState.update { it.copy(testResult = "請輸入對方的 IP") }
            return
        }
        val target = parseTarget(host, portText)
        viewModelScope.launch {
            _uiState.update { it.copy(testing = true, testResult = "測試中…") }
            val failure = service.verify(target.host, target.port, code)
            _uiState.update {
                it.copy(
                    testing = false,
                    testResult = failure ?: "連線成功，配對碼正確，可以傳送"
                )
            }
        }
    }

    private data class Target(val host: String, val port: Int)

    /** 允許「192.168.1.23」或「192.168.1.23:45900」兩種輸入。 */
    private fun parseTarget(hostText: String, portText: String): Target {
        val raw = hostText.trim()
        val hostOnly: String
        val portFromHost: Int?
        if (raw.count { it == ':' } == 1 && raw.substringBefore(':').isNotBlank()) {
            hostOnly = raw.substringBefore(':')
            portFromHost = raw.substringAfter(':').toIntOrNull()
        } else {
            hostOnly = raw
            portFromHost = null
        }
        val port = portFromHost
            ?: portText.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: LanProtocol.DEFAULT_PORT
        return Target(hostOnly, port)
    }

    fun shareReceived() {
        val path = _uiState.value.receivedPath ?: return
        val file = File(path)
        if (!file.isFile) return
        runCatching { MediaConverter.share(getApplication(), file, "application/octet-stream") }
            .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
    }

    fun clearStatus() = _uiState.update {
        it.copy(status = "", error = null, receivedName = null, receivedPath = null)
    }

    override fun onCleared() {
        val currentHandle: LanTransferService.ServerHandle?
        synchronized(sessionLock) {
            gate.invalidate()
            handleToken = 0L
            currentHandle = handle
            handle = null
        }
        currentHandle?.stop()

        val currentWeb: WebTransferServer?
        synchronized(webLock) {
            webGate.invalidate()
            currentWeb = webServer
            webServer = null
        }
        currentWeb?.stop()
        super.onCleared()
    }

    private fun displayName(uri: Uri): String {
        val fromResolver = runCatching {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        return fromResolver?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "file.bin"
    }
}

class LanTransferViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(LanTransferViewModel::class.java)) {
            return LanTransferViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
