package in.prince.expensetracker.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY occurredAt DESC, id DESC")
    fun observeAll(): Flow<List<Transaction>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: Transaction): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(transactions: List<Transaction>): List<Long>

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE sourceReference = :reference)")
    suspend fun hasReference(reference: String): Boolean

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): Transaction?

    @androidx.room.Update
    suspend fun update(transaction: Transaction)

    @Delete
    suspend fun delete(transaction: Transaction)

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE monthKey = :monthKey")
    fun observeMonth(monthKey: String): Flow<List<CategoryBudget>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: CategoryBudget)
}

@Dao
interface FinanceProfileDao {
    @Query("SELECT * FROM finance_profile WHERE id = 1 LIMIT 1")
    fun observe(): Flow<FinanceProfile?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(profile: FinanceProfile)
}

@Dao
interface RecurringExpenseDao {
    @Query("SELECT * FROM recurring_expenses WHERE active = 1 ORDER BY dueDay, merchant")
    fun observeActive(): Flow<List<RecurringExpense>>

    @Insert
    suspend fun insert(expense: RecurringExpense): Long

    @Delete
    suspend fun delete(expense: RecurringExpense)
}
