package in.prince.expensetracker.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class TransactionDirection { EXPENSE, INCOME, TRANSFER }
enum class TransactionStatus { COMPLETED, PENDING, FAILED, REFUNDED }
enum class TransactionSource { MANUAL, STATEMENT, NOTIFICATION }

@Entity(tableName = "transactions", indices = [Index(value = ["sourceReference"], unique = true)])
data class Transaction(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val occurredAt: Long,
    val amountPaise: Long,
    val currency: String = "INR",
    val direction: TransactionDirection = TransactionDirection.EXPENSE,
    val merchant: String,
    val category: String,
    val status: TransactionStatus = TransactionStatus.COMPLETED,
    val source: TransactionSource = TransactionSource.MANUAL,
    val sourceReference: String? = null,
    val sourceApp: String? = null,
    val note: String = "",
    val includedInBudget: Boolean = true,
    val reviewed: Boolean = true,
)

@Entity(tableName = "budgets", primaryKeys = ["monthKey", "category"])
data class CategoryBudget(
    val monthKey: String,
    val category: String,
    val limitPaise: Long,
)

@Entity(tableName = "finance_profile")
data class FinanceProfile(
    @PrimaryKey val id: Int = 1,
    val monthlyIncomePaise: Long = 0,
    val savingsGoalPaise: Long = 0,
)

@Entity(tableName = "recurring_expenses")
data class RecurringExpense(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val dueDay: Int,
    val active: Boolean = true,
)

val DEFAULT_CATEGORIES = listOf(
    "Food", "Groceries", "Transport", "Bills", "Shopping", "Health",
    "Entertainment", "Travel", "Personal", "Uncategorized"
)
