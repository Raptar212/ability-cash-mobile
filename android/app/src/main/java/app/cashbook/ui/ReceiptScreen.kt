package app.cashbook.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.cashbook.data.CashDao
import app.cashbook.data.Category
import app.cashbook.data.CategoryKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val STEP_HEAD = 0 // счёт, вся сумма, общий комментарий, дата
private const val STEP_LINES = 1 // строки чека и кружки статей
private const val STEP_LINE = 2 // сумма одной строки

private val LinesSaver = listSaver<List<ReceiptLine>, Any>(
    save = { lines -> lines.flatMap { listOf(it.categoryId, it.amount, it.comment) } },
    restore = { it.chunked(3) { (id, amount, comment) -> ReceiptLine(id as Long, amount as Long, comment as String) } },
)

/**
 * «Чек»: одна покупка со счёта, разнесённая по статьям. Сначала счёт и вся сумма (дальше закреплены сверху),
 * потом строки; записать можно, только когда строки сошлись с суммой. Каждая строка — отдельный расход,
 * все пишутся одной транзакцией. [onSaved] — id расходов, их кружки и текст для «Отменить»; вызывается перед [onDone].
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReceiptScreen(dao: CashDao, onDone: () -> Unit, onSaved: (ids: List<Long>, nodes: Set<Node>, text: String) -> Unit) {
    val balances by remember { dao.balances() }.collectAsState(initial = null)
    val categories by remember { dao.allCategories() }.collectAsState(initial = null)
    val currencies by remember { dao.currencies() }.collectAsState(initial = null)
    val rates by remember { dao.rates() }.collectAsState(initial = null)

    var step by rememberSaveable { mutableStateOf(STEP_HEAD) }
    var accountId by rememberSaveable { mutableStateOf<Long?>(null) } // счёт выбирают явно, без подстановки
    var totalExpr by rememberSaveable { mutableStateOf("") }
    var common by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    var entered by rememberSaveable(stateSaver = LinesSaver) { mutableStateOf(emptyList<ReceiptLine>()) }
    // Строка, которую вводят: [index] null — новая.
    var index by rememberSaveable { mutableStateOf<Int?>(null) }
    var category by rememberSaveable { mutableStateOf(0L) }
    var lineExpr by rememberSaveable { mutableStateOf("") }
    var lineComment by rememberSaveable { mutableStateOf("") }

    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val accounts = balances?.inUserOrder() ?: return
    val cats = categories ?: return
    val base = (currencies ?: return).firstOrNull() // базовая — первая по id, как в форме расхода
    val presets = rates ?: return
    val byId = cats.associateBy { it.id }
    val roots = cats.filter { it.parentId == null && it.kind == CategoryKind.EXPENSE }
    val account = accounts.find { it.accountId == accountId } ?: accounts.singleOrNull()
    val code = account?.currencyCode
    val precision = account?.precision ?: 2
    val total = Calc.eval(totalExpr, precision)
    val lines = receiptLines(entered, precision)
    val ready = account != null && receiptReady(total, lines) && lines.all { it.categoryId in byId }
    fun money(amount: Long) = "${fmt(amount, precision, exact = true)} ${code?.let(::symbol).orEmpty()}"

    // Валютный счёт: курс из «Валют», иначе из прошлой операции, как в форме расхода; нет курса — без пересчёта.
    val loaded by produceState<Pair<String?, Rate?>?>(null, code, base?.code, presets) {
        value = code to if (code == null || base == null || code == base.code) {
            null
        } else {
            currencies?.main()?.let { pairRate(presets, it.code, code, base.code) }
                ?: dao.lastExchange(code, base.code)?.let { rateFrom(it, code) }
        }
    }
    val known = loaded?.takeIf { it.first == code } // счёт сменили — курс прежней валюты не годится
    val rate = known?.second

    fun close() = if (totalExpr.isEmpty() && common.isBlank() && entered.isEmpty()) onDone() else discard = true
    fun back() {
        error = null
        when {
            step == STEP_LINE -> step = STEP_LINES
            step == STEP_HEAD && entered.isNotEmpty() -> step = STEP_LINES
            step == STEP_LINES && entered.isEmpty() -> step = STEP_HEAD
            else -> close()
        }
    }
    BackHandler(onBack = ::back)

    fun openLine(i: Int?, categoryId: Long) {
        val line = i?.let { lines[it] }
        index = i
        category = categoryId
        lineExpr = line?.let { toExpr(it.amount) }.orEmpty()
        lineComment = line?.comment.orEmpty()
        error = null
        step = STEP_LINE
    }

    fun next() {
        error = if (account == null) "Выберите счёт" else amountError(total)
        if (error == null) step = STEP_LINES
    }

    fun addLine() {
        val amount = Calc.eval(lineExpr, precision)
        error = amountError(amount)
        if (error != null) return
        val line = ReceiptLine(category, amount!!, lineComment.trim())
        // Правится введённое, а не округлённое под счёт: вернули прежний счёт — копейки на месте.
        entered = index?.let { i -> entered.mapIndexed { n, l -> if (n == i) line else l } } ?: (entered + line)
        step = STEP_LINES
    }

    fun save() {
        if (saving || !ready) return
        saving = true
        scope.launch {
            try {
                val ops = receiptOperations(account!!.accountId, total!!, lines, common, date) { amount ->
                    rate?.let { convert(amount, it, base!!.precision) }?.takeIf { it > 0 }
                }
                val ids = dao.insertAllAtEndOfDay(ops)
                val nodes = lines.map { Node(NodeKind.EXPENSE, topCategory(byId, it.categoryId)) }.toSet() + Node(NodeKind.ACCOUNT, account.accountId)
                onSaved(ids, nodes, "Чек ${money(total)}, расходов: ${ids.size}")
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                error = "Не удалось сохранить: ${e.message}"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = ::close) { Icon(Icons.Filled.Close, "Отмена") } },
                title = { Text("Чек") },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).imePadding().fillMaxSize()) {
            val left = receiptLeft(total ?: 0, lines, index.takeIf { step == STEP_LINE })
            val status = when {
                left > 0 -> "Осталось ${money(left)}"
                left < 0 -> "Лишние ${money(-left)}"
                else -> "Сошлось"
            }
            val statusColor = when {
                left > 0 -> MaterialTheme.colorScheme.primary
                left < 0 -> MaterialTheme.colorScheme.error
                else -> incomeColor()
            }
            if (step != STEP_HEAD) {
                Section {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClickLabel = "изменить счёт и сумму") {
                            error = null
                            step = STEP_HEAD
                        }.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(account?.name ?: "Выберите счёт", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // Пока вводят строку, шапка в одну строку: иначе на невысоком экране комментарий уходит под калькулятор.
                            if (step == STEP_LINES) Text(
                                listOf(common.trim(), LocalDate.ofEpochDay(date).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")))
                                    .filter { it.isNotEmpty() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(money(total ?: 0), style = MaterialTheme.typography.titleLarge)
                    }
                    if (step == STEP_LINES) Text(status, color = statusColor, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp, 8.dp))
                }
            }
            when (step) {
                STEP_HEAD -> EntryForm(
                    totalExpr, { totalExpr = it; error = null }, "Далее", ::next,
                    comment = common, commentLabel = "Комментарий ко всему чеку", onComment = { common = it },
                    error = error,
                    above = {
                        if (accounts.isEmpty()) Text(NO_ACCOUNTS, Modifier.padding(16.dp))
                        AccountChips("Чем оплачен", accounts, account?.accountId) {
                            accountId = it
                            error = null
                        }
                    },
                    amount = { AmountLine("Весь чек", totalExpr, code.orEmpty(), precision, active = false) },
                    below = {
                        rate?.let { r ->
                            val (one, other) = if (r.perFrom) code!! to base!!.code else base!!.code to code!!
                            Text(
                                "Курс: 1 ${symbol(one)} = ${toExpr(r.value)} ${symbol(other)}",
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                        if (known != null && code != null && base != null && code != base.code && rate == null) Text(
                            "Курса ${symbol(code)} к ${symbol(base.code)} нет: расходы запишутся без пересчёта",
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        DateRow(date, onPick = { date = it }, onCalendar = { picking = true })
                    },
                )
                STEP_LINES -> {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        if (lines.isNotEmpty()) Section {
                            for ((i, line) in lines.withIndex()) Row(
                                Modifier.fillMaxWidth().clickable(onClickLabel = "изменить") { openLine(i, line.categoryId) }.padding(start = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(path(byId, line.categoryId), style = MaterialTheme.typography.bodyLarge)
                                    if (line.comment.isNotEmpty()) Text(line.comment, style = MaterialTheme.typography.bodySmall)
                                }
                                Text(money(line.amount), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
                                IconButton(onClick = { entered = entered.filterIndexed { n, _ -> n != i } }, enabled = !saving) {
                                    Icon(Icons.Filled.Delete, "Убрать из чека: ${path(byId, line.categoryId)}")
                                }
                            }
                        }
                        val cells = roots.map { Cell(Node(NodeKind.EXPENSE, it.id), it.name, "", ExpenseColor, icon = categoryIcon(it.icon)) }.withInitials()
                        Grid("Добавить статью", cells, null, emptySet(), { 0f }) { c ->
                            Modifier.clickable { openLine(null, c.node.id) }
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
                    BottomButton("Подтвердить", enabled = ready && !saving, onClick = ::save)
                }
                else -> {
                    val root = topCategory(byId, category)
                    val recent by produceState(emptyList<String>(), category) { value = dao.recentComments(category) }
                    EntryForm(
                        lineExpr, { lineExpr = it; error = null }, if (index == null) "Добавить в чек" else "Изменить строку", ::addLine,
                        comment = lineComment, commentLabel = "Комментарий", onComment = { lineComment = it },
                        hints = receiptHints(recent, common, lineComment),
                        error = error,
                        above = {},
                        amount = {
                            // Остаток — в сумму строки: последнюю не считают в уме. Не влезли рядом — сумма целиком уходит на строку ниже.
                            FlowRow(Modifier.fillMaxWidth()) {
                                Box(Modifier.align(Alignment.CenterVertically).padding(start = 16.dp)) {
                                    if (left > 0) FilledTonalButton(
                                        onClick = {
                                            error = null
                                            lineExpr = toExpr(left)
                                        },
                                        shape = RoundedCornerShape(20.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    ) { Text("$status\nподставить") } else Text(status, color = statusColor, style = MaterialTheme.typography.labelLarge)
                                }
                                // IntrinsicSize.Max: перенос считается по всему числу, а не по его части до пробела.
                                Box(Modifier.weight(1f).width(IntrinsicSize.Max)) { AmountLine(null, lineExpr, code.orEmpty(), precision, active = false) }
                            }
                        },
                        below = {},
                        chips = {
                            CategoryChips(roots.map { it to 0 }, root) { category = it }
                            val subs = descendants(cats, root)
                            // Повторное нажатие снимает подстатью: расход останется на самой статье.
                            if (subs.isNotEmpty()) key(root) { CategoryChips(subs, category) { category = if (it == category) root else it } }
                        },
                    )
                }
            }
        }
    }

    if (picking) DateDialog(date, onPick = { date = it }, onDismiss = { picking = false })
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("Закрыть чек?") },
        text = { Text("Введённое не сохранится.") },
        confirmButton = { TextButton(onClick = onDone) { Text("Закрыть") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Продолжить ввод") } },
    )
}

/** «Продукты › Овощи»; статью успели удалить — так и сказано, такой чек не записать. */
private fun path(byId: Map<Long, Category>, id: Long): String {
    val c = byId[id] ?: return "Статья удалена"
    val top = topCategory(byId, id)
    return if (top == id) c.name else "${byId[top]?.name} › ${c.name}"
}

@Composable
private fun BottomButton(text: String, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick = onClick,
    enabled = enabled,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(52.dp),
) { Text(text, style = MaterialTheme.typography.titleMedium) }

/** Ряд статей с глубиной для отступа; открывается на выбранной. */
@Composable
private fun CategoryChips(items: List<Pair<Category, Int>>, selected: Long, onPick: (Long) -> Unit) {
    val state = rememberLazyListState(items.indexOfFirst { it.first.id == selected }.coerceAtLeast(0))
    LazyRow(Modifier.fillMaxWidth(), state = state, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Box(Modifier.padding(start = 8.dp)) }
        items(items, key = { it.first.id }) { (c, depth) ->
            FilterChip(selected = c.id == selected, onClick = { onPick(c.id) }, label = { Text((if (depth > 0) "· " else "") + c.name) })
        }
    }
}

/** Сумма с калькулятором, комментарий и кнопка внизу — раскладка как у формы расхода ([OperationScreen]). */
@Composable
private fun ColumnScope.EntryForm(
    expr: String,
    onExpr: (String) -> Unit,
    button: String,
    onButton: () -> Unit,
    comment: String,
    commentLabel: String,
    onComment: (String) -> Unit,
    error: String?,
    above: @Composable () -> Unit,
    amount: @Composable () -> Unit,
    below: @Composable () -> Unit,
    hints: List<String> = emptyList(),
    chips: @Composable () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    var typing by remember { mutableStateOf(false) } // клавиатура телефона открыта — калькулятор спрятан
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val topMax = if (typing) maxHeight - SAVE_HEIGHT else (maxHeight - KEYPAD_MIN - SAVE_HEIGHT).coerceAtLeast(96.dp)
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.heightIn(max = topMax).verticalScroll(rememberScrollState())) {
                above()
                amount()
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
                chips()
                OutlinedTextField(
                    value = comment,
                    onValueChange = onComment,
                    label = { Text(commentLabel) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).onFocusChanged { typing = it.isFocused },
                )
                if (hints.isNotEmpty()) LazyRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Box(Modifier.padding(start = 8.dp)) }
                    items(hints, key = { it }) { h ->
                        SuggestionChip(
                            onClick = { onComment(h) },
                            label = { Text(h, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) },
                        )
                    }
                }
                below()
            }
            if (typing) {
                Spacer(Modifier.weight(1f))
            } else {
                Keypad(Modifier.weight(1f), onClear = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onExpr("")
                }) { k ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onExpr(Calc.press(expr, k))
                }
            }
            BottomButton(button, onClick = onButton)
        }
    }
}
