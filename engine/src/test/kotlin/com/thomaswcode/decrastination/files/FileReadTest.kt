package com.thomaswcode.decrastination.files

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A file in Files as Felix reads it (D-191): text, a PDF, a picture, a Word document or a workbook, and why any other can't be. */
class FileReadTest {
    private fun zip(vararg parts: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            parts.forEach { (name, text) ->
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun `text is read as it is, and a long one cut`() {
        assertEquals(FileRead.Read.Text("a,b\n1,2"), FileRead.read("marks.csv", "", "a,b\n1,2".toByteArray()))
        assertEquals(FileRead.Read.Text("hello"), FileRead.read("no-extension", "text/plain", "hello".toByteArray()))
        val long = FileRead.read("log.txt", "", "x".repeat(FileRead.MAX_TEXT + 10).toByteArray())
        assertIs<FileRead.Read.Text>(long)
        assertTrue(long.cut && long.text.length == FileRead.MAX_TEXT)
    }

    @Test
    fun `a PDF and a picture are sent as they are, up to their limits`() {
        assertIs<FileRead.Read.Pdf>(FileRead.read("notes.PDF", "", ByteArray(10)))
        val picture = FileRead.read("photo.jpeg", "", ByteArray(10))
        assertIs<FileRead.Read.Image>(picture)
        assertEquals("image/jpeg", picture.mediaType)
        assertEquals("image/png", (FileRead.read("unnamed", "image/png", ByteArray(4)) as FileRead.Read.Image).mediaType)
        assertIs<FileRead.Read.Not>(FileRead.read("huge.png", "", ByteArray((FileRead.MAX_IMAGE + 1).toInt())))
        // A PDF past Claude's pages, its pages counted where they're written plainly (the tree's /Pages isn't one).
        val long = "%PDF-1.4 /Type /Pages " + "<< /Type /Page >> ".repeat(FileRead.MAX_PAGES + 1)
        assertIs<FileRead.Read.Not>(FileRead.read("long.pdf", "", long.toByteArray()))
        assertIs<FileRead.Read.Pdf>(FileRead.read("short.pdf", "", ("%PDF-1.4 /Type /Pages " + "<< /Type/Page >> ".repeat(FileRead.MAX_PAGES)).toByteArray()))
    }

    @Test
    fun `a Word document's words are read, paragraph by paragraph, its tabs and breaks kept`() {
        val document = """<?xml version="1.0"?><w:document xmlns:w="w"><w:body><w:p><w:r><w:t>Lab write-up</w:t></w:r></w:p>""" +
            """<w:p><w:r><w:t xml:space="preserve">Aim:</w:t><w:tab/><w:t>to measure g &amp; its error</w:t><w:br/><w:t>second line</w:t></w:r></w:p></w:body></w:document>"""
        val read = FileRead.read("lab.docx", "", zip("word/document.xml" to document))
        assertIs<FileRead.Read.Text>(read)
        assertEquals("Lab write-up\nAim:\tto measure g & its error\nsecond line", read.text.trim())
    }

    @Test
    fun `a workbook's sheets are read row by row, shared strings and numbers alike`() {
        val strings = """<sst><si><t>Name</t></si><si><t>Mark</t></si><si><t>Ada</t></si></sst>"""
        val sheet = """<worksheet><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>""" +
            """<row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>17</v></c></row><row r="3"><c r="B3"><v>12</v></c></row></sheetData></worksheet>"""
        val workbook = """<workbook><sheets><sheet name="Marks &amp; more" sheetId="1" r:id="rId1"/></sheets></workbook>"""
        val relations = """<Relationships><Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/></Relationships>"""
        val read = FileRead.read(
            "marks.xlsx", "",
            zip("xl/workbook.xml" to workbook, "xl/_rels/workbook.xml.rels" to relations, "xl/sharedStrings.xml" to strings, "xl/worksheets/sheet1.xml" to sheet),
        )
        assertIs<FileRead.Read.Text>(read)
        // A cell left out keeps the next in its column: B3 is under Mark, not under Name.
        assertEquals("Sheet “Marks & more”:\nName\tMark\nAda\t17\n\t12", read.text)
    }

    @Test
    fun `an Office file is read from its own parts alone, and one that unpacks too far isn't read`() {
        val noise = "x".repeat(1_000_000)
        val parts = (1..90).map { "word/media/part$it.xml" to noise }.toTypedArray()
        val read = FileRead.read("big.docx", "", zip("word/document.xml" to """<w:document><w:body><w:p><w:r><w:t>kept</w:t></w:r></w:p></w:body></w:document>""", *parts))
        assertEquals(FileRead.Read.Text("kept"), read)
        val sheets = (1..90).map { "xl/worksheets/sheet$it.xml" to noise }.toTypedArray()
        assertIs<FileRead.Read.Not>(FileRead.read("big.xlsx", "", zip("xl/workbook.xml" to "<workbook/>", *sheets)))
    }

    @Test
    fun `any other file is said not to be readable, an old Office one with how it could be`() {
        assertTrue("saved as .docx" in (FileRead.read("old.doc", "", ByteArray(4)) as FileRead.Read.Not).why)
        assertIs<FileRead.Read.Not>(FileRead.read("setup.exe", "application/octet-stream", ByteArray(4)))
        assertIs<FileRead.Read.Not>(FileRead.read("broken.docx", "", "not a zip".toByteArray()))
    }
}
