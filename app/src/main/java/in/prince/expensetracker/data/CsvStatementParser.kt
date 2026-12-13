package in.prince.expensetracker.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ParsedStatement(val transactions: List<Transaction>, val skippedRows: Int)

/** Parses a reviewable CSV export. Parsing stays local and never uploads the source file. */
object CsvStatementParser {
    private val dateFormats = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE_TIME,
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd/MM/yyyy hh:mm a", Locale.ROOT),
        DateTimeFormatter.ofPattern("dd-MM-yyyy hh:mm a", Locale.ROOT),
        DateTimeFormatter.ofPattern("d MMM yyyy, hh:mm a", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("MMM dd, yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT),
        DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm", Locale.ROOT),
        DateTimeFormatter.ofPattern("d/M/yy", Locale.ROOT),
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT),
        DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ROOT),
    )

    fun parse(text: String, zone: ZoneId = ZoneId.systemDefault()): ParsedStatement {
        val rows = parseCsv(text).filter { row -> row.any(String::isNotBlank) }
        if (rows.size < 2) return ParsedStatement(emptyList(), rows.size)

        val headers = rows.first().map { normalize(it) }
        fun column(vararg names: String) = headers.indexOfFirst { h -> names.any { h.contains(normalize(it)) } }
        val dateCol = column("date", "time")
        val amountCol = column("amount", "total")
        val merchantCol = column("merchant", "description", "payee", "recipient", "name", "detail")
        val referenceCol = column("reference", "txn id", "transaction id", "upi ref", "utr")
        val directionCol = column("direction", "type", "debit credit", "transaction type")
        val statusCol = column("status")
        val categoryCol = column("category")
        if (dateCol < 0 || amountCol < 0 || merchantCol < 0) {
            return ParsedStatement(emptyList(), rows.size - 1)
        }

        var skipped = 0
        val transactions = rows.drop(1).mapNotNull { cells ->
            try {
                val date = cells.getOrNull(dateCol)?.trim().orEmpty().parseDate(zone)
                val amount = cells.getOrNull(amountCol)?.trim().orEmpty()
                    .replace(",", "").replace("₹", "").replace("INR", "", true).trim()
                    .toBigDecimal().abs().movePointRight(2).longValueExact()
                val merchant = cells.getOrNull(merchantCol)?.trim().orEmpty().ifBlank { "Unknown" }
                val directionText = cells.getOrNull(directionCol)?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val statusText = cells.getOrNull(statusCol)?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val direction = when {
                    statusText.contains("refund") || statusText.contains("revers") -> TransactionDirection.EXPENSE
                    directionText.contains("credit") || directionText.contains("received") || directionText.contains("income") -> TransactionDirection.INCOME
                    directionText.contains("transfer") || directionText.contains("self") -> TransactionDirection.TRANSFER
                    else -> TransactionDirection.EXPENSE
                }
                val status = when {
                    statusText.contains("fail") || statusText.contains("declin") -> TransactionStatus.FAILED
                    statusText.contains("pend") || statusText.contains("process") -> TransactionStatus.PENDING
                    statusText.contains("refund") || statusText.contains("revers") -> TransactionStatus.REFUNDED
                    else -> TransactionStatus.COMPLETED
                }
                val category = cells.getOrNull(categoryCol)?.trim().orEmpty()
                    .ifBlank { categorize(merchant) }
                Transaction(
                    occurredAt = date,
                    amountPaise = amount,
                    direction = direction,
                    merchant = merchant,
                    category = category,
                    status = status,
                    source = TransactionSource.STATEMENT,
                    sourceReference = cells.getOrNull(referenceCol)?.trim()?.takeIf(String::isNotBlank),
                    includedInBudget = direction != TransactionDirection.TRANSFER,
                    reviewed = false,
                )
            } catch (_: Exception) {
                skipped++
                null
            }
        }
        return ParsedStatement(transactions, skipped)
    }

    private fun String.parseDate(zone: ZoneId): Long {
        val value = trim()
        value.toDoubleOrNull()?.takeIf { it in 20_000.0..80_000.0 }?.let { serial ->
            val date = LocalDate.of(1899, 12, 30).plusDays(serial.toLong())
            val millis = ((serial - serial.toLong()) * 86_400_000).toLong()
            return date.atStartOfDay(zone).toInstant().toEpochMilli() + millis
        }
        for (formatter in dateFormats) {
            try {
                val local = if (formatter == DateTimeFormatter.ISO_LOCAL_DATE_TIME || value.contains(":")) {
                    LocalDateTime.parse(value, formatter)
                } else {
                    LocalDate.parse(value, formatter).atStartOfDay()
                }
                return local.atZone(zone).toInstant().toEpochMilli()
            } catch (_: Exception) { /* try the next known export format */ }
        }
        throw IllegalArgumentException("Unsupported date")
    }

    private fun categorize(merchant: String): String {
        val name = merchant.lowercase(Locale.ROOT)
        return when {
            listOf("swiggy", "zomato", "restaurant", "cafe", "food").any(name::contains) -> "Food"
            listOf("grocery", "supermarket", "mart", "zepto", "blinkit", "instamart").any(name::contains) -> "Groceries"
            listOf("uber", "ola", "metro", "fuel", "petrol", "bus").any(name::contains) -> "Transport"
            listOf("electricity", "water", "broadband", "mobile", "bill").any(name::contains) -> "Bills"
            else -> "Uncategorized"
        }
    }

    private fun normalize(value: String) = value.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

    private fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' && quoted && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { row.add(cell.toString()); cell.clear() }
                (c == '\n' || c == '\r') && !quoted -> {
                    if (c == '\r' && text.getOrNull(i + 1) == '\n') i++
                    row.add(cell.toString()); cell.clear(); rows.add(row); row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        row.add(cell.toString())
        if (row.any(String::isNotEmpty)) rows.add(row)
        return rows
    }
}
