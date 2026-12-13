package com.thomaswcode.decrastination.files

import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * A file on the box as Felix reads it when you ask him to (D-191): text as text; a Word document's and an Excel workbook's words taken
 * out of them; a PDF and a picture as Claude reads them itself, a document or an image. Anything else he can't read here. Pure.
 */
object FileRead {
    sealed interface Read {
        /** Words to read: a text file's, or what a Word document or a workbook holds. */
        data class Text(val text: String, val cut: Boolean = false) : Read

        /** A PDF, sent as a document. */
        data class Pdf(val bytes: ByteArray) : Read

        /** A picture, sent as an image of [mediaType]. */
        data class Image(val bytes: ByteArray, val mediaType: String) : Read

        /** Not readable here, [why]. */
        data class Not(val why: String) : Read
    }

    /** The most of a file's words read: what's past it is said to be left out. */
    const val MAX_TEXT = 60_000

    /** The largest PDF sent, and picture: what Claude takes at most, about. */
    const val MAX_PDF = 20L * 1024 * 1024
    const val MAX_IMAGE = 5L * 1024 * 1024

    /** The most a part of a Word document or workbook is read to, unpacked, and all the parts read together: a file that unpacks past either is refused. */
    private const val MAX_PART = 40L * 1024 * 1024
    private const val MAX_PARTS = 80L * 1024 * 1024

    /** The parts a document's or a workbook's words are in: no other is unpacked. */
    private val WANTED = Regex("""word/document\.xml|xl/workbook\.xml|xl/_rels/workbook\.xml\.rels|xl/sharedStrings\.xml|xl/worksheets/[^/]+\.xml""")

    private val TEXT = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "log", "py", "kt", "kts", "java", "js", "ts", "tsx", "jsx", "c", "h",
        "cpp", "hpp", "cs", "rb", "go", "rs", "sh", "bat", "ps1", "yaml", "yml", "ini", "cfg", "toml", "sql", "tex", "srt", "vtt", "css", "ics",
    )
    private val IMAGES = mapOf("jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp")

    /** What [name], of [type] where it's known, is to Felix: how it's read, or why it can't be. */
    fun read(name: String, type: String, bytes: ByteArray): Read {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.UK)
        val mime = type.lowercase(Locale.UK)
        return when {
            ext == "pdf" || mime == "application/pdf" -> when {
                bytes.size > MAX_PDF -> Read.Not("it's a PDF of more than 20 MB")
                pages(bytes) > MAX_PAGES -> Read.Not("it's a PDF of more than $MAX_PAGES pages")
                else -> Read.Pdf(bytes)
            }
            ext in IMAGES || mime in IMAGES.values -> if (bytes.size > MAX_IMAGE) Read.Not("it's a picture of more than 5 MB") else Read.Image(bytes, IMAGES[ext] ?: mime)
            ext == "docx" -> office(bytes) { docx(it) }
            ext == "xlsx" || ext == "xlsm" -> office(bytes) { xlsx(it) }
            ext in TEXT || mime.startsWith("text/") || mime == "application/json" -> text(bytes.decodeToString())
            ext == "doc" || ext == "xls" -> Read.Not("it's an old Office file (.$ext): saved as .${ext}x it can be read")
            else -> Read.Not("it isn't text, a PDF, a picture, a Word document or a workbook")
        }
    }

    /** A PDF's pages, as far as its page objects can be counted where they're written plainly; none counted where they're packed away. */
    private fun pages(bytes: ByteArray): Int = PAGE.findAll(String(bytes, Charsets.ISO_8859_1)).count()

    private val PAGE = Regex("""/Type\s*/Page(?![A-Za-z])""")

    /** The most pages a PDF Claude reads can have. */
    const val MAX_PAGES = 100

    private fun text(words: String): Read.Text = if (words.length > MAX_TEXT) Read.Text(words.take(MAX_TEXT), cut = true) else Read.Text(words)

    private fun office(bytes: ByteArray, words: (Map<String, String>) -> String?): Read = try {
        words(parts(bytes))?.let(::text) ?: Read.Not("its words couldn't be found in it")
    } catch (_: java.io.IOException) {
        Read.Not("it couldn't be opened")
    } catch (_: IllegalArgumentException) {
        Read.Not("it couldn't be opened")
    }

    /** The XML parts of an Office file (a zip), by name: those a document's or a workbook's words are in, and no others. */
    private fun parts(bytes: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!WANTED.matches(entry.name)) continue
                val read = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    read.write(buffer, 0, n)
                    total += n
                    if (read.size() > MAX_PART || total > MAX_PARTS) throw IllegalArgumentException("it unpacks too large")
                }
                out[entry.name] = read.toString(Charsets.UTF_8)
            }
        }
        return out
    }

    private val DOCX = Regex("""<w:p[ >/]|</w:p>|<w:t(?:\s[^>]*)?>([^<]*)</w:t>|<w:tab/>|<w:br/>|</w:tc>|</w:tr>""")

    /** A Word document's words: its paragraphs a line each, a table's cells by tabs and its rows a line each. */
    fun docx(parts: Map<String, String>): String? {
        val xml = parts["word/document.xml"] ?: return null
        val out = StringBuilder()
        DOCX.findAll(xml).forEach { m ->
            when {
                m.value == "<w:tab/>" || m.value == "</w:tc>" -> out.append('\t')
                m.value == "<w:br/>" || m.value == "</w:p>" || m.value == "</w:tr>" -> out.append('\n')
                m.value.startsWith("<w:t") -> out.append(unescape(m.groupValues[1]))
            }
        }
        return out.toString().replace(Regex("""\t+\n"""), "\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
    }

    private val SHEET = Regex("""<sheet\s[^>]*?name="([^"]*)"[^>]*?r:id="([^"]*)"""")
    private val RELATION = Regex("""<Relationship\s[^>]*?Id="([^"]*)"[^>]*?Target="([^"]*)"""")
    private val RELATION_REVERSED = Regex("""<Relationship\s[^>]*?Target="([^"]*)"[^>]*?Id="([^"]*)"""")
    private val SHARED = Regex("""<si>(.*?)</si>""", RegexOption.DOT_MATCHES_ALL)
    private val T = Regex("""<t(?:\s[^>]*)?>([^<]*)</t>""")
    private val ROW = Regex("""<row[ >].*?</row>|<row[^>]*/>""", RegexOption.DOT_MATCHES_ALL)
    private val CELL = Regex("""<c\s([^>]*?)(?:/>|>(.*?)</c>)""", RegexOption.DOT_MATCHES_ALL)
    private val V = Regex("""<v>([^<]*)</v>""")
    private val REF = Regex("""\br="([A-Z]{1,3})\d+"""")

    /** The furthest column a gap is filled up to: past it, a cell goes on after the one before. */
    private const val MAX_COLUMN = 200

    /** A workbook's words: each sheet by its name, then its rows, a line each, their cells by tabs. */
    fun xlsx(parts: Map<String, String>): String? {
        val workbook = parts["xl/workbook.xml"] ?: return null
        val relations = parts["xl/_rels/workbook.xml.rels"].orEmpty().let { rels ->
            RELATION.findAll(rels).associate { it.groupValues[1] to it.groupValues[2] } + RELATION_REVERSED.findAll(rels).associate { it.groupValues[2] to it.groupValues[1] }
        }
        val shared = parts["xl/sharedStrings.xml"]?.let { xml -> SHARED.findAll(xml).map { si -> T.findAll(si.groupValues[1]).joinToString("") { unescape(it.groupValues[1]) } }.toList() }.orEmpty()
        val out = StringBuilder()
        SHEET.findAll(workbook).forEach { sheet ->
            val target = relations[sheet.groupValues[2]] ?: return@forEach
            val path = if (target.startsWith("/")) target.removePrefix("/") else "xl/" + target.removePrefix("./")
            val xml = parts[path] ?: return@forEach
            out.append("Sheet “").append(unescape(sheet.groupValues[1])).append("”:\n")
            ROW.findAll(xml).forEach { row ->
                val cells = mutableListOf<String>()
                CELL.findAll(row.value).forEach { cell ->
                    val attributes = cell.groupValues[1]
                    val inner = cell.groupValues[2]
                    val kind = Regex("""\bt="([^"]*)"""").find(attributes)?.groupValues?.get(1)
                    val value = when (kind) {
                        "s" -> V.find(inner)?.groupValues?.get(1)?.toIntOrNull()?.let(shared::getOrNull).orEmpty()
                        "inlineStr" -> T.findAll(inner).joinToString("") { unescape(it.groupValues[1]) }
                        "b" -> if (V.find(inner)?.groupValues?.get(1) == "1") "TRUE" else "FALSE"
                        else -> V.find(inner)?.groupValues?.get(1)?.let(::unescape).orEmpty()
                    }
                    // Its column by its reference (C2 is the third), so a cell left out between two keeps the next in its place.
                    val column = REF.find(attributes)?.groupValues?.get(1)?.fold(0) { n, c -> n * 26 + (c - 'A' + 1) }?.minus(1)
                    if (column != null && column in cells.size..MAX_COLUMN) repeat(column - cells.size) { cells += "" }
                    cells += value
                }
                if (cells.any { it.isNotBlank() }) out.append(cells.joinToString("\t").trimEnd()).append('\n')
            }
            out.append('\n')
        }
        return out.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun unescape(s: String): String = if ('&' !in s) s else s.replace(Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos);""")) { m ->
        when (val e = m.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            else -> runCatching { String(Character.toChars(if (e.startsWith("#x")) e.drop(2).toInt(16) else e.drop(1).toInt())) }.getOrDefault(m.value)
        }
    }
}
