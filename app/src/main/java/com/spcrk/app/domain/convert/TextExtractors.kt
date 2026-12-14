package com.spcrk.app.domain.convert

import java.io.File
import java.io.FileInputStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.poi.xwpf.usermodel.XWPFDocument

/**
 * 文件文字擷取（純 JVM，不依賴 Android，可在單元測試中直接驗證）。
 *
 * PDF 用既有 PDFBox 2.0、DOCX 用既有 Apache POI（皆已在 `NOTICE.md` 列管）。
 * 兩者都只做「抽文字」，版面/表格/圖片不保證保留。
 */
object TextExtractors {

    class UnsupportedFormatException(message: String) : Exception(message)

    fun extractPdf(file: File): String {
        if (!file.isFile) throw UnsupportedFormatException("找不到 PDF 檔")
        return PDDocument.load(file).use { document ->
            PDFTextStripper().apply { sortByPosition = true }.getText(document)
        }
    }

    fun extractDocx(file: File): String {
        if (!file.isFile) throw UnsupportedFormatException("找不到 DOCX 檔")
        return FileInputStream(file).use { input ->
            XWPFDocument(input).use { document ->
                document.paragraphs
                    .map { paragraph -> paragraph.text.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n\n")
            }
        }
    }

    /** 依副檔名分派；不支援的格式丟 [UnsupportedFormatException]。 */
    fun extract(file: File): String = when (file.extension.lowercase()) {
        "pdf" -> extractPdf(file)
        "docx" -> extractDocx(file)
        "txt", "md" -> file.readText(Charsets.UTF_8)
        else -> throw UnsupportedFormatException("不支援的格式：${file.extension}")
    }
}
