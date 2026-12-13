package in.prince.expensetracker.data

import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

data class MonthSummary(
    val month: YearMonth,
    val spendingPaise: Long,
    val incomePaise: Long,
    val categorySpending: Map<String, Long>,
    val transactionCount: Int,
)

class ExpenseRepository(
    private val transactions: TransactionDao,
    private val budgets: BudgetDao,
    private val profile: FinanceProfileDao,
    private val recurringExpenses: RecurringExpenseDao,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun observeTransactions(): Flow<List<Transaction>> = transactions.observeAll()

    fun observeBudgets(month: YearMonth): Flow<List<CategoryBudget>> = budgets.observeMonth(month.toString())
    fun observeProfile(): Flow<FinanceProfile?> = profile.observe()
    fun observeRecurringExpenses(): Flow<List<RecurringExpense>> = recurringExpenses.observeActive()

    suspend fun add(transaction: Transaction): Long = transactions.insert(transaction)

    suspend fun update(transaction: Transaction) = transactions.update(transaction)

    suspend fun delete(transaction: Transaction) = transactions.delete(transaction)

    suspend fun deleteAll() = transactions.deleteAll()

    suspend fun setBudget(month: YearMonth, category: String, limitPaise: Long) {
        budgets.upsert(CategoryBudget(month.toString(), category, limitPaise.coerceAtLeast(0)))
    }

    suspend fun saveProfile(monthlyIncomePaise: Long, savingsGoalPaise: Long) {
        profile.save(FinanceProfile(monthlyIncomePaise = monthlyIncomePaise.coerceAtLeast(0), savingsGoalPaise = savingsGoalPaise.coerceAtLeast(0)))
    }

    suspend fun addRecurringExpense(expense: RecurringExpense) { recurringExpenses.insert(expense) }
    suspend fun deleteRecurringExpense(expense: RecurringExpense) { recurringExpenses.delete(expense) }

    suspend fun importTransactions(rows: List<Transaction>): ImportResult {
        var duplicates = 0
        val seenReferences = mutableSetOf<String>()
        val accepted = rows.filter { row ->
            val reference = row.sourceReference
            val duplicate = reference != null && (!seenReferences.add(reference) || transactions.hasReference(reference))
            if (duplicate) duplicates++
            !duplicate
        }
        val inserted = transactions.insertAll(accepted).count { it != -1L }
        return ImportResult(imported = inserted, duplicates = duplicates + accepted.size - inserted)
    }

    fun summarize(rows: List<Transaction>, month: YearMonth): MonthSummary {
        val inMonth = rows.filter { row ->
            Instant.ofEpochMilli(row.occurredAt).atZone(zone).let {
                YearMonth.of(it.year, it.month) == month
            }
        }
        val countable = inMonth.filter {
            it.status != TransactionStatus.FAILED && it.status != TransactionStatus.PENDING && it.includedInBudget
        }
        val expenses = countable.filter { it.direction == TransactionDirection.EXPENSE }
        val income = countable.filter { it.direction == TransactionDirection.INCOME }
        val refunds = countable.filter { it.status == TransactionStatus.REFUNDED }
        val spending = expenses.filter { it.status != TransactionStatus.REFUNDED }.sumOf { it.amountPaise } - refunds.sumOf { it.amountPaise }
        val categoryTotals = mutableMapOf<String, Long>()
        countable.filter { it.direction != TransactionDirection.TRANSFER }.forEach { row ->
            val amount = if (row.status == TransactionStatus.REFUNDED || row.direction == TransactionDirection.INCOME) {
                -row.amountPaise
            } else row.amountPaise
            if (row.status == TransactionStatus.REFUNDED || row.direction == TransactionDirection.EXPENSE) {
                categoryTotals[row.category] = (categoryTotals[row.category] ?: 0L) + amount
            }
        }
        return MonthSummary(
            month = month,
            spendingPaise = spending.coerceAtLeast(0),
            incomePaise = income.sumOf { it.amountPaise },
            categorySpending = categoryTotals.filterValues { it > 0 },
            transactionCount = countable.size,
        )
    }

    fun suggestedBudget(rows: List<Transaction>, category: String, targetMonth: YearMonth): Long {
        val historicalMonths = (1L..3L).map { targetMonth.minusMonths(it) }
        val monthAmounts = historicalMonths.map { period ->
            val valid = rows.filter { row ->
                Instant.ofEpochMilli(row.occurredAt).atZone(zone).let { YearMonth.of(it.year, it.month) == period } &&
                    row.includedInBudget && row.status != TransactionStatus.PENDING && row.status != TransactionStatus.FAILED &&
                    row.direction == TransactionDirection.EXPENSE
            }
            if (valid.isEmpty()) null else valid.filter { it.category == category }.sumOf { row ->
                if (row.status == TransactionStatus.REFUNDED) -row.amountPaise else row.amountPaise
            }.coerceAtLeast(0)
        }.filterNotNull()
        if (monthAmounts.isEmpty()) return 0L
        val average = monthAmounts.sum() / monthAmounts.size
        val nearestHundredRupees = 10_000L
        return ((average + nearestHundredRupees / 2) / nearestHundredRupees) * nearestHundredRupees
    }
}

data class ImportResult(val imported: Int, val duplicates: Int)
