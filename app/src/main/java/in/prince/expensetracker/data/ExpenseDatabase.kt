package in.prince.expensetracker.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.util.Base64

class Converters {
    @TypeConverter fun directionToString(value: TransactionDirection) = value.name
    @TypeConverter fun stringToDirection(value: String) = TransactionDirection.valueOf(value)
    @TypeConverter fun statusToString(value: TransactionStatus) = value.name
    @TypeConverter fun stringToStatus(value: String) = TransactionStatus.valueOf(value)
    @TypeConverter fun sourceToString(value: TransactionSource) = value.name
    @TypeConverter fun stringToSource(value: String) = TransactionSource.valueOf(value)
}

@Database(entities = [Transaction::class, CategoryBudget::class, FinanceProfile::class, RecurringExpense::class], version = 2, exportSchema = true)
@TypeConverters(Converters::class)
abstract class ExpenseDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun budgetDao(): BudgetDao
    abstract fun financeProfileDao(): FinanceProfileDao
    abstract fun recurringExpenseDao(): RecurringExpenseDao

    companion object {
        @Volatile private var INSTANCE: ExpenseDatabase? = null

        fun getInstance(context: Context): ExpenseDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                ExpenseDatabase::class.java,
                "personal_expenses.db"
            ).openHelperFactory(SupportOpenHelperFactory(DatabaseKeyProvider.getPassphrase(context)))
                .addMigrations(MIGRATION_1_2)
                .build().also { INSTANCE = it }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_transactions_sourceReference ON transactions (sourceReference)")
                db.execSQL("CREATE TABLE IF NOT EXISTS finance_profile (id INTEGER NOT NULL PRIMARY KEY, monthlyIncomePaise INTEGER NOT NULL, savingsGoalPaise INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS recurring_expenses (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, merchant TEXT NOT NULL, category TEXT NOT NULL, amountPaise INTEGER NOT NULL, dueDay INTEGER NOT NULL, active INTEGER NOT NULL)")
            }
        }
    }
}

private object DatabaseKeyProvider {
    private const val KEY_ALIAS = "expense_tracker_database_key"
    private const val PREFS = "database_key_material"
    private const val PREF_KEY = "wrapped_passphrase"

    fun getPassphrase(context: Context): ByteArray {
        System.loadLibrary("sqlcipher")
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wrapped = prefs.getString(PREF_KEY, null)
        if (wrapped != null) return decrypt(Base64.decode(wrapped, Base64.NO_WRAP))

        val passphrase = ByteArray(32).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(passphrase)
        val packed = ByteBuffer.allocate(4 + cipher.iv.size + ciphertext.size)
            .putInt(cipher.iv.size).put(cipher.iv).put(ciphertext).array()
        check(prefs.edit().putString(PREF_KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()) {
            "Could not securely store database key"
        }
        return passphrase
    }

    private fun decrypt(packed: ByteArray): ByteArray {
        val buffer = ByteBuffer.wrap(packed)
        val iv = ByteArray(buffer.int).also(buffer::get)
        val ciphertext = ByteArray(buffer.remaining()).also(buffer::get)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
            generateKey()
        }
    }
}
