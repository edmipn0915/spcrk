package com.spcrk.app.transfer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.security.MessageDigest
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
 * 伺服器只送密文；配對碼不經過網路。逾時 [SESSION_TIMEOUT_MS] 沒下載就自動關閉。
 */
class WebTransferServer(
    private val context: Context,
    private val source: Uri,
    private val code: String,
    private val scope: CoroutineScope,
    private val port: Int = WebTransferProtocol.DEFAULT_PORT,
    private val onStatus: (String) -> Unit,
    private val onProgress: (servedBytes: Long, totalBytes: Long) -> Unit,
    private val onError: (String) -> Unit
) {

    private var serverSocket: SSLServerSocket? = null
    private var job: Job? = null
    private var sharedFile: File? = null
    private var manifest: WebTransferProtocol.Manifest? = null
    private var key: ByteArray? = null
    private var servedBytes: Long = 0L
    private var stopAfterDone = false

    fun start() {
        job = scope.launch(Dispatchers.IO) { serve() }
    }

    fun stop() {
        stopAfterDone = true
        runCatching { serverSocket?.close() }
        job?.cancel()
        job = null
        sharedFile?.let { runCatching { it.delete() } }
        sharedFile = null
    }

    private suspend fun serve() {
        try {
            val prepared = prepare() ?: return
            val material = withContext(Dispatchers.IO) { SelfSignedCertificate.create("spcrk.local") }
            val server = material.sslContext.serverSocketFactory
                .createServerSocket(port) as SSLServerSocket
            server.reuseAddress = true
            server.soTimeout = SESSION_TIMEOUT_MS.toInt()
            serverSocket = server
            onStatus("網頁服務已啟動（HTTPS:${port}）")

            while (scope.isActive && !stopAfterDone) {
                val socket = try {
                    server.accept() as SSLSocket
                } catch (timeout: SocketTimeoutException) {
                    break
                }
                runCatching { handle(socket, prepared) }
                    .onFailure { if (it is CancellationException) throw it }
                runCatching { socket.close() }
            }
        } catch (cancelled: CancellationException) {
            // 正常停止
        } catch (t: Throwable) {
            onError(t.message ?: t.javaClass.simpleName)
        } finally {
            runCatching { serverSocket?.close() }
            serverSocket = null
            runCatching { sharedFile?.delete() }
            sharedFile = null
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
        context.contentResolver.openInputStream(source)?.use { input ->
            FileOutputStream(file).use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                    size += read
                }
            }
        } ?: run {
            onError("無法開啟檔案")
            return null
        }
        if (size <= 0L) {
            runCatching { file.delete() }
            onError("檔案是空的")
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
        socket.soTimeout = 30_000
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
        private const val MAX_HEADER_LINE = 8192
    }
}
