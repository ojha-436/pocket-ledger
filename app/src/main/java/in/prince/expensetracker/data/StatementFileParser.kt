package in.prince.expensetracker.data

import android.util.Xml
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import java.util.Locale
import java.util.zip.ZipInputStream

/** Local-only parser for CSV, Excel Open XML (.xlsx), and text-based PDF statements. */
object StatementFileParser {
    fun parse(bytes: ByteArray, fileName: String, zone: ZoneId = ZoneId.systemDefault()): ParsedStatement = when {
        fileName.endsWith(".xlsx", true) || bytes.startsWithZipSignature() ->
            CsvStatementParser.parse(xlsxToCsv(bytes), zone)
        fileName.endsWith(".pdf", true) || bytes.startsWithPdfSignature() ->
            CsvStatementParser.parse(pdfToCsv(bytes), zone)
        else -> CsvStatementParser.parse(bytes.toString(Charsets.UTF_8), zone)
    }

    private fun xlsxToCsv(bytes: ByteArray): String {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "xl/sharedStrings.xml" || entry.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml"))) {
                    val output = ByteArrayOutputStream()
                    zip.copyTo(output)
                    entries[entry.name] = output.toByteArray()
                }
            }
        }
        val sheet = entries["xl/worksheets/sheet1.xml"] ?: entries.entries
            .firstOrNull { it.key.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }?.value
            ?: error("No worksheet found in Excel file")
        val shared = entries["xl/sharedStrings.xml"]?.let(::readSharedStrings).orEmpty()
        val rows = readSheet(sheet, shared)
        return rows.joinToString("\n") { row -> row.joinToString(",") { csvCell(it) } }
    }

    private fun readSharedStrings(xml: ByteArray): List<String> {
        val parser = Xml.newPullParser().apply { setInput(ByteArrayInputStream(xml), "UTF-8") }
        val values = mutableListOf<String>()
        var current: StringBuilder? = null
        var depth = 0
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> { current = StringBuilder(); depth = 0 }
                    "t" -> depth++
                }
                XmlPullParser.TEXT -> if (depth > 0) current?.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> depth--
                    "si" -> { values += current?.toString().orEmpty(); current = null }
                }
            }
            event = parser.next()
        }
        return values
    }

    private fun readSheet(xml: ByteArray, shared: List<String>): List<List<String>> {
        val parser = Xml.newPullParser().apply { setInput(ByteArrayInputStream(xml), "UTF-8") }
        val result = mutableListOf<List<String>>()
        var currentRow: MutableMap<Int, String>? = null
        var cellColumn = 0
        var cellType = ""
        var inValue = false
        var inInlineText = false
        var cellText = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> currentRow = mutableMapOf()
                    "c" -> {
                        cellColumn = columnIndex(parser.getAttributeValue(null, "r").orEmpty())
                        cellType = parser.getAttributeValue(null, "t").orEmpty()
                        cellText = StringBuilder()
                    }
                    "v" -> inValue = true
                    "t" -> if (cellType == "inlineStr") inInlineText = true
                }
                XmlPullParser.TEXT -> if (inValue || inInlineText) cellText.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "c" -> {
                        val raw = cellText.toString()
                        currentRow?.set(cellColumn, if (cellType == "s") shared.getOrNull(raw.toIntOrNull() ?: -1).orEmpty() else raw)
                    }
                    "row" -> {
                        val row = currentRow.orEmpty()
                        val max = row.keys.maxOrNull() ?: -1
                        result += (0..max).map { row[it].orEmpty() }
                        currentRow = null
                    }
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun columnIndex(reference: String): Int {
        val letters = reference.takeWhile(Char::isLetter).uppercase(Locale.ROOT)
        return letters.fold(0) { value, char -> value * 26 + (char - 'A' + 1) } - 1
    }

    private fun csvCell(value: String): String = "\"${value.replace("\"", "\"\"")}\""

    private fun pdfToCsv(bytes: ByteArray): String {
        val document = PDDocument.load(ByteArrayInputStream(bytes))
        document.use { pdf ->
            val text = PDFTextStripper().apply { sortByPosition = true }.getText(pdf)
            val dateRegex = Regex("\\b(?:\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4}|[A-Za-z]{3,9}\\s+\\d{1,2},?\\s+\\d{4})(?:,?\\s+\\d{1,2}:\\d{2}(?:\\s*[APMapm]{2})?)?\\b")
            val amountRegex = Regex("(?:₹|INR|Rs\\.?\\s*)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
            val bareAmountRegex = Regex("(?<![\\w/])([0-9][0-9,]*\\.[0-9]{2})(?![0-9])")
            val rows = mutableListOf("Date,Description,Amount,Type,Status,Reference")
            text.lineSequence().forEach { line ->
                val date = dateRegex.find(line)?.value ?: return@forEach
                val amountMatch = amountRegex.find(line) ?: bareAmountRegex.findAll(line).lastOrNull() ?: return@forEach
                val amount = amountMatch.groupValues.last()
                val status = when {
                    line.contains("refund", true) || line.contains("reversal", true) -> "refund"
                    line.contains("fail", true) -> "failed"
                    line.contains("pending", true) -> "pending"
                    else -> "success"
                }
                val type = if (line.contains("received", true) || line.contains("credited", true)) "credit" else "debit"
                val reference = Regex("\\b(?:UPI\\s*)?(?:Ref(?:erence)?|UTR|Txn(?:\\s*ID)?)\\s*[:#-]?\\s*([A-Za-z0-9]{8,})", RegexOption.IGNORE_CASE)
                    .find(line)?.groupValues?.getOrNull(1).orEmpty()
                val withoutAmount = line.removeRange(amountMatch.range)
                val withoutDate = dateRegex.find(withoutAmount)?.range?.let(withoutAmount::removeRange) ?: withoutAmount
                val merchant = withoutDate.replace(Regex("₹|INR|Rs\\.?", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("\\s+"), " ").trim().ifBlank { "Statement transaction" }
                rows += listOf(date, merchant, amount, type, status, reference).joinToString(",", transform = ::csvCell)
            }
            if (rows.size == 1) error("No readable transaction rows found in this PDF. It may be scanned or use a different layout.")
            return rows.joinToString("\n")
        }
    }

    private fun ByteArray.startsWithZipSignature() = size >= 4 &&
        this[0] == 0x50.toByte() && this[1] == 0x4b.toByte()

    private fun ByteArray.startsWithPdfSignature() = size >= 4 &&
        this[0] == 0x25.toByte() && this[1] == 0x50.toByte() && this[2] == 0x44.toByte() && this[3] == 0x46.toByte()
}
