package com.spcrk.app.domain.convert

import java.io.File
import java.io.FileOutputStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TextExtractorsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun writeDocx(file: File) {
        val document = XWPFDocument()
        document.createParagraph().createRun().setText("第一章 開始")
        document.createParagraph().createRun().setText("這是內容。")
        FileOutputStream(file).use { document.write(it) }
        document.close()
    }

    private fun writePdf(file: File) {
        val document = PDDocument()
        val page = PDPage()
        document.addPage(page)
        PDPageContentStream(document, page).use { stream ->
            stream.beginText()
            stream.setFont(PDType1Font.HELVETICA, 12f)
            stream.newLineAtOffset(50f, 700f)
            stream.showText("Hello PDF")
            stream.endText()
        }
        document.save(file)
        document.close()
    }

    @Test
    fun `docx paragraphs are extracted`() {
        val file = temp.newFile("sample.docx")
        writeDocx(file)
        val text = TextExtractors.extractDocx(file)
        assertTrue(text.contains("第一章 開始"))
        assertTrue(text.contains("這是內容。"))
    }

    @Test
    fun `pdf text is extracted`() {
        val file = temp.newFile("sample.pdf")
        writePdf(file)
        val text = TextExtractors.extractPdf(file)
        assertTrue("extracted: $text", text.contains("Hello PDF"))
    }

    @Test
    fun `plain text files are read as utf8`() {
        val file = temp.newFile("sample.txt")
        file.writeText("純文字內容", Charsets.UTF_8)
        assertTrue(TextExtractors.extract(file).contains("純文字內容"))
    }

    @Test
    fun `docx extension dispatches correctly`() {
        val file = File(temp.root, "dispatch.docx")
        writeDocx(file)
        assertTrue(TextExtractors.extract(file).contains("第一章 開始"))
    }

    @Test
    fun `unsupported extension is rejected`() {
        val file = temp.newFile("image.png")
        assertThrows(TextExtractors.UnsupportedFormatException::class.java) {
            TextExtractors.extract(file)
        }
    }
}
