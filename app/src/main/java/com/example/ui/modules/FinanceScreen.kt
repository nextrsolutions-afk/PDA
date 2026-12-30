package com.example.ui.modules

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.TransactionType
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaSectionHeader
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FinanceScreen(
    viewModel: LifeModulesViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var searchQuery by remember { mutableStateOf("") }
    var filterType by remember { mutableStateOf<TransactionType?>(null) }
    var showAddTx by remember { mutableStateOf(false) }
    var showBudgetDialog by remember { mutableStateOf(false) }
    var showSavingsDialog by remember { mutableStateOf(false) }
    var pendingDeleteDescription by remember { mutableStateOf("") }
    var pendingDeleteAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val filteredTx = remember(state.transactions, searchQuery, filterType) {
        state.transactions.filter { tx ->
            val typeOk = filterType == null || tx.type == filterType!!.name
            val qOk = searchQuery.isBlank() ||
                tx.title.contains(searchQuery, ignoreCase = true) ||
                tx.category.contains(searchQuery, ignoreCase = true)
            typeOk && qOk
        }
    }

    val summary = state.financeSummary
    val budget = state.monthlyBudgetPkr.coerceAtLeast(1.0)
    val budgetRatio = (summary.monthlyExpensePkr / budget).toFloat().coerceIn(0f, 1f)
    val pdaColors = LocalPdaColors.current

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddTx = true },
                modifier = Modifier.testTag("add_transaction_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add transaction")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "finance_header") {
                Column {
                    Text("Personal Finance (PKR)", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = "Local ledger in Pakistani Rupees. No external bank connections.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item(key = "finance_summary_card") {
                PdaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Net Balance", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "PKR ${"%,.0f".format(summary.netBalancePkr)}",
                                style = MaterialTheme.typography.headlineSmall,
                                color = if (summary.netBalancePkr >= 0) pdaColors.success else MaterialTheme.colorScheme.error
                            )
                        }
                        OutlinedButton(onClick = { showBudgetDialog = true }) {
                            Text("Edit Budget")
                        }
                    }
                    Spacer(modifier = Modifier.height(PdaSpacing.sm))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Month Income", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("PKR ${"%,.0f".format(summary.monthlyIncomePkr)}", style = MaterialTheme.typography.titleMedium, color = pdaColors.success)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Month Expense", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("PKR ${"%,.0f".format(summary.monthlyExpensePkr)}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(modifier = Modifier.height(PdaSpacing.sm))
                    Text(
                        text = "Monthly Budget: PKR ${"%,.0f".format(summary.monthlyExpensePkr)} / PKR ${"%,.0f".format(budget)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { budgetRatio },
                        color = if (budgetRatio > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            }

            if (summary.categoryExpensesPkr.isNotEmpty()) {
                item(key = "finance_chart") {
                    CategoryExpenseChartCard(categoryExpenses = summary.categoryExpensesPkr)
                }
            }

            item(key = "savings_header") {
                PdaSectionHeader(
                    title = "Savings Goals",
                    actionLabel = "Add Goal",
                    onActionClick = { showSavingsDialog = true }
                )
            }

            if (state.savingsGoals.isEmpty()) {
                item(key = "savings_empty") {
                    PdaCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Savings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(PdaSpacing.xs))
                            Text(
                                text = "No savings goals yet. Tap 'Add Goal' to track targets in PKR.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(items = state.savingsGoals, key = { "sav_${it.id}" }) { goal ->
                    val ratio = (goal.savedAmountPkr / goal.targetAmountPkr.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(goal.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "PKR ${"%,.0f".format(goal.savedAmountPkr)} / PKR ${"%,.0f".format(goal.targetAmountPkr)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val remaining = (goal.targetAmountPkr - goal.savedAmountPkr).coerceAtLeast(0.0)
                            TextButton(
                                onClick = {
                                    viewModel.contributeToSavingsGoal(goal, minOf(1000.0, remaining))
                                },
                                enabled = remaining > 0.0,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text(if (remaining > 0.0) "+1,000" else "Complete")
                            }
                            IconButton(
                                onClick = {
                                    pendingDeleteDescription = "Delete savings goal \"${goal.title}\"?"
                                    pendingDeleteAction = { viewModel.deleteSavingsGoal(goal.id) }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete savings goal")
                            }
                        }
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                    }
                }
            }

            item(key = "tx_filter_header") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    PdaSectionHeader(title = "Transactions")
                    PdaSearchField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        placeholder = "Search title or category..."
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = filterType == null,
                            onClick = { filterType = null },
                            label = { Text("All") }
                        )
                        FilterChip(
                            selected = filterType == TransactionType.INCOME,
                            onClick = { filterType = TransactionType.INCOME },
                            label = { Text("Income") }
                        )
                        FilterChip(
                            selected = filterType == TransactionType.EXPENSE,
                            onClick = { filterType = TransactionType.EXPENSE },
                            label = { Text("Expense") }
                        )
                    }
                }
            }

            if (filteredTx.isEmpty()) {
                item(key = "tx_empty") {
                    val hasActiveFilter = searchQuery.isNotBlank() || filterType != null
                    PdaEmptyState(
                        icon = Icons.Rounded.AccountBalanceWallet,
                        title = if (hasActiveFilter) "No matching transactions" else "No transactions recorded",
                        description = if (hasActiveFilter) {
                            "Try a different search term or clear the transaction filters."
                        } else {
                            "Tap + to record income or expenses in PKR."
                        },
                        actionLabel = if (hasActiveFilter) "Clear filters" else "Record Transaction",
                        onAction = {
                            if (hasActiveFilter) {
                                searchQuery = ""
                                filterType = null
                            } else {
                                showAddTx = true
                            }
                        }
                    )
                }
            } else {
                items(items = filteredTx, key = { "tx_${it.id}" }) { tx ->
                    val isIncome = tx.type == TransactionType.INCOME.name
                    val dateLabel = LocalDate.ofEpochDay(tx.dateEpochDay)
                        .format(DateTimeFormatter.ofPattern("MMM d"))
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tx.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${tx.category} • $dateLabel",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "${if (isIncome) "+" else "-"}PKR ${"%,.0f".format(tx.amountPkr)}",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (isIncome) pdaColors.success else MaterialTheme.colorScheme.error
                            )
                            IconButton(
                                onClick = {
                                    pendingDeleteDescription = "Permanently delete transaction \"${tx.title}\"?"
                                    pendingDeleteAction = { viewModel.deleteTransaction(tx.id) }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete transaction")
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteAction?.let { action ->
        PdaConfirmDialog(
            title = "Confirm deletion",
            message = pendingDeleteDescription,
            confirmLabel = "Delete",
            onConfirm = {
                action()
                pendingDeleteAction = null
                pendingDeleteDescription = ""
            },
            onDismiss = {
                pendingDeleteAction = null
                pendingDeleteDescription = ""
            }
        )
    }

    if (showAddTx) {
        var type by remember { mutableStateOf(TransactionType.EXPENSE) }
        var title by remember { mutableStateOf("") }
        var amountText by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("Food") }
        var note by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddTx = false },
            title = { Text("Record PKR Transaction") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = type == TransactionType.EXPENSE,
                            onClick = { type = TransactionType.EXPENSE; category = "Food" },
                            label = { Text("Expense") }
                        )
                        FilterChip(
                            selected = type == TransactionType.INCOME,
                            onClick = { type = TransactionType.INCOME; category = "Salary" },
                            label = { Text("Income") }
                        )
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val enteredAmount = amountText.toDoubleOrNull()
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it },
                        label = { Text("Amount (PKR)") },
                        supportingText = if (amountText.isNotBlank() && (enteredAmount == null || !enteredAmount.isFinite() || enteredAmount <= 0.0)) {
                            { Text("Enter a finite amount greater than zero.") }
                        } else null,
                        isError = amountText.isNotBlank() && (enteredAmount == null || !enteredAmount.isFinite() || enteredAmount <= 0.0),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("Note (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                val amount = amountText.toDoubleOrNull()
                Button(
                    onClick = {
                        amount?.takeIf { it.isFinite() && it > 0.0 }?.let {
                            viewModel.addTransaction(type, title.trim(), it, category.trim(), note.trim())
                            showAddTx = false
                        }
                    },
                    enabled = title.isNotBlank() && category.isNotBlank() &&
                        amount != null && amount.isFinite() && amount > 0.0
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddTx = false }) { Text("Cancel") }
            }
        )
    }

    if (showBudgetDialog) {
        var budgetText by remember { mutableStateOf(state.monthlyBudgetPkr.toInt().toString()) }
        AlertDialog(
            onDismissRequest = { showBudgetDialog = false },
            title = { Text("Monthly Budget (PKR)") },
            text = {
                val budgetValue = budgetText.toDoubleOrNull()
                OutlinedTextField(
                    value = budgetText,
                    onValueChange = { budgetText = it },
                    label = { Text("Monthly limit in PKR") },
                    supportingText = if (budgetText.isNotBlank() && (budgetValue == null || !budgetValue.isFinite() || budgetValue <= 0.0)) {
                        { Text("Enter a finite budget greater than zero.") }
                    } else null,
                    isError = budgetText.isNotBlank() && (budgetValue == null || !budgetValue.isFinite() || budgetValue <= 0.0),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                val budgetValue = budgetText.toDoubleOrNull()
                Button(
                    enabled = budgetValue != null && budgetValue.isFinite() && budgetValue > 0.0,
                    onClick = {
                        budgetValue?.takeIf { it.isFinite() && it > 0.0 }?.let {
                            viewModel.setOverallMonthlyBudget(it)
                            showBudgetDialog = false
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showBudgetDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showSavingsDialog) {
        var title by remember { mutableStateOf("") }
        var target by remember { mutableStateOf("") }
        var initial by remember { mutableStateOf("0") }
        AlertDialog(
            onDismissRequest = { showSavingsDialog = false },
            title = { Text("New Savings Goal") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Goal title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val targetValue = target.toDoubleOrNull()
                    val initialValue = initial.toDoubleOrNull()
                    OutlinedTextField(
                        value = target,
                        onValueChange = { target = it },
                        label = { Text("Target (PKR)") },
                        supportingText = if (target.isNotBlank() && (targetValue == null || !targetValue.isFinite() || targetValue <= 0.0)) {
                            { Text("Enter a finite target greater than zero.") }
                        } else null,
                        isError = target.isNotBlank() && (targetValue == null || !targetValue.isFinite() || targetValue <= 0.0),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = initial,
                        onValueChange = { initial = it },
                        label = { Text("Initial saved (PKR)") },
                        supportingText = if (initial.isNotBlank() && (
                            initialValue == null || !initialValue.isFinite() || initialValue < 0.0 ||
                                (targetValue != null && targetValue.isFinite() && targetValue > 0.0 &&
                                    initialValue > targetValue)
                            )
                        ) {
                            { Text("Enter an amount from zero up to the target.") }
                        } else null,
                        isError = initial.isNotBlank() && (
                            initialValue == null || !initialValue.isFinite() || initialValue < 0.0 ||
                                (targetValue != null && targetValue.isFinite() && targetValue > 0.0 &&
                                    initialValue > targetValue)
                            ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                val targetVal = target.toDoubleOrNull()
                val initialVal = initial.toDoubleOrNull()
                Button(
                    onClick = {
                        if (targetVal != null && initialVal != null &&
                            targetVal.isFinite() && targetVal > 0.0 &&
                            initialVal.isFinite() && initialVal >= 0.0 && initialVal <= targetVal
                        ) {
                            viewModel.createSavingsGoal(title.trim(), targetVal, initialVal)
                            showSavingsDialog = false
                        }
                    },
                    enabled = title.isNotBlank() && targetVal != null && targetVal.isFinite() &&
                        targetVal > 0.0 && initialVal != null && initialVal.isFinite() &&
                        initialVal >= 0.0 && initialVal <= targetVal
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showSavingsDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun CategoryExpenseChartCard(
    categoryExpenses: Map<String, Double>
) {
    val sorted = remember(categoryExpenses) {
        categoryExpenses.entries.sortedByDescending { it.value }.take(6)
    }
    val maxAmount = sorted.maxOfOrNull { it.value }?.coerceAtLeast(1.0) ?: 1.0
    val barColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh

    PdaCard {
        PdaSectionHeader(title = "Monthly Spending by Category")
        Spacer(modifier = Modifier.height(PdaSpacing.sm))
        sorted.forEach { (cat, amount) ->
            val ratio = (amount / maxAmount).toFloat().coerceIn(0f, 1f)
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(cat, style = MaterialTheme.typography.bodySmall)
                    Text("PKR ${"%,.0f".format(amount)}", style = MaterialTheme.typography.labelMedium)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                ) {
                    drawRoundRect(
                        color = trackColor,
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = CornerRadius(8f, 8f)
                    )
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset.Zero,
                        size = Size(size.width * ratio, size.height),
                        cornerRadius = CornerRadius(8f, 8f)
                    )
                }
            }
        }
    }
}
