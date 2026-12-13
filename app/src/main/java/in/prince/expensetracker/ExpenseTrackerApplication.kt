package in.prince.expensetracker

import android.app.Application
import in.prince.expensetracker.data.ExpenseDatabase
import in.prince.expensetracker.data.ExpenseRepository
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class ExpenseTrackerApplication : Application() {
    val database by lazy { ExpenseDatabase.getInstance(this) }
    val repository by lazy {
        ExpenseRepository(database.transactionDao(), database.budgetDao(), database.financeProfileDao(), database.recurringExpenseDao())
    }

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
    }
}
