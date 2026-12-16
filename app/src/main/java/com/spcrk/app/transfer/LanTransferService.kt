package com.spcrk.app.transfer

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 局域網傳輸的 Android 端（TCP + [LanProtocol]）。
 *
 * 只用已存在的 `INTERNET` 權限，**不需要**額外權限、不需要 mDNS（自動發現留待後續）。
 * 所有 frame 都由配對碼派生的 AES-256-GCM 金鑰加密；碼不對時第一個 frame 就失敗。
 */
class LanTransferService(private val context: Context) {

    data class IncomingFile(val name: String, val size: Long, val file: File)

    /** 本機可用的 IPv4，依「Wi-Fi + 私有網段」優先排序（給使用者複製到另一端）。 */
    fun localAddresses(): List<LanAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { iface ->
                iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    .mapNotNull { it.hostAddress?.takeIf { ip -> ip.isNotBlank() } }
                    .map { ip -> LanAddress(iface.name, ip) }
            }
    }.getOrDefault(emptyList()).let(LanAddressSelector::sort)

    /** 只回 IP 字串（NFC／網頁／既有呼叫端）。 */
    fun localIpv4Addresses(): List<String> = localAddresses().map { it.ip }

    fun transfersDir(): File = File(context.filesDir, TRANSFERS_DIR).apply { mkdirs() }

    /**
     * 啟動接收器；**可重試連線**：配對碼打錯、對方中途取消都不會讓接收器退出，
     * 只有在成功收到檔案、逾時或使用者停止時才結束。
     *
     * ServerSocket 在呼叫端執行緒**同步綁定**：連接埠被占用等綁定錯誤會立刻以例外丟出，
     * 不會出現「回呼先跑、handle 還沒指派」的競爭。
     */
    fun startServer(
        scope: CoroutineScope,
        code: String,
        port: Int = LanProtocol.DEFAULT_PORT,
        timeoutMs: Int = 5 * 60_000,
        onStatus: (String) -> Unit,
        onFile: (IncomingFile) -> Unit,
        onError: (String) -> Unit
    ): ServerHandle {
        val server = ServerSocket()
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(port))
            // accept 的逾時只決定「多常回來檢查一次總期限」，不是整體逾時
            server.soTimeout = ACCEPT_POLL_MS
        } catch (t: Throwable) {
            runCatching { server.close() }
            throw IllegalStateException("無法啟動接收器：${friendlyError(t)}", t)
        }

        val handle = ServerHandle(port)
        handle.socket = server
        handle.job = scope.launch(Dispatchers.IO) {
            var lastError: String? = null
            try {
                onStatus("等待對方連線（${timeoutMs / 60_000} 分鐘內可重試）…")
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline && isActive) {
                    val client = try {
                        server.accept()
                    } catch (timeout: java.net.SocketTimeoutException) {
                        continue
                    }
                    // 追蹤目前連線中的 client：stop() 會一併關閉它，讓阻塞的讀取立刻解除。
                    if (!isActive || !handle.attachClient(client)) {
                        runCatching { client.close() }
                        break
                    }
                    try {
                        client.use { socket ->
                            socket.soTimeout = CLIENT_READ_TIMEOUT_MS
                            try {
                                val result = handleConnection(socket, code, onStatus)
                                if (result != null) {
                                    if (isActive) onFile(result)
                                    return@launch
                                }
                                // PING：已回 PONG，繼續等真正的檔案
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (t: Throwable) {
                                // 停止時被關閉的 socket 會丟出 SocketException；不要當成傳輸錯誤。
                                if (!isActive) throw kotlinx.coroutines.CancellationException("已停止")
                                lastError = friendlyError(t)
                                onStatus("這次連線沒完成：${lastError}；仍在等待…")
                            }
                        }
                    } finally {
                        handle.detachClient(client)
                    }
                }
                if (isActive) onError(lastError ?: "等待逾時，沒有完成任何傳輸")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                onStatus("已停止")
            } catch (t: Throwable) {
                if (!isActive) onStatus("已停止") else onError(friendlyError(t))
            } finally {
                handle.closeQuietly()
            }
        }
        return handle
    }

    /** 連線測試：回傳 null 表示 IP／連接埠／配對碼都正確；否則回中文錯誤。 */
    suspend fun verify(host: String, port: Int, code: String, timeoutMs: Int = 4000): String? =
        withContext(Dispatchers.IO) {
            try {
                val key = LanProtocol.deriveKey(code)
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), timeoutMs)
                    socket.soTimeout = timeoutMs
                    val input = BufferedInputStream(socket.getInputStream())
                    val output = BufferedOutputStream(socket.getOutputStream())
                    LanProtocol.writeFrame(output, LanProtocol.sealFrame(key, LanProtocol.TYPE_PING, emptyMap()))
                    val reply = LanProtocol.openFrame(key, LanProtocol.readFrame(input))
                    if (reply.type == LanProtocol.TYPE_PONG) null else "對方回應格式不符（${reply.type}）"
                }
            } catch (t: Throwable) {
                friendlyError(t)
            }
        }

    class ServerHandle(val port: Int) {
        internal var job: Job? = null
        internal var socket: ServerSocket? = null
        private var client: Socket? = null
        private var stopped = false

        /** 停止接收器：關閉監聽中的 ServerSocket 與目前連線中的 client socket，並取消接收迴圈。 */
        fun stop() {
            val listener: ServerSocket?
            val activeClient: Socket?
            synchronized(this) {
                stopped = true
                listener = socket
                socket = null
                activeClient = client
                client = null
            }
            runCatching { listener?.close() }
            runCatching { activeClient?.close() }
            job?.cancel()
        }

        /**
         * 記錄目前處理中的 client socket，讓 [stop] 可以一併關閉它。
         * 若已停止則回傳 false（呼叫端必須立刻關閉該 socket）。
         */
        internal fun attachClient(socket: Socket): Boolean = synchronized(this) {
            if (stopped) {
                false
            } else {
                client = socket
                true
            }
        }

        /** 連線處理完畢後清除追蹤（只清除仍是同一個 socket 的追蹤）。 */
        internal fun detachClient(socket: Socket) {
            synchronized(this) {
                if (client === socket) client = null
            }
        }

        internal fun closeQuietly() {
            val listener: ServerSocket?
            val activeClient: Socket?
            synchronized(this) {
                listener = socket
                socket = null
                activeClient = client
                client = null
            }
            runCatching { listener?.close() }
            runCatching { activeClient?.close() }
        }
    }

    /**
     * 處理一條已建立的連線：
     *  - `PING` → 回 `PONG`（連線測試用，不傳檔案）；
     *  - `HELLO` → 接收檔案，失敗時盡量回一個加密的 `ERROR` 讓對方顯示原因。
     */
    private fun handleConnection(
        socket: Socket,
        code: String,
        onStatus: (String) -> Unit
    ): IncomingFile? {
        val key = LanProtocol.deriveKey(code)
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())

        val hello = try {
            LanProtocol.openFrame(key, LanProtocol.readFrame(input))
        } catch (t: Throwable) {
            // 金鑰錯時對方也解不開這個錯誤 frame，但盡量送出；對方會顯示「封包格式錯誤/配對碼不符」
            runCatching {
                LanProtocol.writeFrame(
                    output,
                    LanProtocol.sealFrame(key, LanProtocol.TYPE_ERROR, mapOf("message" to friendlyError(t)))
                )
            }
            throw t
        }

        if (hello.type == LanProtocol.TYPE_PING) {
            LanProtocol.writeFrame(output, LanProtocol.sealFrame(key, LanProtocol.TYPE_PONG, emptyMap()))
            return null
        }
        if (hello.type != LanProtocol.TYPE_HELLO) throw IllegalStateException("協定錯誤：預期 HELLO")

        try {
            return receiveFile(key, hello, input, output, onStatus)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            runCatching {
                LanProtocol.writeFrame(
                    output,
                    LanProtocol.sealFrame(key, LanProtocol.TYPE_ERROR, mapOf("message" to friendlyError(t)))
                )
            }
            throw t
        }
    }

    private fun receiveFile(
        key: ByteArray,
        hello: LanProtocol.Frame,
        input: BufferedInputStream,
        output: BufferedOutputStream,
        onStatus: (String) -> Unit
    ): IncomingFile {
        val rawName = hello.header["name"].orEmpty().ifBlank { "received.bin" }
        val name = sanitizeFileName(rawName)
        val expectedSize = hello.header["size"]?.toLongOrNull() ?: -1L
        val expectedSha = hello.header["sha256"].orEmpty()
        if (expectedSize > MAX_FILE_BYTES) throw IllegalStateException("檔案太大（上限 ${MAX_FILE_BYTES / (1 shl 20)} MB）")
        onStatus("開始接收：$name")

        val part = File(transfersDir(), "$name.part")
        var received = 0L
        FileOutputStream(part).use { sink ->
            while (true) {
                val frame = LanProtocol.openFrame(key, LanProtocol.readFrame(input))
                when (frame.type) {
                    LanProtocol.TYPE_CHUNK -> {
                        received += frame.payload.size
                        if (received > MAX_FILE_BYTES) throw IllegalStateException("檔案超過上限")
                        sink.write(frame.payload)
                    }
                    LanProtocol.TYPE_DONE -> return@use
                    else -> throw IllegalStateException("協定錯誤：未預期的 frame ${frame.type}")
                }
            }
        }

        if (expectedSha.isNotBlank()) {
            val actual = sha256(part)
            if (!actual.equals(expectedSha, ignoreCase = true)) {
                part.delete()
                throw IllegalStateException("SHA-256 校驗失敗，檔案已丟棄（表示傳輸中有損壞）")
            }
        }

        val target = uniqueFile(transfersDir(), name)
        if (!part.renameTo(target)) throw IllegalStateException("無法寫入檔案")
        runCatching {
            LanProtocol.writeFrame(
                output,
                LanProtocol.sealFrame(key, LanProtocol.TYPE_ACK, mapOf("name" to target.name))
            )
        }
        return IncomingFile(target.name, target.length(), target)
    }

    /** 傳送一個 SAF Uri 指向的檔案；回傳對方確認訊息。 */
    suspend fun sendFile(
        host: String,
        port: Int,
        code: String,
        uri: Uri,
        displayName: String,
        onProgress: (Float) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val key = LanProtocol.deriveKey(code)
        val temp = copyToCache(uri, displayName)
        try {
            val digest = sha256(temp)
            val size = temp.length()
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 10_000)
                socket.soTimeout = 30_000
                val input = BufferedInputStream(socket.getInputStream())
                val output = BufferedOutputStream(socket.getOutputStream())

                LanProtocol.writeFrame(
                    output,
                    LanProtocol.sealFrame(
                        key,
                        LanProtocol.TYPE_HELLO,
                        mapOf("name" to displayName, "size" to size.toString(), "sha256" to digest)
                    )
                )

                FileInputStream(temp).use { fileInput ->
                    val buffer = ByteArray(LanProtocol.CHUNK_SIZE)
                    var sent = 0L
                    while (true) {
                        val read = fileInput.read(buffer)
                        if (read < 0) break
                        LanProtocol.writeFrame(
                            output,
                            LanProtocol.sealFrame(
                                key,
                                LanProtocol.TYPE_CHUNK,
                                mapOf("offset" to sent.toString()),
                                buffer.copyOf(read)
                            )
                        )
                        sent += read
                        if (size > 0) onProgress((sent.toFloat() / size).coerceIn(0f, 1f))
                    }
                }

                LanProtocol.writeFrame(output, LanProtocol.sealFrame(key, LanProtocol.TYPE_DONE, emptyMap()))
                val reply = LanProtocol.openFrame(key, LanProtocol.readFrame(input))
                when (reply.type) {
                    LanProtocol.TYPE_ACK -> "傳送完成（${reply.header["name"] ?: displayName}）"
                    LanProtocol.TYPE_ERROR -> throw IllegalStateException(reply.header["message"] ?: "對方回報失敗")
                    else -> throw IllegalStateException("協定錯誤：未預期的回覆 ${reply.type}")
                }
            }
        } catch (t: Throwable) {
            throw IllegalStateException(friendlyError(t), t)
        } finally {
            runCatching { temp.delete() }
        }
    }

    private fun copyToCache(uri: Uri, displayName: String): File {
        val name = sanitizeFileName(displayName)
        val file = File(context.cacheDir, "lan_out_${System.currentTimeMillis()}_$name")
        context.contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalArgumentException("無法開啟檔案")
        return file
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.map { ch ->
            if (ch.isLetterOrDigit() || ch in "._- ()\u4e00\u9fff") ch else '_'
        }.joinToString("")
        return cleaned.take(96).ifBlank { "received.bin" }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "")
        var counter = 1
        while (candidate.exists()) {
            val suffix = if (extension.isBlank()) "" else ".$extension"
            candidate = File(dir, "$base ($counter)$suffix")
            counter++
        }
        return candidate
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TRANSFERS_DIR = "transfers"
        private const val MAX_FILE_BYTES = 4L * 1024 * 1024 * 1024
        private const val ACCEPT_POLL_MS = 20_000
        private const val CLIENT_READ_TIMEOUT_MS = 30_000

        /** 把常見的網路例外翻成使用者看得懂的中文（含「配對碼不符」）。 */
        fun friendlyError(t: Throwable): String = when (t) {
            is java.net.BindException -> "連接埠已被其他程式使用，請換一個連接埠再試"
            is java.net.ConnectException -> "連線被拒絕：IP/連接埠不對，或對方還沒按「開始接收」"
            is java.net.SocketTimeoutException -> "連線逾時：兩支手機可能不在同一 Wi-Fi，或 IP 不對"
            is java.net.UnknownHostException -> "找不到這個 IP"
            is java.net.NoRouteToHostException -> "無法到達對方（可能不同網段或被防火牆擋住）"
            is javax.crypto.AEADBadTagException -> "已連上，但配對碼不符（請確認兩邊是同一組 10 位碼）"
            is LanProtocol.CorruptedFrameException -> "封包格式錯誤：可能是配對碼不符，或對方不是 Sparck"
            else -> t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
        }
    }
}
