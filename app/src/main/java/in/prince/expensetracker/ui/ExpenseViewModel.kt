package in.prince.expensetracker.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import in.prince.expensetracker.data.CategoryBudget
import in.prince.expensetracker.data.ExpenseRepository
import in.prince.expensetracker.data.MonthSummary
import in.prince.expensetracker.data.Transaction
import in.prince.expensetracker.data.FinanceProfile
import in.prince.expensetracker.data.RecurringExpense
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth

class ExpenseViewModel(private val repository: ExpenseRepository) : ViewModel() {
    val month: YearMonth = YearMonth.now()
    val transactions: StateFlow<List<Transaction>> = repository.observeTransactions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val budgets: StateFlow<List<CategoryBudget>> = repository.observeBudgets(month)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val nextBudgets: StateFlow<List<CategoryBudget>> = repository.observeBudgets(month.plusMonths(1))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val profile: StateFlow<FinanceProfile?> = repository.observeProfile()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val recurringExpenses: StateFlow<List<RecurringExpense>> = repository.observeRecurringExpenses()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun summary(rows: List<Transaction>, targetMonth: YearMonth = month): MonthSummary = repository.summarize(rows, targetMonth)

    fun suggestedBudget(rows: List<Transaction>, category: String): Long =
        repository.suggestedBudget(rows, category, month.plusMonths(1))

    fun add(transaction: Transaction, onSaved: () -> Unit = {}) = viewModelScope.launch {
        repository.add(transaction)
        onSaved()
    }

    fun delete(transaction: Transaction) = viewModelScope.launch { repository.delete(transaction) }

    fun update(transaction: Transaction, onSaved: () -> Unit = {}) = viewModelScope.launch {
        repository.update(transaction)
        onSaved()
    }

    fun deleteAll(onDone: () -> Unit = {}) = viewModelScope.launch {
        repository.deleteAll()
        onDone()
    }

    fun saveBudget(category: String, rupees: String, targetMonth: YearMonth = month, onSaved: () -> Unit = {}) = viewModelScope.launch {
        val paise = rupees.toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: 0L
        repository.setBudget(targetMonth, category, paise)
        onSaved()
    }

    fun saveProfile(income: String, savingsGoal: String, onSaved: () -> Unit = {}) = viewModelScope.launch {
        val incomePaise = income.toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: 0L
        val savingsPaise = savingsGoal.toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: 0L
        repository.saveProfile(incomePaise, savingsPaise)
        onSaved()
    }

    fun addRecurring(expense: RecurringExpense, onSaved: () -> Unit = {}) = viewModelScope.launch {
        repository.addRecurringExpense(expense)
        onSaved()
    }

    fun deleteRecurring(expense: RecurringExpense) = viewModelScope.launch { repository.deleteRecurringExpense(expense) }

    fun import(rows: List<Transaction>, onDone: (Int, Int) -> Unit) = viewModelScope.launch {
        val result = repository.importTransactions(rows)
        onDone(result.imported, result.duplicates)
    }
}
