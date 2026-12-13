package in.prince.expensetracker.notifications

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import in.prince.expensetracker.ExpenseTrackerApplication
import in.prince.expensetracker.data.Transaction
import in.prince.expensetracker.data.TransactionDirection
import in.prince.expensetracker.data.TransactionSource
import in.prince.expensetracker.data.TransactionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.util.Locale

class TransactionNotificationListenerService : NotificationListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in SUPPORTED_PACKAGES) return
        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val body = buildList {
            extras.getCharSequence("android.text")?.toString()?.let(::add)
            extras.getCharSequence("android.bigText")?.toString()?.let(::add)
            extras.getCharSequenceArray("android.textLines")?.forEach { add(it.toString()) }
        }.distinct().joinToString(" ").trim()
        val content = listOf(title, body).filter(String::isNotBlank).joinToString(" ")
        val parsed = parseNotification(content, sbn.packageName, sbn.postTime) ?: return
        val repository = (application as ExpenseTrackerApplication).repository
        serviceScope.launch {
            runCatching { repository.importTransactions(listOf(parsed)) }
        }
    }

    private fun parseNotification(text: String, packageName: String, timestamp: Long): Transaction? {
        val normalized = text.lowercase(Locale.ROOT)
        if (listOf("otp", "one time password", "verification code").any(normalized::contains)) return null
        val hasPaymentCue = listOf("paid", "payment", "sent", "debited", "credited", "received", "upi", "refund")
            .any(normalized::contains)
        if (!hasPaymentCue) return null
        val match = AMOUNT.find(text) ?: return null
        val paise = runCatching { BigDecimal(match.groupValues[1].replace(",", "")).movePointRight(2).longValueExact() }.getOrNull() ?: return null
        val isRefund = normalized.contains("refund") || normalized.contains("revers")
        val direction = when {
            isRefund -> TransactionDirection.EXPENSE
            listOf("received", "credited").any(normalized::contains) -> TransactionDirection.INCOME
            else -> TransactionDirection.EXPENSE
        }
        val status = when {
            listOf("failed", "declined").any(normalized::contains) -> TransactionStatus.FAILED
            listOf("pending", "processing").any(normalized::contains) -> TransactionStatus.PENDING
            isRefund -> TransactionStatus.REFUNDED
            else -> TransactionStatus.COMPLETED
        }
        val cleaned = text.replace(AMOUNT, " ")
            .replace(Regex("(?i)\\b(paid|payment|sent|debited|credited|received|successful|success|failed|pending|refund|reversal|upi|to|from)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
        return Transaction(
            occurredAt = timestamp,
            amountPaise = paise,
            direction = direction,
            merchant = cleaned.take(80).ifBlank { "UPI transaction" },
            category = "Uncategorized",
            status = status,
            source = TransactionSource.NOTIFICATION,
            sourceReference = "notification:$packageName:$timestamp:${text.hashCode()}",
            sourceApp = packageName,
            includedInBudget = status != TransactionStatus.FAILED && status != TransactionStatus.PENDING,
            reviewed = false,
        )
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private val SUPPORTED_PACKAGES = setOf("net.one97.paytm", "com.paytm.android")
        private val AMOUNT = Regex("(?:₹|INR|Rs\\.?\\s*)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
    }
}
