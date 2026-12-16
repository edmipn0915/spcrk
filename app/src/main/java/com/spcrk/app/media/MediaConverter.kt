package com.spcrk.app.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * 本機媒體轉換（全部使用平台 API，**零第三方依賴**）。
 *
 * 能力與限制：
 *  - 影片 → 音訊：**只支援把 AAC 音軌 remux 成 M4A**。Android 沒有系統 MP3 編碼器，
 *    其他音軌（Opus/Vorbis/AC3…）會回 [UnsupportedAudioException] 並提示使用者。
 *  - 影片 → GIF：固定 fps 抽幀 + 縮圖 + 依影片旋轉中繼資料轉正 + 內建 GIF89a 編碼器
 *    （[GifEncoder]），長度上限與尺寸可調；照片類內容會有色階（3-3-2 色盤）。
 *  - 圖片壓縮：兩段式縮放 + JPEG/PNG 重編碼；會依 EXIF Orientation 自動轉正
 *    （使用平台 ExifInterface，其餘 EXIF 中繼資料不保留）。
 */
object MediaConverter {

    class UnsupportedAudioException(message: String) : Exception(message)

    data class CompressOutcome(
        val originalBytes: Long,
        val compressedBytes: Long,
        val width: Int,
        val height: Int
    )

    fun outputDir(context: Context): File = File(context.cacheDir, "media_out").apply { mkdirs() }

    /** 影片 → M4A（AAC remux）。回傳輸出檔大小。 */
    fun extractAudioToM4a(
        context: Context,
        input: Uri,
        output: File,
        onProgress: (Float) -> Unit = {}
    ): Long {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, input, null)
        var audioTrackIndex = -1
        var audioFormat: MediaFormat? = null

        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (!mime.startsWith("audio/")) continue
            if (mime != MediaFormat.MIMETYPE_AUDIO_AAC) {
                extractor.release()
                throw UnsupportedAudioException(
                    "音軌編碼是 $mime；Android 沒有系統編碼器可轉成 MP3/M4A。請改用含 AAC 音軌的 MP4。"
                )
            }
            audioTrackIndex = index
            audioFormat = format
            break
        }

        val format = audioFormat
        if (audioTrackIndex < 0 || format == null) {
            extractor.release()
            throw UnsupportedAudioException("這個影片沒有音軌")
        }

        extractor.selectTrack(audioTrackIndex)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val outputTrack = muxer.addTrack(format)
        muxer.start()

        val maxInput = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
        } else {
            1 shl 20
        }
        val buffer = ByteBuffer.allocate(maxOf(maxInput, 1 shl 16))
        val info = MediaCodec.BufferInfo()
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
            runCatching { format.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
        } else {
            0L
        }

        try {
            while (true) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime
                info.flags = 0
                muxer.writeSampleData(outputTrack, buffer, info)
                if (durationUs > 0) {
                    onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                }
                extractor.advance()
            }
        } finally {
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            extractor.release()
        }
        return output.length()
    }

    /**
     * 影片 → GIF。回傳輸出檔大小。逐幀編碼（不保留全部影格），記憶體用量與影片長度無關。
     *
     * 方向處理：縮放尺寸先依「未旋轉」的原始寬高計算，解碼後再依
     * METADATA_KEY_VIDEO_ROTATION（0/90/180/270）把每幀旋轉；GIF 檔頭尺寸是最終（旋轉後）尺寸。
     * API 27+ 優先使用 getScaledFrameAtTime，若回傳 null 則退回 getFrameAtTime 再自行縮放。
     */
    fun videoToGif(
        context: Context,
        input: Uri,
        output: File,
        maxWidth: Int = 480,
        fps: Int = 5,
        maxSeconds: Int = 15,
        loop: Boolean = true,
        onProgress: (Float) -> Unit = {}
    ): Long {
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(context, input)
        try {
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (durationMs <= 0L) throw IllegalArgumentException("無法取得影片長度")

            // 先用 metadata 決定目標尺寸與編碼器，才能逐幀編碼（避免同時持有所有影格造成 OOM）
            val metaWidth = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val metaHeight = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            // 縮放尺寸依未旋轉的 RAW 寬高計算；輸出尺寸是旋轉後的寬高。
            val geometry = GifPlan.frameGeometry(metaWidth, metaHeight, rotation, maxWidth)

            var width = geometry.outputWidth
            var height = geometry.outputHeight
            var encoder: GifEncoder? = if (geometry.isUsable) {
                GifEncoder(width, height, GifPlan.delayCentiseconds(fps), loop = loop)
            } else {
                null
            }
            val times = GifPlan.frameTimesUs(durationMs, fps, maxSeconds)
            if (times.isEmpty()) throw IllegalArgumentException("影片長度或 fps 無效")
            var added = 0

            for ((index, timeUs) in times.withIndex()) {
                val decoded: Bitmap? = if (geometry.isUsable) {
                    scaledFrame(retriever, timeUs, geometry.scaledWidth, geometry.scaledHeight)
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                }
                if (decoded != null) {
                    var frame: Bitmap = decoded
                    if (geometry.isRotated) {
                        val rotated = rotateFrame(frame, geometry.rotationDegrees)
                        if (rotated !== frame) {
                            frame.recycle()
                            frame = rotated
                        }
                    }
                    if (encoder == null) {
                        // metadata 無效時：用第一幀（已轉正）的尺寸建立編碼器。
                        width = frame.width.coerceAtLeast(1)
                        height = frame.height.coerceAtLeast(1)
                        encoder = GifEncoder(width, height, GifPlan.delayCentiseconds(fps), loop = loop)
                    }
                    if (frame.width != width || frame.height != height) {
                        val resized = Bitmap.createScaledBitmap(frame, width, height, true)
                        if (resized !== frame) {
                            frame.recycle()
                            frame = resized
                        }
                    }
                    encoder.addFrame(pixelsOf(frame))
                    added++
                    frame.recycle()
                }
                onProgress((index + 1).toFloat() / times.size)
            }
            val ready = encoder
            if (added == 0 || ready == null) throw IllegalStateException("抽不到任何影格")

            FileOutputStream(output).use { ready.writeTo(it) }
            return output.length()
        } finally {
            retriever.release()
        }
    }

    /**
     * 取得未旋轉、已縮放到 [scaledWidth]×[scaledHeight] 的影格。
     * API 27+ 使用 getScaledFrameAtTime；若它回傳 null 或較舊 API，退回 getFrameAtTime 再縮放。
     */
    private fun scaledFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        scaledWidth: Int,
        scaledHeight: Int
    ): Bitmap? {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            val scaled = retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST,
                scaledWidth,
                scaledHeight
            )
            if (scaled != null) return scaled
        }
        val full = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        if (full.width == scaledWidth && full.height == scaledHeight) return full
        val resized = Bitmap.createScaledBitmap(full, scaledWidth, scaledHeight, true)
        if (resized !== full) full.recycle()
        return resized
    }

    /**
     * 依影片旋轉角度把影格轉正（0 度回傳原 bitmap）。
     * 有旋轉時回傳新 bitmap；原 bitmap 仍由呼叫端負責回收。
     */
    private fun rotateFrame(frame: Bitmap, rotationDegrees: Int): Bitmap {
        val rotation = GifPlan.normalizeRotation(rotationDegrees)
        if (rotation == 0) return frame
        val matrix = android.graphics.Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, matrix, true)
    }

    /**
     * 圖片壓縮：長邊 ≤ [maxDimension]，[format] 支援 `jpg`（JPEG，[quality] 30–95）與 `png`（無損，忽略品質）。
     * 會依 EXIF Orientation 自動轉正、JPEG 會把透明背景填白；輸入先複製一次，支援不可重複開啟的 URI。
     */
    fun compressImage(
        context: Context,
        input: Uri,
        output: File,
        maxDimension: Int = 1600,
        quality: Int = 80,
        format: String = "jpg",
        onProgress: (Float) -> Unit = {}
    ): CompressOutcome {
        val resolver = context.contentResolver
        val originalBytes = querySize(context, input).coerceAtLeast(0L)
        val temp = File(context.cacheDir, "compress_in_${System.currentTimeMillis()}.img")
        try {
            onProgress(0.05f)
            resolver.openInputStream(input)?.use { stream ->
                temp.outputStream().use { stream.copyTo(it) }
            } ?: throw IllegalArgumentException("無法讀取圖片")
            onProgress(0.15f)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // inJustDecodeBounds=true 時 decodeFile 依規格回傳 null，只看 outWidth/outHeight；
            // 先前用 `openInputStream()?.use { decodeStream(...) } ?: throw` 會恆丟錯（回傳值必為 null）。
            BitmapFactory.decodeFile(temp.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw IllegalArgumentException("無法解析圖片尺寸（不支援的格式？）")
            }

            val orientation = runCatching {
                android.media.ExifInterface(temp.absolutePath)
                    .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
            }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)

            // 取樣同時套用長邊規則與預設像素預算（ImageScaling.DEFAULT_MAX_PIXELS = 24MP）。
            val sample = ImageScaling.sampleSizeFor(bounds.outWidth, bounds.outHeight, maxDimension)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(temp.absolutePath, options)
                ?: throw IllegalArgumentException("無法解碼圖片")
            onProgress(0.5f)

            val oriented = runCatching { applyOrientation(decoded, orientation) }.getOrElse { decoded }
            val (targetWidth, targetHeight) = ImageScaling.fitSize(oriented.width, oriented.height, maxDimension)
            val scaled = if (targetWidth != oriented.width || targetHeight != oriented.height) {
                Bitmap.createScaledBitmap(oriented, targetWidth, targetHeight, true)
            } else {
                oriented
            }
            val isPng = format.equals("png", ignoreCase = true)
            val encodedBitmap = if (!isPng && scaled.hasAlpha()) flattenOnWhite(scaled) else scaled
            val width = encodedBitmap.width
            val height = encodedBitmap.height
            val compressFormat = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val written = try {
                FileOutputStream(output).use { stream ->
                    encodedBitmap.compress(compressFormat, quality.coerceIn(30, 95), stream)
                }
            } finally {
                if (encodedBitmap !== scaled) encodedBitmap.recycle()
                if (scaled !== oriented) scaled.recycle()
                if (oriented !== decoded) oriented.recycle()
                decoded.recycle()
            }
            onProgress(0.95f)
            if (!written) throw IllegalStateException("圖片編碼失敗")

            onProgress(1f)
            return CompressOutcome(
                originalBytes = originalBytes,
                compressedBytes = output.length(),
                width = width,
                height = height
            )
        } finally {
            temp.delete()
        }
    }

    /** 依 EXIF Orientation 轉正（未旋轉時回傳原 bitmap）。 */
    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** 把透明像素疊到白底上（JPEG 不支援 alpha）。 */
    private fun flattenOnWhite(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        return out
    }

    /** 用系統分享面板把輸出檔送出去。 */
    fun share(context: Context, file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun scaleToWidth(bitmap: Bitmap, maxWidth: Int): Bitmap {
        if (bitmap.width <= maxWidth) return bitmap
        val height = (bitmap.height.toLong() * maxWidth / bitmap.width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, maxWidth, height, true)
    }

    private fun pixelsOf(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    private fun querySize(context: Context, uri: Uri): Long {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (index >= 0) cursor.getLong(index) else -1L
                    } else {
                        -1L
                    }
                } ?: -1L
        }.getOrDefault(-1L)
    }
}
