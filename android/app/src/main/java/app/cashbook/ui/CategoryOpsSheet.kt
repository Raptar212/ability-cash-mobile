package app.cashbook.ui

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cashbook.data.CashDao
import app.cashbook.data.CategoryKind
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val RU = Locale("ru")
private val DAY = DateTimeFormatter.ofPattern("d MMMM yyyy, EEEE", RU)

/**
 * Окно операций строки аналитики — тап по статье или подстатье в легенде. Отбор — как у строки
 * ([sliceOperations]): период [from]..[to], вид [kind], валюта [code], статья [sliceId] под [parent].
 * Вверху [title], [caption] (период), число операций и итог, [limit] — лимит статьи (null — не показывать); ниже операции по дням. Тап по операции — её правка.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryOpsSheet(
    dao: CashDao,
    from: Long,
    to: Long,
    kind: CategoryKind,
    code: String,
    sliceId: Long,
    parent: Long?,
    title: String,
    caption: String,
    limit: LimitUse?,
    onOpen: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val ops by remember(from, to) { dao.operations(from, to) }.collectAsState(initial = null)
    val accounts by remember { dao.allAccounts() }.collectAsState(initial = emptyList())
    val currencies by remember { dao.currencies() }.collectAsState(initial = emptyList())
    val categories by remember { dao.allCategories() }.collectAsState(initial = emptyList())
    val labels = remember(accounts, currencies, categories) { OpLabels(accounts, currencies, categories) }
    val currencyById = currencies.associateBy { it.id }
    val currencyOf = accounts.associate { a -> a.id to (currencyById[a.currencyId]?.code ?: "?") }
    // Пока справочники не загрузились, отбор неполный — список не показываем.
    val ready = ops != null && accounts.isNotEmpty() && currencies.isNotEmpty() && categories.isNotEmpty()
    val picked = if (!ready) emptyList() else sliceOperations(
        ops.orEmpty(), categories, currencyOf, kind, code, sliceId, parent,
    )
    val precision = currencies.firstOrNull { it.code == code }?.precision ?: 2

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
        Text(
            if (ready) "$caption · ${operationsCount(picked.size)} · ${fmt(picked.sumOf(::reportAmount), precision)} ${symbol(code)}" else caption,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        )
        limit?.let { LimitStatus(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) }
        // Шторка не отступает от кнопочной навигации — иначе нижняя строка уходит под кнопки.
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
            for (day in byDay(picked, currencyOf)) {
                item(key = "d${day.date}") {
                    Text(
                        LocalDate.ofEpochDay(day.date).format(DAY),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp),
                    )
                }
                items(day.operations, key = { it.id }) { op -> OperationRow(op, labels) { onOpen(op.id) } }
            }
        }
    }
}
