package app.cashbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.cashbook.data.Account
import app.cashbook.data.CashDao
import app.cashbook.data.Category
import app.cashbook.data.Currency
import app.cashbook.data.Operation
import app.cashbook.data.OperationType
import app.cashbook.data.type
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val RU = Locale("ru")

/** Чьи операции в ленте: все, одного счёта или одной статьи (с подстатьями). */
sealed interface OpsFilter {
    data object All : OpsFilter
    data class Account(val id: Long) : OpsFilter
    data class Category(val id: Long) : OpsFilter
}

/**
 * Лента операций месяца [month] по дням; нажатие на строку — [onOpen] с id операции.
 * [onBack] null — корень вкладки «История», без стрелки «Назад».
 * [filter] не All — в заголовке имя счёта/статьи, месяц строкой ниже; [onAdd]/[onEdit] — «+» и «✎» справа,
 * [onTransfer] — кнопка «Перевод на другой счёт» под месяцем.
 * Поиск (только при All): [search] — строка запроса, null — поиск закрыт; пока она не пуста, показаны
 * совпадения по всем месяцам. [onSearch] открывает («») и закрывает (null) поиск и меняет строку.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OperationsScreen(
    dao: CashDao,
    month: YearMonth,
    listState: LazyListState,
    onMonth: (YearMonth) -> Unit,
    onOpen: (Long) -> Unit,
    onBack: (() -> Unit)?,
    filter: OpsFilter = OpsFilter.All,
    onAdd: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onTransfer: (() -> Unit)? = null,
    search: String? = null,
    onSearch: ((String?) -> Unit)? = null,
) {
    val searching = filter is OpsFilter.All && !search.isNullOrBlank()
    // Список помнит свой месяц: до загрузки нового операции прошлого не показываются ни кадра.
    val loaded by produceState<Pair<YearMonth, List<Operation>>?>(null, month) {
        dao.operations(month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay()).collect { value = month to it }
    }
    val monthOps = loaded?.takeIf { it.first == month }?.second
    // Поиск идёт по всей базе; подписка только пока он активен.
    val allOps by produceState<List<Operation>?>(null, searching) {
        if (searching) dao.allOperationsFlow().collect { value = it } else value = null
    }
    val loadedAccounts by remember { dao.allAccounts() }.collectAsState(initial = null)
    val accounts = loadedAccounts.orEmpty()
    val currencies by remember { dao.currencies() }.collectAsState(initial = emptyList())
    val categories by remember { dao.allCategories() }.collectAsState(initial = emptyList())

    val currencyById = currencies.associateBy { it.id }
    val accountById = accounts.associateBy { it.id }
    val currencyOf = accounts.associate { a -> a.id to (currencyById[a.currencyId]?.code ?: "?") }
    val precisions = currencies.associate { it.code to it.precision }
    val catById = categories.associateBy { it.id }
    // Пока статьи не загрузились, фильтр по статье не применить — ждём, как и операции.
    val found = remember(allOps, search, categories, accounts) {
        if (!searching || categories.isEmpty() || accounts.isEmpty()) {
            null
        } else {
            val names = accounts.associate { it.id to it.name }
            val byId = categories.associateBy { it.id }
            allOps?.filter { matchesQuery(it, search.orEmpty(), byId, names) }
        }
    }
    val ops = if (searching) found else if (filter is OpsFilter.Category && categories.isEmpty()) null else monthOps?.filter { op ->
        when (filter) {
            OpsFilter.All -> true
            is OpsFilter.Account -> op.expenseAccountId == filter.id || op.incomeAccountId == filter.id
            is OpsFilter.Category -> op.categoryId?.let { topCategory(catById, it) == filter.id } == true
        }
    }
    val title = when (filter) {
        OpsFilter.All -> "Операции"
        is OpsFilter.Account -> accountById[filter.id]?.name ?: ""
        is OpsFilter.Category -> catById[filter.id]?.name ?: ""
    }
    val days = remember(ops, currencyOf) { byDay(ops.orEmpty(), currencyOf) }
    val totals = remember(ops, currencyOf) { periodTotals(ops.orEmpty(), currencyOf) }

    fun go(m: YearMonth) {
        onMonth(m)
        listState.requestScrollToItem(0)
    }

    val labels = remember(accounts, currencies, categories) { OpLabels(accounts, currencies, categories) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = { onBack?.let { IconButton(onClick = it) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } } },
                    title = {
                        if (search != null && onSearch != null) SearchField(search) { onSearch(it) }
                        else Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    actions = {
                        if (onSearch != null && filter is OpsFilter.All) {
                            if (search == null) {
                                IconButton(onClick = { onSearch("") }) { Icon(Icons.Filled.Search, "Поиск") }
                            } else {
                                IconButton(onClick = { onSearch(null) }) { Icon(Icons.Filled.Close, "Закрыть поиск") }
                            }
                        }
                        onEdit?.let { IconButton(onClick = it) { Icon(Icons.Filled.Edit, "Изменить") } }
                        onAdd?.let { AddButton("Добавить операцию", onClick = it) }
                    },
                )
                if (!searching) MonthSwitcher(month, onChange = ::go, pickable = true)
                // Перевод с этого счёта — заметной кнопкой с подписью, а не значком в заголовке.
                onTransfer?.let {
                    FilledTonalButton(onClick = it, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp))
                        Text("Перевод на другой счёт", Modifier.padding(start = 8.dp))
                    }
                }
                if (totals.isNotEmpty()) {
                    Surface(tonalElevation = 1.dp) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                            for (t in totals) {
                                Text(
                                    totalLine(t, precisions[t.code] ?: 2),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        // До загрузки список не рисуем: пустой LazyColumn сбросил бы прокрутку при возврате из правки.
        // Счета тоже ждём: иначе в пустом месяце мелькала бы подсказка «Сначала заведите счёт».
        if (ops == null || loadedAccounts == null) return@Scaffold
        if (days.isEmpty()) {
            val hint = when {
                searching -> "Попробуйте другое слово, название статьи или сумму."
                accounts.isEmpty() -> "Сначала заведите счёт: «+» у «Счета» на главном экране. Есть копия базы — «Настройки» → «Данные» → «Импорт копии базы»."
                filter is OpsFilter.All -> "Перетащите счёт на статью на главном экране — трата появится здесь."
                filter is OpsFilter.Account -> "Операций по счёту в этом месяце нет. «+» вверху — новый расход."
                filter is OpsFilter.Category -> "Операций по статье в этом месяце нет. «+» вверху — новая операция."
                else -> "В этот день операций нет. Перетащите счёт на статью на главном экране."
            }
            EmptyState(if (searching) "Ничего не найдено" else "Операций нет", hint, Modifier.padding(padding).fillMaxSize())
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding).fillMaxSize(), state = listState) {
            for (day in days) {
                item(key = "d${day.date}") {
                    // День — плашка: дата заголовком сверху, операции под ней; границы дней видны по зазору.
                    Row(Modifier.fillMaxWidth().plaqueItem(first = true, last = false).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp)) {
                        Text(
                            LocalDate.ofEpochDay(day.date).format(DateTimeFormatter.ofPattern("d MMMM, EEEE", RU)),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        if (day.expenses.isNotEmpty()) {
                            // Минус у каждой валюты; отступ — дата и сумма не слипаются при крупном шрифте.
                            Text(
                                multi(day.expenses.mapValues { -it.value }, precisions, compact = false),
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                    }
                }
                itemsIndexed(day.operations, key = { _, op -> op.id }) { i, op ->
                    Box(Modifier.plaqueItem(first = false, last = i == day.operations.lastIndex)) {
                        OperationRow(op, labels) { onOpen(op.id) }
                    }
                }
            }
        }
    }
}

/** Пустой экран: значок, что пусто, и подсказка, что сделать. */
@Composable
fun EmptyState(title: String, hint: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
            Icons.AutoMirrored.Filled.List, null, tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(48.dp),
        )
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        Text(
            hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/**
 * Подписи и суммы строки операции по справочникам: счета (с архивными), валюты, статьи.
 * Общие для ленты операций и окна «Статистика за день».
 */
class OpLabels(accounts: List<Account>, currencies: List<Currency>, categories: List<Category>) {
    private val accountById = accounts.associateBy { it.id }
    private val catById = categories.associateBy { it.id }
    private val currencyById = currencies.associateBy { it.id }
    private val currencyOf = accounts.associate { a -> a.id to (currencyById[a.currencyId]?.code ?: "?") }
    private val precisions = currencies.associate { it.code to it.precision }

    // Инициалы кружков — те же, что на главном: считаются по ряду верхних статей своего вида.
    private val initialsByTop = categories.filter { it.parentId == null }.groupBy { it.kind }.values
        .flatMap { tops -> tops.map { it.id }.zip(circleInitials(tops.map { it.name })) }.toMap()

    /** Сумма в строке операции — всегда с копейками, даже при «Без копеек»: это запись, а не итог. */
    fun money(accountId: Long?, amount: Long?): String {
        val code = currencyOf[accountId] ?: "?"
        return "${fmt(amount ?: 0, precisions[code] ?: 2, exact = true)} ${symbol(code)}"
    }

    fun categoryLabel(id: Long?): String {
        val c = id?.let { catById[it] } ?: return "Без статьи"
        val top = topCategory(catById, c.id)
        return if (top == c.id) c.name else "${catById[top]?.name} › ${c.name}"
    }

    fun accountName(id: Long?) = id?.let { accountById[it]?.name } ?: "?"

    fun initials(id: Long?) = id?.let { initialsByTop[topCategory(catById, it)] } ?: "—"

    fun icon(id: Long?) = id?.let { catById[topCategory(catById, it)]?.icon }?.let(::categoryIcon)

    fun accountColor(id: Long?) = id?.let { accountById[it] }?.let { Color(accountArgb(it.id, it.color)) }
}

/** Строка операции: кружок статьи (перевод — стрелка), название, счёт и комментарий, сумма своим цветом. */
@Composable
fun OperationRow(op: Operation, labels: OpLabels, onClick: () -> Unit) {
    val type = op.type
    // Имя счёта — его цветом: в статье сразу видно, с какого счёта трата.
    fun AnnotatedString.Builder.account(id: Long?) {
        val text = labels.accountName(id)
        labels.accountColor(id)?.let { withStyle(SpanStyle(color = it)) { append(text) } } ?: append(text)
    }
    val title = if (type == OperationType.TRANSFER) {
        buildAnnotatedString {
            account(op.expenseAccountId)
            append(" › ")
            account(op.incomeAccountId)
        }
    } else {
        AnnotatedString(labels.categoryLabel(op.categoryId))
    }
    val accountId = when (type) {
        OperationType.EXPENSE -> op.expenseAccountId
        OperationType.INCOME -> op.incomeAccountId
        OperationType.TRANSFER -> null
    }
    val amount = when (type) {
        OperationType.EXPENSE -> "−" + labels.money(op.expenseAccountId, op.expenseAmount)
        OperationType.INCOME -> "+" + labels.money(op.incomeAccountId, op.incomeAmount)
        OperationType.TRANSFER -> {
            val out = labels.money(op.expenseAccountId, op.expenseAmount)
            val got = labels.money(op.incomeAccountId, op.incomeAmount)
            if (out == got) out else "$out → $got"
        }
    }
    val color = when (type) {
        OperationType.EXPENSE -> MaterialTheme.colorScheme.error
        OperationType.INCOME -> incomeColor()
        OperationType.TRANSFER -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Кружок статьи — как на главном (цвет вида, инициалы); перевод — стрелка на цвете счетов.
        // Картинка: TalkBack читает название из строки.
        val circle = when (type) {
            OperationType.EXPENSE -> ExpenseColor
            OperationType.INCOME -> IncomeColor
            OperationType.TRANSFER -> AccountColor
        }
        Box(Modifier.size(36.dp).background(softGradient(circle), CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            val catIcon = if (type == OperationType.TRANSFER) null else labels.icon(op.categoryId)
            if (type == OperationType.TRANSFER) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = onCircle(circle), modifier = Modifier.size(20.dp))
            } else if (catIcon != null) {
                Icon(catIcon, null, tint = onCircle(circle), modifier = Modifier.size(20.dp))
            } else {
                Text(labels.initials(op.categoryId), color = onCircle(circle), style = MaterialTheme.typography.labelLarge)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = buildAnnotatedString {
                if (type != OperationType.TRANSFER) account(accountId)
                if (op.comment.isNotBlank()) {
                    if (length > 0) append(" · ")
                    append(op.comment)
                }
            }
            if (sub.isNotEmpty()) {
                Row(verticalAlignment = Alignment.Top) {
                    // Точка — рисунок, не символ: TalkBack не читает «чёрный круг» в каждой строке.
                    labels.accountColor(accountId)?.let { c ->
                        Box(Modifier.padding(top = 4.dp, end = 6.dp).size(8.dp).background(c, CircleShape))
                    }
                    Text(
                        sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // Не шире половины экрана: длинный обмен переносится, а не вытесняет название. Без веса —
        // название (weight) берёт всё, что сумма не заняла.
        Text(
            amount, style = MaterialTheme.typography.titleMedium, color = color, maxLines = 2, textAlign = TextAlign.End,
            modifier = Modifier.widthIn(max = (LocalConfiguration.current.screenWidthDp / 2).dp),
        )
    }
}

/** Окно правки операции [id]: грузит операцию и открывает окно ввода с её полями. */
@Composable
fun EditOperationScreen(
    dao: CashDao,
    id: Long,
    onDone: () -> Unit,
    onRepeat: (Operation) -> Unit,
    onDeleted: (Operation, String) -> Unit,
    onEditCategory: ((Long) -> Unit)? = null,
    onDraft: (Boolean) -> Unit = {},
) {
    val loaded by produceState<Pair<Operation, Pair<Node, Node>>?>(null, id) {
        val op = dao.operation(id)
        if (op == null) onDone() else value = op to dropOf(op, dao.allCategories().first())
    }
    val (op, drop) = loaded ?: return
    OperationScreen(
        dao, drop.first, drop.second, onDone, editing = op, onRepeat = { onRepeat(op) }, onDeleted = onDeleted,
        onEditCategory = onEditCategory, onDraft = onDraft,
    )
}

/** «Повторить сегодня»: новый ввод по образцу операции [id] — те же направление, статья, суммы и комментарий. */
@Composable
fun RepeatOperationScreen(
    dao: CashDao, id: Long, onDone: () -> Unit, onSaved: (Long, String, Node, Node) -> Unit, onEditCategory: ((Long) -> Unit)? = null,
    onDraft: (Boolean) -> Unit = {},
) {
    val loaded by produceState<Pair<Operation, Pair<Node, Node>>?>(null, id) {
        val op = dao.operation(id)
        if (op == null) onDone() else value = op to dropOf(op, dao.allCategories().first())
    }
    val (op, drop) = loaded ?: return
    OperationScreen(
        dao, drop.first, drop.second, onDone, template = op,
        onSaved = { newId, text -> onSaved(newId, text, drop.first, drop.second) }, onEditCategory = onEditCategory, onDraft = onDraft,
    )
}

/** Строка поиска в верхней панели; на пустой открывается клавиатура (при возврате из правки - нет). */
@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    TextField(
        value = query,
        onValueChange = onChange,
        placeholder = { Text("Комментарий, статья, счёт, сумма") },
        singleLine = true,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

/** Переключатель месяца — одинаковый в лентах и графиках: полоса под верхней панелью, месяц по центру. */
@Composable
fun MonthSwitcher(month: YearMonth, onChange: (YearMonth) -> Unit, pickable: Boolean = false) {
    // [pickable] — тап по названию месяца открывает выбор месяца в сетке года.
    var picking by rememberSaveable { mutableStateOf(false) }
    Switcher(
        month.format(DateTimeFormatter.ofPattern("LLLL yyyy", RU)).replaceFirstChar { it.titlecase(RU) },
        "Предыдущий месяц", "Следующий месяц", onPrev = { onChange(month.minusMonths(1)) }, onNext = { onChange(month.plusMonths(1)) },
        onTitle = if (pickable) { { picking = true } } else null,
    )
    if (picking) {
        MonthPicker(month, onDismiss = { picking = false }) {
            picking = false
            onChange(it)
        }
    }
}

/** Выбор месяца: год стрелками «‹ 2026 ›» (сначала — год [current]) и 12 месяцев сеткой 3×4. */
@Composable
private fun MonthPicker(current: YearMonth, onDismiss: () -> Unit, onPick: (YearMonth) -> Unit) {
    var year by rememberSaveable { mutableStateOf(current.year) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { year-- }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Предыдущий год") }
                Text("$year", textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                IconButton(onClick = { year++ }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий год") }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in (1..12).chunked(3)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (m in row) {
                            val ym = YearMonth.of(year, m)
                            val name = ym.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, RU).replaceFirstChar { it.titlecase(RU) }
                            val label: @Composable () -> Unit = { Text(name, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                            val mod = Modifier.weight(1f)
                            val pad = PaddingValues(horizontal = 2.dp)
                            if (ym == current) {
                                Button(onClick = { onPick(ym) }, mod, contentPadding = pad) { label() }
                            } else {
                                TextButton(onClick = { onPick(ym) }, mod, contentPadding = pad) { label() }
                            }
                        }
                    }
                }
            }
        },
    )
}

/** Полоса со стрелками и [title] по центру — основа [MonthSwitcher] и переключателя года в графиках. */
@Composable
fun Switcher(title: String, prevLabel: String, nextLabel: String, onPrev: () -> Unit, onNext: () -> Unit, onTitle: (() -> Unit)? = null) {
    Surface(tonalElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrev) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, prevLabel) }
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f)
                    .then(if (onTitle != null) Modifier.clickable(onClickLabel = "Выбрать месяц", role = Role.Button, onClick = onTitle) else Modifier)
                    .padding(vertical = 12.dp),
            )
            IconButton(onClick = onNext) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, nextLabel) }
        }
    }
}
