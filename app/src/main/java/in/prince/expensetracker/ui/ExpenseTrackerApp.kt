package in.prince.expensetracker.ui

import android.content.Intent
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.io.OutputStreamWriter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SsidChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import in.prince.expensetracker.ai.LocalModelManager
import in.prince.expensetracker.data.DEFAULT_CATEGORIES
import in.prince.expensetracker.data.ExpenseRepository
import in.prince.expensetracker.data.Transaction
import in.prince.expensetracker.data.TransactionDirection
import in.prince.expensetracker.data.FinanceProfile
import in.prince.expensetracker.data.RecurringExpense
import in.prince.expensetracker.data.StatementFileParser
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private enum class Page(val label: String) { HOME("Overview"), ACTIVITY("Activity"), BUDGET("Budgets"), SETTINGS("Settings") }

@Composable
@androidx.compose.material3.ExperimentalMaterial3Api
fun ExpenseTrackerApp(repository: ExpenseRepository) {
    val vm: ExpenseViewModel = viewModel(factory = ExpenseViewModelFactory(repository))
    val rows by vm.transactions.collectAsState()
    val budgets by vm.budgets.collectAsState()
    val nextBudgets by vm.nextBudgets.collectAsState()
    val profile by vm.profile.collectAsState()
    val recurringExpenses by vm.recurringExpenses.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.HOME.name) }
    var addTransaction by remember { mutableStateOf(false) }
    var editingTransaction by remember { mutableStateOf<Transaction?>(null) }
    var pendingImport by remember { mutableStateOf<List<Transaction>?>(null) }
    var skippedImportRows by remember { mutableStateOf(0) }
    var editingBudget by remember { mutableStateOf<String?>(null) }
    var suggestedBudgetPaise by remember { mutableStateOf<Long?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var addRecurring by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val modelManager = remember { LocalModelManager(context) }
    var modelInstalled by remember { mutableStateOf(modelManager.isInstalled) }
    var modelLoading by remember { mutableStateOf(false) }
    var generatedInsight by remember { mutableStateOf<String?>(null) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            modelLoading = true
            runCatching { modelManager.install(uri) }
                .onSuccess { size ->
                    modelInstalled = true
                    snackbar.showSnackbar("Local model saved (${size / 1_000_000} MB)")
                }
                .onFailure { snackbar.showSnackbar(it.message ?: "Could not save model") }
            modelLoading = false
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                OutputStreamWriter(stream, Charsets.UTF_8).use { writer -> writer.write(transactionsCsv(rows)) }
            } ?: error("Could not write the export")
        }.onSuccess {
            scope.launch { snackbar.showSnackbar("Transaction export saved") }
        }.onFailure {
            scope.launch { snackbar.showSnackbar("Could not save export") }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val parsed = withContext(Dispatchers.IO) { runCatching {
                val fileName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else "statement.csv"
                } ?: "statement.csv"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Could not open this file")
                require(bytes.size <= 25 * 1024 * 1024) { "Statement is too large to import (limit 25 MB)." }
                StatementFileParser.parse(bytes, fileName)
            } }
            parsed.onSuccess { result ->
                pendingImport = result.transactions
                skippedImportRows = result.skippedRows
                if (result.transactions.isEmpty()) {
                    scope.launch { snackbar.showSnackbar("No rows could be read. Check the date, amount and merchant columns. Scanned PDFs are not supported.") }
                }
            }.onFailure {
                scope.launch { snackbar.showSnackbar("Could not read that file") }
            }
        }
    }
    val month = YearMonth.now()
    val summary = vm.summary(rows)
    val previousSummary = vm.summary(rows, month.minusMonths(1))
    val suggestions = remember(rows, month, profile, recurringExpenses) {
        val raw = DEFAULT_CATEGORIES.associateWith { vm.suggestedBudget(rows, it) }
        val total = raw.values.sum()
        val available = (profile?.monthlyIncomePaise ?: 0L) - recurringExpenses.sumOf { it.amountPaise } - (profile?.savingsGoalPaise ?: 0L)
        if (profile != null && profile.monthlyIncomePaise > 0 && total > available.coerceAtLeast(0) && total > 0) {
            raw.mapValues { (_, value) ->
                val scaled = java.math.BigDecimal.valueOf(value).multiply(java.math.BigDecimal.valueOf(available.coerceAtLeast(0)))
                    .divide(java.math.BigDecimal.valueOf(total), 0, java.math.RoundingMode.DOWN).toLong()
                (scaled / 10_000) * 10_000
            }
        } else raw
    }

    Scaffold(
        topBar = { TopAppBar(title = {
            Column {
                Text("Pocket Ledger", fontWeight = FontWeight.Bold)
                Text(month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " ${month.year}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Page.entries.forEach { item ->
                    val icon = when (item) {
                        Page.HOME -> Icons.Default.Home
                        Page.ACTIVITY -> Icons.Default.ReceiptLong
                        Page.BUDGET -> Icons.Default.SsidChart
                        Page.SETTINGS -> Icons.Default.Settings
                    }
                    NavigationBarItem(
                        selected = page == item.name,
                        onClick = { page = item.name },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (page != Page.SETTINGS.name) FloatingActionButton(onClick = { addTransaction = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add transaction")
            }
        },
    ) { insets ->
        when (Page.valueOf(page)) {
            Page.HOME -> OverviewPage(
                rows = rows,
                summary = summary,
                previousSummary = previousSummary,
                budgets = budgets,
                month = month,
                modifier = Modifier.padding(insets),
                onSeeActivity = { page = Page.ACTIVITY.name },
            )
            Page.ACTIVITY -> ActivityPage(
                rows = rows,
                modifier = Modifier.padding(insets),
                onImport = { importer.launch(arrayOf("text/*", "application/pdf", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-excel", "application/octet-stream")) },
                onDelete = vm::delete,
                onEdit = { editingTransaction = it },
                onAdd = { addTransaction = true },
            )
            Page.BUDGET -> BudgetPage(
                rows = rows,
                budgets = nextBudgets,
                suggestions = suggestions,
                summary = summary,
                previousSummary = previousSummary,
                month = month,
                profile = profile,
                recurringExpenses = recurringExpenses,
                modifier = Modifier.padding(insets),
                onEdit = { category, suggested -> editingBudget = category; suggestedBudgetPaise = suggested },
                modelInstalled = modelInstalled,
                modelLoading = modelLoading,
                generatedInsight = generatedInsight,
                onGenerate = {
                    if (!modelInstalled) {
                        scope.launch { snackbar.showSnackbar("Choose a .litertlm model in Settings to generate an AI summary") }
                    } else {
                        val categoryLines = summary.categorySpending.entries.sortedByDescending { it.value }
                            .joinToString("\n") { "${it.key}: ${money(it.value)}" }
                        val fixedCosts = recurringExpenses.sumOf { it.amountPaise }
                        val prompt = "Summarize this ${month.month} ${month.year} expense report and suggest an optional next-month category budget. " +
                            "Use only these computed figures and do not invent amounts. Spending total: ${money(summary.spendingPaise)}. " +
                            "Recorded income total: ${money(summary.incomePaise)}. Declared monthly income: ${money(profile?.monthlyIncomePaise ?: 0L)}. " +
                            "Recurring monthly expenses: ${money(fixedCosts)}. Savings goal: ${money(profile?.savingsGoalPaise ?: 0L)}. " +
                            "Next month is ${month.plusMonths(1)}. Category spending:\n$categoryLines\nExisting next-month limits:\n" +
                            nextBudgets.joinToString("\n") { "${it.category}: ${money(it.limitPaise)}" }
                        scope.launch {
                            modelLoading = true
                            generatedInsight = null
                            runCatching { modelManager.summarize(prompt) }
                                .onSuccess { generatedInsight = it }
                                .onFailure { snackbar.showSnackbar(it.message ?: "Local model could not generate a summary") }
                            modelLoading = false
                        }
                    }
                },
            )
            Page.SETTINGS -> SettingsPage(
                modifier = Modifier.padding(insets),
                onDelete = { confirmDelete = true },
                modelInstalled = modelInstalled,
                onExport = { exporter.launch("expense-transactions.csv") },
                profile = profile,
                recurringExpenses = recurringExpenses,
                onSaveProfile = { income, savings -> vm.saveProfile(income, savings) { scope.launch { snackbar.showSnackbar("Planning details saved") } } },
                onAddRecurring = { addRecurring = true },
                onDeleteRecurring = vm::deleteRecurring,
                onChooseModel = { modelPicker.launch(arrayOf("application/octet-stream", "*/*")) },
                onRemoveModel = {
                    scope.launch { modelManager.remove(); modelInstalled = false; generatedInsight = null }
                },
                onManageNotifications = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                },
            )
        }
    }

    if (addTransaction) AddTransactionDialog(
        onDismiss = { addTransaction = false },
        onSave = { transaction -> vm.add(transaction) { addTransaction = false } },
    )
    if (addRecurring) AddRecurringExpenseDialog(
        onDismiss = { addRecurring = false },
        onSave = { expense -> vm.addRecurring(expense) { addRecurring = false } },
    )
    editingTransaction?.let { initial ->
        AddTransactionDialog(
            initial = initial,
            onDismiss = { editingTransaction = null },
            onSave = { updated -> vm.update(updated) { editingTransaction = null } },
        )
    }
    pendingImport?.let { imported ->
        ImportPreviewDialog(
            rows = imported,
            existingRows = rows,
            skipped = skippedImportRows,
            onDismiss = { pendingImport = null },
            onConfirm = {
                vm.import(imported) { count, duplicates ->
                    pendingImport = null
                    scope.launch { snackbar.showSnackbar("Imported $count transactions${if (duplicates > 0) " · skipped $duplicates duplicates" else ""}") }
                }
            },
        )
    }
    editingBudget?.let { category ->
        BudgetEditDialog(
            category = category,
            existingPaise = nextBudgets.firstOrNull { it.category == category }?.limitPaise ?: suggestedBudgetPaise,
            onDismiss = { editingBudget = null; suggestedBudgetPaise = null },
            onSave = { amount -> vm.saveBudget(category, amount, vm.month.plusMonths(1)) { editingBudget = null; suggestedBudgetPaise = null } },
        )
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete all transactions?") },
        text = { Text("This removes the local ledger permanently. Your budget settings will remain.") },
        confirmButton = {
            TextButton(onClick = {
                vm.deleteAll { confirmDelete = false; scope.launch { snackbar.showSnackbar("Transactions deleted") } }
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun OverviewPage(
    rows: List<Transaction>,
    summary: in.prince.expensetracker.data.MonthSummary,
    previousSummary: in.prince.expensetracker.data.MonthSummary,
    budgets: List<in.prince.expensetracker.data.CategoryBudget>,
    month: YearMonth,
    modifier: Modifier = Modifier,
    onSeeActivity: () -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { Spacer(Modifier.height(2.dp)) }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(28.dp)) {
                Column(Modifier.fillMaxWidth().padding(22.dp)) {
                    Text("TOTAL SPENT THIS MONTH", color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(money(summary.spendingPaise), color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    val difference = summary.spendingPaise - previousSummary.spendingPaise
                    Text(
                        if (previousSummary.spendingPaise == 0L) "No spend recorded last month" else
                            (if (difference > 0) "↑ " else if (difference < 0) "↓ " else "") + money(kotlin.math.abs(difference)) + " vs last month",
                        color = Color.White.copy(alpha = .76f), style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        SummaryMetric("Transactions", "${summary.transactionCount}")
                        SummaryMetric("Money in", money(summary.incomePaise))
                        SummaryMetric("Categories", "${summary.categorySpending.size}")
                    }
                }
            }
        }
        item {
            SectionHeading("Category breakdown", "${month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${month.year}")
        }
        if (summary.categorySpending.isEmpty()) item { EmptyState("Your spending will show up here", "Add a transaction or import a statement to get started.") }
        items(summary.categorySpending.toList().sortedByDescending { it.second }.take(6), key = { it.first }) { (category, amount) ->
            CategoryRow(category, amount, amount.toFloat() / summary.spendingPaise.coerceAtLeast(1))
        }
        item {
            val totalBudget = budgets.sumOf { it.limitPaise }
            if (totalBudget > 0) {
                val progress = (summary.spendingPaise.toFloat() / totalBudget).coerceIn(0f, 1f)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Text("Monthly budget", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape))
                        Spacer(Modifier.height(8.dp))
                        Text("${money(summary.spendingPaise)} of ${money(totalBudget)}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item {
            SectionHeading("Recent activity", "")
        }
        items(rows.take(4), key = { it.id }) { TransactionRow(it) }
        item {
            OutlinedButton(onClick = onSeeActivity, modifier = Modifier.fillMaxWidth()) { Text("See all activity") }
            Spacer(Modifier.height(88.dp))
        }
    }
}

@Composable
private fun SummaryMetric(label: String, value: String) {
    Column {
        Text(value, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(label, color = Color.White.copy(alpha = .72f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SectionHeading(title: String, trailing: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (trailing.isNotBlank()) Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun CategoryRow(category: String, amount: Long, progress: Float) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(category, fontWeight = FontWeight.SemiBold)
            Text(money(amount), fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(7.dp))
        LinearProgressIndicator(progress = { progress.coerceIn(.04f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
    }
}

@Composable
private fun ActivityPage(
    rows: List<Transaction>,
    modifier: Modifier = Modifier,
    onImport: () -> Unit,
    onDelete: (Transaction) -> Unit,
    onEdit: (Transaction) -> Unit,
    onAdd: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filteredRows = remember(rows, query) {
        val term = query.trim().lowercase(Locale.ROOT)
        if (term.isEmpty()) rows else rows.filter {
            it.merchant.lowercase(Locale.ROOT).contains(term) || it.category.lowercase(Locale.ROOT).contains(term) ||
                it.note.lowercase(Locale.ROOT).contains(term) || it.amountPaise.toString().contains(term)
        }
    }
    Column(modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onImport, modifier = Modifier.weight(1f)) { Text("Import CSV") }
            OutlinedButton(onClick = onAdd, modifier = Modifier.weight(1f)) { Text("Add manually") }
        }
        Text("CSV, Excel and text-based PDF statements are read on this device. Imported rows are marked for review.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(query, { query = it }, label = { Text("Search merchant, category or amount") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        Spacer(Modifier.height(12.dp))
        if (filteredRows.isEmpty()) EmptyState(if (rows.isEmpty()) "No transactions yet" else "No matches", if (rows.isEmpty()) "Add an expense or import your Paytm transaction statement." else "Try a different merchant, category or amount.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filteredRows, key = { it.id }) { row ->
                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TransactionRow(row, Modifier.weight(1f))
                        TextButton(onClick = { onEdit(row) }) { Text(if (row.reviewed) "Edit" else "Review") }
                        TextButton(onClick = { onDelete(row) }) { Icon(Icons.Default.DeleteOutline, contentDescription = "Delete transaction", tint = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            item { Spacer(Modifier.height(84.dp)) }
        }
    }
}

@Composable
private fun TransactionRow(transaction: Transaction, modifier: Modifier = Modifier) {
    val day = remember(transaction.occurredAt) {
        Instant.ofEpochMilli(transaction.occurredAt).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    }
    Row(modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(transaction.merchant, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${transaction.category} · $day${if (!transaction.reviewed) " · Review" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            (if (transaction.direction == TransactionDirection.INCOME) "+" else "−") + money(transaction.amountPaise),
            color = if (transaction.direction == TransactionDirection.INCOME) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun BudgetPage(
    rows: List<Transaction>,
    budgets: List<in.prince.expensetracker.data.CategoryBudget>,
    suggestions: Map<String, Long>,
    summary: in.prince.expensetracker.data.MonthSummary,
    previousSummary: in.prince.expensetracker.data.MonthSummary,
    month: YearMonth,
    profile: FinanceProfile?,
    recurringExpenses: List<RecurringExpense>,
    modifier: Modifier = Modifier,
    onEdit: (String, Long) -> Unit,
    modelInstalled: Boolean,
    modelLoading: Boolean,
    generatedInsight: String?,
    onGenerate: () -> Unit,
) {
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Spacer(Modifier.height(4.dp))
            Text("${month.plusMonths(1).month.getDisplayName(TextStyle.FULL, Locale.getDefault())} plan", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Set a limit for each category. Suggestions are calculated from your own history.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (profile != null || recurringExpenses.isNotEmpty()) {
                val fixedCosts = recurringExpenses.sumOf { it.amountPaise }
                val available = (profile?.monthlyIncomePaise ?: 0L) - fixedCosts - (profile?.savingsGoalPaise ?: 0L)
                Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Monthly plan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Income ${money(profile?.monthlyIncomePaise ?: 0L)} · fixed bills ${money(fixedCosts)} · savings goal ${money(profile?.savingsGoalPaise ?: 0L)}", style = MaterialTheme.typography.bodySmall)
                        if (profile != null) Text("Available after fixed costs and savings: ${money(available.coerceAtLeast(0))}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (rows.isNotEmpty()) {
                val top = summary.categorySpending.maxByOrNull { it.value }
                val previous = previousSummary.spendingPaise
                val change = summary.spendingPaise - previous
                val trend = if (previous == 0L) "" else " Total spend is ${money(kotlin.math.abs(change))} ${if (change > 0) "higher" else "lower"} than last month."
                val sentence = (if (top == null) "Your spending is spread across ${summary.categorySpending.size} categories." else
                    "${top.key} is your largest category this month at ${money(top.value)}.") + trend
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(18.dp)) {
                        Text(if (generatedInsight == null) "MONTHLY INSIGHT" else "LOCAL AI SUMMARY", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(generatedInsight ?: sentence, style = MaterialTheme.typography.bodyLarge)
                        Text(if (modelInstalled) "Optional suggestion · figures are calculated by the app" else "Summary calculated on this device", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                        if (modelInstalled) {
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = onGenerate, enabled = !modelLoading) { Text(if (modelLoading) "Generating…" else "Generate local AI summary") }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        items(DEFAULT_CATEGORIES, key = { it }) { category ->
            val limit = budgets.firstOrNull { it.category == category }?.limitPaise ?: 0L
            val spent = summary.categorySpending[category] ?: 0L
            val suggestion = suggestions[category] ?: 0L
            val ratio = if (limit > 0) (spent.toFloat() / limit).coerceIn(0f, 1f) else 0f
            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(category, fontWeight = FontWeight.SemiBold)
                            Text(if (limit == 0L) "No next-month limit · ${money(spent)} spent this month" else "Limit ${money(limit)} · ${money(spent)} spent this month", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (limit == 0L && suggestion > 0L) Text("Suggested ${money(suggestion)} from recent spending", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        TextButton(onClick = { onEdit(category, suggestion) }) { Text(if (limit == 0L) "Set limit" else "Edit") }
                    }
                    if (limit > 0) LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = if (spent > limit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
            }
        }
        item { Spacer(Modifier.height(84.dp)) }
    }
}

@Composable
private fun SettingsPage(
    modifier: Modifier = Modifier,
    onDelete: () -> Unit,
    modelInstalled: Boolean,
    onExport: () -> Unit,
    profile: FinanceProfile?,
    recurringExpenses: List<RecurringExpense>,
    onSaveProfile: (String, String) -> Unit,
    onAddRecurring: () -> Unit,
    onDeleteRecurring: (RecurringExpense) -> Unit,
    onChooseModel: () -> Unit,
    onRemoveModel: () -> Unit,
    onManageNotifications: () -> Unit,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Your data stays here", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Transactions are stored in this app on this device. Statement import works without a bank login. Notification capture is off until you enable it in Android settings; no cloud sync is used.", style = MaterialTheme.typography.bodyLarge)
        PlanningSettingsCard(profile, recurringExpenses, onSaveProfile, onAddRecurring, onDeleteRecurring)
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(18.dp)) {
                Text("Local AI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(if (modelInstalled) "A local model is installed. It runs only when you request a summary." else "Choose a compatible .litertlm model file to enable offline summaries. The model is stored on this device.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                    Button(onClick = onChooseModel) { Text(if (modelInstalled) "Replace model" else "Choose model") }
                    if (modelInstalled) TextButton(onClick = onRemoveModel) { Text("Remove") }
                }
            }
        }
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(18.dp)) {
                Text("Paytm notifications", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Optional capture for matching Paytm payment alerts. Android notification access can expose other notification content to this app; processing is limited to Paytm package names and happens locally.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                OutlinedButton(onClick = onManageNotifications, modifier = Modifier.padding(top = 8.dp)) { Text("Manage notification access") }
            }
        }
        Spacer(Modifier.height(4.dp))
        OutlinedButton(onClick = onExport) { Text("Export transactions as CSV") }
        OutlinedButton(onClick = onDelete, border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)) {
            Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text("Delete all transactions", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun PlanningSettingsCard(
    profile: FinanceProfile?,
    recurringExpenses: List<RecurringExpense>,
    onSaveProfile: (String, String) -> Unit,
    onAddRecurring: () -> Unit,
    onDeleteRecurring: (RecurringExpense) -> Unit,
) {
    var income by remember(profile?.monthlyIncomePaise) { mutableStateOf(profile?.monthlyIncomePaise?.let { java.math.BigDecimal.valueOf(it, 2).toPlainString() }.orEmpty()) }
    var savings by remember(profile?.savingsGoalPaise) { mutableStateOf(profile?.savingsGoalPaise?.let { java.math.BigDecimal.valueOf(it, 2).toPlainString() }.orEmpty()) }
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Planning preferences", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Used to estimate how much is available after fixed bills and savings.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(income, { income = it }, label = { Text("Monthly income in ₹") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(savings, { savings = it }, label = { Text("Monthly savings goal in ₹") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = { onSaveProfile(income, savings) }) { Text("Save planning preferences") }
            Divider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Recurring monthly bills", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                TextButton(onClick = onAddRecurring) { Text("Add bill") }
            }
            if (recurringExpenses.isEmpty()) Text("No recurring bills saved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            recurringExpenses.forEach { bill ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(bill.merchant, fontWeight = FontWeight.SemiBold)
                        Text("${bill.category} · day ${bill.dueDay} · ${money(bill.amountPaise)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onDeleteRecurring(bill) }) { Text("Remove") }
                }
            }
        }
    }
}

@Composable
private fun AddRecurringExpenseDialog(onDismiss: () -> Unit, onSave: (RecurringExpense) -> Unit) {
    var merchant by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("Bills") }
    var amount by rememberSaveable { mutableStateOf("") }
    var dueDay by rememberSaveable { mutableStateOf("1") }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add recurring bill") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(merchant, { merchant = it }, label = { Text("Bill or merchant") }, singleLine = true)
                OutlinedTextField(amount, { amount = it }, label = { Text("Monthly amount in ₹") }, singleLine = true)
                OutlinedTextField(category, { category = it }, label = { Text("Category") }, singleLine = true)
                OutlinedTextField(dueDay, { dueDay = it }, label = { Text("Due day (1–31)") }, singleLine = true)
                if (invalid) Text("Enter a bill name, valid amount and due day.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = {
            val paise = amount.toBigDecimalOrNull()?.movePointRight(2)?.toLong()
            val day = dueDay.toIntOrNull()
            if (merchant.isBlank() || paise == null || paise <= 0 || day == null || day !in 1..31) invalid = true
            else onSave(RecurringExpense(merchant = merchant.trim(), category = category.trim().ifBlank { "Bills" }, amountPaise = paise, dueDay = day!!))
        }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("₹", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AddTransactionDialog(initial: Transaction? = null, onDismiss: () -> Unit, onSave: (Transaction) -> Unit) {
    var merchant by rememberSaveable(initial?.id) { mutableStateOf(initial?.merchant.orEmpty()) }
    var amount by rememberSaveable(initial?.id) { mutableStateOf(initial?.let { java.math.BigDecimal.valueOf(it.amountPaise, 2).toPlainString() }.orEmpty()) }
    var category by rememberSaveable(initial?.id) { mutableStateOf(initial?.category ?: DEFAULT_CATEGORIES.first()) }
    var direction by rememberSaveable(initial?.id) { mutableStateOf(initial?.direction ?: TransactionDirection.EXPENSE) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add expense" else "Review transaction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(TransactionDirection.EXPENSE, TransactionDirection.INCOME).forEach { option ->
                        if (option == direction) Button(onClick = { direction = option }) {
                            Text(if (option == TransactionDirection.EXPENSE) "Expense" else "Income")
                        } else OutlinedButton(onClick = { direction = option }) {
                            Text(if (option == TransactionDirection.EXPENSE) "Expense" else "Income")
                        }
                    }
                }
                OutlinedTextField(merchant, { merchant = it }, label = { Text("Merchant or description") }, singleLine = true)
                OutlinedTextField(amount, { amount = it }, label = { Text("Amount in ₹") }, singleLine = true)
                if (direction == TransactionDirection.EXPENSE) OutlinedTextField(category, { category = it }, label = { Text("Category") }, singleLine = true)
                if (error) Text("Enter a description and a valid amount.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = {
            val paise = amount.toBigDecimalOrNull()?.movePointRight(2)?.toLong()
            if (merchant.isBlank() || paise == null || paise <= 0) error = true
            else if (initial == null) onSave(Transaction(occurredAt = System.currentTimeMillis(), amountPaise = paise, direction = direction, merchant = merchant.trim(), category = if (direction == TransactionDirection.INCOME) "Income" else category.trim().ifBlank { "Uncategorized" }))
            else onSave(initial.copy(amountPaise = paise, direction = direction, merchant = merchant.trim(), category = if (direction == TransactionDirection.INCOME) "Income" else category.trim().ifBlank { "Uncategorized" }, reviewed = true))
        }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ImportPreviewDialog(rows: List<Transaction>, existingRows: List<Transaction>, skipped: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val knownReferences = existingRows.mapNotNull { it.sourceReference }.toSet()
    val possibleDuplicates = rows.count { candidate ->
        candidate.sourceReference?.let(knownReferences::contains) == true || existingRows.any { existing ->
            existing.occurredAt == candidate.occurredAt &&
                existing.amountPaise == candidate.amountPaise &&
                existing.direction == candidate.direction &&
                existing.merchant.equals(candidate.merchant, ignoreCase = true)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review import") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${rows.size} rows parsed${if (skipped > 0) ", $skipped unreadable rows skipped" else ""}. Transactions will be saved as unreviewed.")
                if (possibleDuplicates > 0) Text("$possibleDuplicates possible duplicate${if (possibleDuplicates == 1) "" else "s"} found from reference or matching date, amount and merchant.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Divider()
                rows.take(5).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(row.merchant, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(money(row.amountPaise))
                    }
                    Text("${row.category} · ${row.status.name.lowercase().replaceFirstChar(Char::uppercase)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (rows.size > 5) Text("and ${rows.size - 5} more…", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = rows.isNotEmpty()) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun BudgetEditDialog(category: String, existingPaise: Long?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by rememberSaveable(category) {
        mutableStateOf(existingPaise?.let { java.math.BigDecimal.valueOf(it, 2).stripTrailingZeros().toPlainString() } ?: "")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$category limit") },
        text = { OutlinedTextField(value, { value = it }, label = { Text("Monthly amount in ₹") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSave(value) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun money(paise: Long): String = "₹" + java.text.NumberFormat.getNumberInstance(Locale("en", "IN")).apply {
    minimumFractionDigits = 0
    maximumFractionDigits = 2
}.format(java.math.BigDecimal.valueOf(paise, 2))

private fun transactionsCsv(rows: List<Transaction>): String {
    fun quote(value: String) = "\"${value.replace("\"", "\"\"")}\""
    val header = "Date,Amount,Currency,Direction,Merchant,Category,Status,Source,Reference,Note"
    val data = rows.joinToString("\n") { row ->
        val date = Instant.ofEpochMilli(row.occurredAt).atZone(ZoneId.systemDefault()).toLocalDateTime().toString()
        listOf(
            date,
            java.math.BigDecimal.valueOf(row.amountPaise, 2).toPlainString(),
            row.currency,
            row.direction.name,
            row.merchant,
            row.category,
            row.status.name,
            row.source.name,
            row.sourceReference.orEmpty(),
            row.note,
        ).joinToString(",", transform = ::quote)
    }
    return "$header\n$data"
}
