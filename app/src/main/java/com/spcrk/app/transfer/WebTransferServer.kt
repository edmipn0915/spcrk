package com.spcrk.app.transfer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 網頁下載用的 HTTPS 伺服器（Android）。
 *
 * 端點：
 *  - `GET /`         → 自包含的 HTML + WebCrypto 解密頁
 *  - `GET /manifest` → 檔名／大小／分塊數／KDF 參數／salt／SHA-256
 *  - `GET /chunk?i=N`→ 第 N 塊的 AES-256-GCM 密文（`[ver][IV][ct+tag]`）
 *  - `GET /done`     → 瀏覽器解密完成，關閉本次分享
 *  - 其他             → 404
 *
 * 伺服器只送密文；配對碼不經過網路。逾時 [SESSION_TIMEOUT_MS] 沒下載就自動關閉；
 * 單一 client 連線的讀取逾時為 [CLIENT_READ_TIMEOUT_MS]，卡住的 client 不會永久佔住服務。
 *
 * 生命週期回呼：[onStarted] 在伺服器真的開始監聽後才呼叫；[onStopped] 在每次服務結束時
 * （`/done`、錯誤、逾時、呼叫端 [stop]）恰好呼叫一次。
 */
class WebTransferServer(
    private val context: Context,
    private val source: Uri,
    private val code: String,
    private val scope: CoroutineScope,
    private val port: Int = WebTransferProtocol.DEFAULT_PORT,
    private val onStatus: (String) -> Unit,
    private val onProgress: (servedBytes: Long, totalBytes: Long) -> Unit,
    private val onError: (String) -> Unit,
    private val onStarted: () -> Unit = {},
    private val onStopped: () -> Unit = {}
) {

    private var serverSocket: SSLServerSocket? = null
    @Volatile
    private var clientSocket: SSLSocket? = null
    private var job: Job? = null
    private var sharedFile: File? = null
    private var manifest: WebTransferProtocol.Manifest? = null
    private var key: ByteArray? = null
    private var servedBytes: Long = 0L
    @Volatile
    private var stopAfterDone = false
    @Volatile
    private var stopRequested = false
    private val finished = AtomicBoolean(false)

    fun start() {
        if (finished.get() || stopRequested || job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) { serve() }
    }

    /** 停止服務；[onStopped] 保證只呼叫一次（若服務從未啟動也會在這裡補上）。 */
    fun stop() {
        stopRequested = true
        stopAfterDone = true
        runCatching { serverSocket?.close() }
        runCatching { clientSocket?.close() }
        job?.cancel()
        job = null
        finish()
    }

    private suspend fun serve() {
        try {
            val prepared = prepare() ?: return
            if (stopRequested) return
            val material = withContext(Dispatchers.IO) { SelfSignedCertificate.create("spcrk.local") }
            val server = material.sslContext.serverSocketFactory.createServerSocket() as SSLServerSocket
            server.reuseAddress = true
            server.bind(InetSocketAddress(port))
            server.soTimeout = SESSION_TIMEOUT_MS.toInt()
            serverSocket = server
            if (stopRequested) return
            onStatus("網頁服務已啟動（HTTPS:${port}）")
            runCatching { onStarted() }

            while (scope.isActive && !stopAfterDone && !stopRequested) {
                val socket = try {
                    server.accept() as SSLSocket
                } catch (timeout: SocketTimeoutException) {
                    onStatus("網頁服務已逾時關閉（${SESSION_TIMEOUT_MS / 60_000} 分鐘內沒有下載）")
                    break
                }
                clientSocket = socket
                try {
                    runCatching { handle(socket, prepared) }
                        .onFailure { if (it is CancellationException) throw it }
                } finally {
                    if (clientSocket === socket) clientSocket = null
                    runCatching { socket.close() }
                }
            }
        } catch (cancelled: CancellationException) {
            // 正常停止
        } catch (t: Throwable) {
            // 呼叫端停止時關閉 socket 造成的例外（例如 "Socket closed"）不是錯誤。
            if (!stopRequested && !stopAfterDone) {
                onError(t.message ?: t.javaClass.simpleName)
            }
        } finally {
            finish()
        }
    }

    private class Prepared(
        val file: File,
        val manifest: WebTransferProtocol.Manifest,
        val key: ByteArray
    )

    private fun prepare(): Prepared? {
        val name = queryDisplayName(source)
        val digest = MessageDigest.getInstance("SHA-256")
        val file = File(context.cacheDir, "web_share_${System.currentTimeMillis()}.bin")
        var size = 0L
        try {
            val input = context.contentResolver.openInputStream(source)
            if (input == null) {
                runCatching { file.delete() }
                if (!stopRequested) onError("無法開啟檔案")
                return null
            }
            input.use { sourceInput ->
                FileOutputStream(file).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val read = sourceInput.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        size += read
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { file.delete() }
            throw t
        }
        if (size <= 0L) {
            runCatching { file.delete() }
            if (!stopRequested) onError("檔案是空的")
            return null
        }
        if (stopRequested || !scope.isActive) {
            runCatching { file.delete() }
            return null
        }
        sharedFile = file

        val salt = WebTransferProtocol.newSalt()
        val key = WebTransferProtocol.deriveKey(code, salt)
        val manifest = WebTransferProtocol.Manifest(
            name = name,
            size = size,
            chunkSize = WebTransferProtocol.CHUNK_SIZE,
            chunks = WebTransferProtocol.chunkCount(size),
            iterations = WebTransferProtocol.KDF_ITERATIONS,
            saltBase64 = WebTransferProtocol.encodeSalt(salt),
            sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        )
        this.manifest = manifest
        this.key = key
        servedBytes = 0L
        onProgress(0L, size)
        return Prepared(file, manifest, key)
    }

    private fun handle(socket: SSLSocket, prepared: Prepared) {
        // 單一 client 的讀取逾時：慢速/卡住的 client 最多佔住服務 15 秒。
        socket.soTimeout = CLIENT_READ_TIMEOUT_MS
        val input = BufferedInputStream(socket.inputStream)
        val output = BufferedOutputStream(socket.outputStream)

        val requestLine = readLine(input) ?: return
        while (true) {
            val header = readLine(input) ?: break
            if (header.isEmpty()) break
        }

        val parts = requestLine.split(' ')
        if (parts.size < 2 || parts[0] != "GET") {
            writeResponse(output, 405, "text/plain; charset=utf-8", "Method Not Allowed".toByteArray())
            return
        }
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")

        when (path) {
            "/" -> writeResponse(
                output, 200, "text/html; charset=utf-8",
                WebTransferProtocol.htmlPage().toByteArray(Charsets.UTF_8)
            )

            "/manifest" -> writeResponse(
                output, 200, "application/json; charset=utf-8",
                prepared.manifest.toJson().toByteArray(Charsets.UTF_8)
            )

            "/chunk" -> {
                val index = query.split('&')
                    .firstOrNull { it.startsWith("i=") }
                    ?.substringAfter("i=")?.toIntOrNull()
                if (index == null || index !in 0 until prepared.manifest.chunks) {
                    writeResponse(output, 400, "text/plain; charset=utf-8", "bad chunk index".toByteArray())
                    return
                }
                val offset = index.toLong() * prepared.manifest.chunkSize
                val length = minOf(prepared.manifest.chunkSize.toLong(), prepared.manifest.size - offset).toInt()
                val plain = ByteArray(length)
                RandomAccessFile(prepared.file, "r").use { raf ->
                    raf.seek(offset)
                    raf.readFully(plain)
                }
                val sealed = WebTransferProtocol.sealChunk(prepared.key, plain)
                writeResponse(output, 200, "application/octet-stream", sealed)
                servedBytes += length.toLong()
                onProgress(servedBytes, prepared.manifest.size)
            }

            "/done" -> {
                writeResponse(output, 200, "text/plain; charset=utf-8", "ok".toByteArray())
                stopAfterDone = true
                onStatus("瀏覽器已完成下載，網頁服務關閉")
                // 關閉監聽 socket；accept 迴圈因 stopAfterDone 結束，finally 會清理並呼叫 onStopped。
                runCatching { serverSocket?.close() }
            }

            "/favicon.ico" -> writeResponse(output, 204, "text/plain", ByteArray(0))

            else -> writeResponse(output, 404, "text/plain; charset=utf-8", "Not Found".toByteArray())
        }
    }

    private fun writeResponse(
        output: BufferedOutputStream,
        statusCode: Int,
        contentType: String,
        body: ByteArray
    ) {
        val reason = when (statusCode) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            else -> "OK"
        }
        val headers = buildString {
            append("HTTP/1.1 $statusCode $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        while (true) {
            val value = input.read()
            if (value < 0) return if (builder.isEmpty()) null else builder.toString()
            if (value == '\n'.code) return builder.toString()
            if (value != '\r'.code) builder.append(value.toChar())
            if (builder.length > MAX_HEADER_LINE) return builder.toString()
        }
    }

    private fun cleanup() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { clientSocket?.close() }
        clientSocket = null
        sharedFile?.let { runCatching { it.delete() } }
        sharedFile = null
    }

    /** 關閉資源並恰好呼叫一次 [onStopped]；可從 stop() 或 serve() 的 finally 呼叫。 */
    private fun finish() {
        cleanup()
        if (finished.compareAndSet(false, true)) {
            runCatching { onStopped() }
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        val fromResolver = runCatching {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()?.takeIf { it.isNotBlank() }
        return fromResolver ?: "spcrk_download.bin"
    }

    companion object {
        private const val SESSION_TIMEOUT_MS = 5 * 60_000L
        private const val CLIENT_READ_TIMEOUT_MS = 15_000
        private const val MAX_HEADER_LINE = 8192
    }
}
