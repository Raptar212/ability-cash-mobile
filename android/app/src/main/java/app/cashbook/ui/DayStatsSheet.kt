package app.cashbook.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.cashbook.data.CashDao
import app.cashbook.data.OperationType
import app.cashbook.data.type

private val TABS = listOf("Баланс", "Операции", "Переводы")

/**
 * Окно «Статистика за день» [date] — тап по плашке «+/− за день». Вкладки: итог по валютам (без
 * пересчёта), доходы и расходы с операциями дня, переводы и обмен. Тап по операции — её правка.
 * Вкладку [tab] держит вызывающий: после правки окно открывается на ней же.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayStatsSheet(dao: CashDao, date: Long, tab: Int, onTab: (Int) -> Unit, onOpen: (Long) -> Unit, onDismiss: () -> Unit) {
    val totals by remember(date) { dao.dayTotals(date, date) }.collectAsState(initial = emptyList())
    val ops by remember(date) { dao.operations(date, date) }.collectAsState(initial = emptyList())
    val accounts by remember { dao.allAccounts() }.collectAsState(initial = emptyList())
    val currencies by remember { dao.currencies() }.collectAsState(initial = emptyList())
    val categories by remember { dao.allCategories() }.collectAsState(initial = emptyList())
    val labels = remember(accounts, currencies, categories) { OpLabels(accounts, currencies, categories) }
    val order = currencies.inOrder().map { it.code }
    val precisions = currencies.associate { it.code to it.precision }
    val (transfers, regular) = ops.partition { it.type == OperationType.TRANSFER }

    val plus = incomeColor()
    val minus = MaterialTheme.colorScheme.error
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    fun colorOf(sign: Int) = if (sign > 0) plus else if (sign < 0) minus else muted

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Статистика за день", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
        PrimaryTabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
            TABS.forEachIndexed { i, title ->
                Tab(selected = tab == i, onClick = { onTab(i) }, text = { Text(title, maxLines = 1) })
            }
        }
        // Шторка не отступает от кнопочной навигации — иначе нижняя строка уходит под кнопки.
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
            when (tab) {
                0 -> {
                    items(dayNet(totals, order, currencies.main()?.code, precisions)) { StatRow(it.code, it.text, colorOf(it.sign)) }
                    item { Note("Доходы минус расходы по каждой валюте, без пересчёта") }
                }
                1 -> {
                    val zero = currencies.main()?.let { "0 ${symbol(it.code)}" } ?: "0"
                    item {
                        val income = daySide(totals, expense = false, order, precisions)
                        StatRow("Доходы", income ?: zero, colorOf(if (income == null) 0 else 1))
                    }
                    item {
                        val expense = daySide(totals, expense = true, order, precisions)
                        StatRow("Расходы", expense ?: zero, colorOf(if (expense == null) 0 else -1))
                    }
                    item { Note("Только доходы и расходы; переводы и обмен — на вкладке «Переводы»") }
                    items(regular, key = { it.id }) { op -> OperationRow(op, labels) { onOpen(op.id) } }
                }
                else -> {
                    items(transfers, key = { it.id }) { op -> OperationRow(op, labels) { onOpen(op.id) } }
                    item {
                        Note(
                            if (transfers.isEmpty()) "Переводов и обмена за день не было"
                            else "Переводы между счетами и обмен валют не считаются доходами и расходами",
                        )
                    }
                }
            }
        }
    }
}

/** Строка итога: подпись слева, сумма (одна или по строке на валюту) справа своим цветом. */
@Composable
private fun StatRow(label: String, value: String, color: Color) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    Text(value, style = MaterialTheme.typography.titleMedium, color = color, textAlign = TextAlign.End)
}

/** Пояснение под итогами — мелким серым. */
@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)
