package app.cashbook.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.rememberTextMeasurer
import app.cashbook.data.CashDao
import app.cashbook.data.Category
import app.cashbook.data.CategoryKind
import app.cashbook.data.Money
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

val IncomeColor = Color(0xFF3F51B5)
val AccountColor = Color(0xFFF2A900)
val ExpenseColor = Color(0xFF00796B)

/** Инициалы на кружке: на жёлтом счёте — тёмные (белые на жёлтом не читаются). */
fun onCircle(color: Color) = if (color == AccountColor) Color(0xFF3D2A00) else Color.White

private val BubbleSize = 56.dp

fun symbol(code: String) = when (code) {
    "UAH" -> "₴"
    "USD" -> "$"
    "EUR" -> "€"
    else -> code
}

/** Формат для экрана: минус — «−» (U+2212, шириной с «+»), вне диапазона `Money.format` — «—». */
fun fmt(amount: Long, precision: Int): String =
    runCatching { Money.format(amount, precision).replace('-', '−') }.getOrDefault("—")

/** «1 234 ₴ · 20 $»; пусто — «0». [precisions] — точность по коду валюты, [sep] — между валютами. */
fun multi(sums: Map<String, Long>?, precisions: Map<String, Int>, compact: Boolean, sep: String = " · "): String {
    if (sums.isNullOrEmpty()) return "0"
    return sums.entries.joinToString(sep) { (code, v) ->
        "${fmt(v, if (compact) 0 else precisions[code] ?: 2)} ${symbol(code)}"
    }
}

/** Ячейка ряда: кружок статьи или счёта с подписью и суммой; [negative] — сумма красным. */
private data class Cell(
    val node: Node, val label: String, val amount: String, val color: Color,
    val negative: Boolean = false, val initials: String = "",
    val icon: ImageVector? = null, // иконка статьи; null — инициалы
)

/** Инициалы ряда — уникальные в ряду ([circleInitials]). */
private fun List<Cell>.withInitials() = zip(circleInitials(map { it.label })) { c, i -> c.copy(initials = i) }

private data class Dragging(val cell: Cell, val pos: Offset)

/** Принятый бросок: кружок [cell] летит из [start] в центр цели [end] (координаты корня), затем onDrop. */
private data class Absorb(val cell: Cell, val start: Offset, val end: Offset, val from: Node, val to: Node)

/** Горб 0→1→0 по фазе анимации 0..1 — пульс и подсветка суммы. */
private fun bump(phase: Float) = sin(PI * phase).toFloat()

@Composable
fun HomeScreen(
    dao: CashDao,
    onAccount: (Long) -> Unit,
    onCategoryFeed: (Long) -> Unit, // долгий тап по статье — её лента (расход или доход)
    onNewAccount: () -> Unit,
    onDrop: (Node, Node) -> Unit,
    onToday: (epochDay: Long) -> Unit,
    pulse: Set<Node> = emptySet(),
    onPulsed: () -> Unit = {},
) {
    var newCategory by remember { mutableStateOf<CategoryKind?>(null) } // «+» в заголовке «Доходы»/«Расходы»
    val month = remember {
        val now = LocalDate.now()
        now.withDayOfMonth(1).toEpochDay() to now.withDayOfMonth(now.lengthOfMonth()).toEpochDay()
    }
    val balances by remember { dao.balances() }.collectAsState(initial = emptyList())
    val categories by remember { dao.allCategories() }.collectAsState(initial = emptyList())
    val sums by remember { dao.categorySums(month.first, month.second) }.collectAsState(initial = emptyList())
    val today = remember { LocalDate.now().toEpochDay() }
    val daySums by remember { dao.categorySums(today, today) }.collectAsState(initial = emptyList())
    val currencies by remember { dao.currencies() }.collectAsState(initial = emptyList())
    // Эксперимент «счета карточками» — читается при входе на главный (переключают в настройках).
    val context = LocalContext.current
    val cards = remember { AccountCards.enabled(context) }
    val accountColors by remember { if (cards) dao.allAccounts() else flowOf(emptyList()) }.collectAsState(initial = emptyList())
    val colorById = accountColors.associate { it.id to Color(accountArgb(it.id, it.color)) }

    val precisions = currencies.associate { it.code to it.precision }
    val rolled = remember(categories, sums) { rollUp(categories, sums) }
    val tops = categories.filter { it.parentId == null }
    val incomeCells = tops.filter { it.kind == CategoryKind.INCOME }.map {
        Cell(Node(NodeKind.INCOME, it.id), it.name, multi(rolled[it.id], precisions, compact = true), IncomeColor, icon = categoryIcon(it.icon))
    }.withInitials()
    val expenseTops = tops.filter { it.kind == CategoryKind.EXPENSE }
    val expenseCells = expenseTops.map {
        Cell(Node(NodeKind.EXPENSE, it.id), it.name, multi(rolled[it.id], precisions, compact = true), ExpenseColor, icon = categoryIcon(it.icon))
    }.withInitials()
    val accountCells = balances.inUserOrder().map {
        // На кружке счёта — знак его валюты (₴, $, €; прочие — код): различает счета по валюте, имя — подпись.
        // Карточка — в цвете счёта и с копейками (остаток крупно); кружок — общий жёлтый.
        Cell(
            Node(NodeKind.ACCOUNT, it.accountId), it.name,
            "${fmt(it.balance, if (cards) it.precision else 0)} ${symbol(it.currencyCode)}",
            if (cards) colorById[it.accountId] ?: AccountColor else AccountColor,
            it.balance < 0, initials = symbol(it.currencyCode),
        )
    }

    // Порядок валют и курсы — с плашки «Баланс» (тап по ней — окно настройки).
    var currencyOrder by remember { mutableStateOf(CurrencyPrefs.order(context)) }
    var editRates by remember { mutableStateOf(false) }
    val byCode = balances.groupBy { it.currencyCode }.mapValues { (_, v) -> v.sumOf { it.balance } }
    val balanceByCurrency = CurrencyPrefs.sort(byCode.keys.toList(), currencyOrder).associateWith { byCode.getValue(it) }
    fun expenses(r: Map<Long, Map<String, Long>>) = expenseTops.mapNotNull { r[it.id] }.flatMap { it.entries }
        .groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
    val dayExpenseByCurrency = expenses(remember(categories, daySums) { rollUp(categories, daySums) })

    // Перетаскивание: прямоугольники кружков в координатах корня → цель под пальцем.
    val bounds = remember { mutableStateMapOf<Node, Rect>() }
    // Все размещённые копии кружка/карточки (при пересборке ленты их бывает две): уходит одна —
    // цель броска берётся у оставшейся, а не пропадает до следующей раскладки.
    val copies = remember { HashMap<Node, LinkedHashMap<Any, Rect>>() }
    var drag by remember { mutableStateOf<Dragging?>(null) }
    // Конец перетаскивания (uptime): отпускание после перетаскивания — не клик по кружку.
    var dragEndedAt by remember { mutableStateOf(0L) }
    // Бросок принят — кружок «втягивается» в цель (~200 мс), только потом ввод суммы.
    var absorbing by remember { mutableStateOf<Absorb?>(null) }
    val absorb = remember { Animatable(0f) }
    fun clickAllowed() = drag == null && absorbing == null && SystemClock.uptimeMillis() - dragEndedAt > 300
    var origin by remember { mutableStateOf(Offset.Zero) }
    var visible by remember { mutableStateOf(Rect.Zero) } // видимая область рядов (без шапки)
    val currentOnDrop by rememberUpdatedState(onDrop)
    val density = LocalDensity.current
    val half = with(density) { BubbleSize.toPx() / 2 }
    val edge = with(density) { 72.dp.toPx() }
    val scroll = rememberScrollState()

    // Автопрокрутка: палец с кружком у верхнего/нижнего края видимой области — ряды едут.
    // drag меняется каждый кадр — экран читает только производные (derivedStateOf), иначе
    // при перетаскивании перерисовывался бы целиком.
    val dragging by remember { derivedStateOf { drag != null } }
    LaunchedEffect(dragging) {
        while (dragging) {
            val y = drag?.pos?.y ?: break
            val step = when {
                y > visible.bottom - edge -> 24f
                y < visible.top + edge -> -24f
                else -> 0f
            }
            if (step != 0f) scroll.scrollBy(step)
            delay(16)
        }
    }

    // Цель под пальцем: кружок, на который бросок создаст операцию (подсвечивается).
    val hover by remember {
        derivedStateOf {
            drag?.let { d ->
                val from = d.cell.node
                bounds.entries.firstOrNull { (n, r) -> n != from && r.contains(d.pos) && visible.contains(d.pos) && dropType(from, n) != null }?.key
            }
        }
    }
    val dragCell by remember { derivedStateOf { drag?.cell } }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(hover) { if (hover != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }

    // Ушли с экрана посреди полёта — эффект отменён, onDrop не вызывается: бросок не удвоится.
    LaunchedEffect(absorbing) {
        val a = absorbing ?: return@LaunchedEffect
        absorb.snapTo(0f)
        absorb.animateTo(1f, tween(200))
        absorb.snapTo(0f) // иначе следующий бросок кадр рисуется уже «втянутым»
        absorbing = null
        currentOnDrop(a.from, a.to)
    }

    // Только что записанная операция: её кружки один раз пульсируют, суммы под ними подсвечены.
    val pulseAnim = remember { Animatable(0f) }
    val currentOnPulsed by rememberUpdatedState(onPulsed)
    LaunchedEffect(pulse) {
        if (pulse.isEmpty()) return@LaunchedEffect
        // После возврата ряды ещё грузятся — ждём кружки (статью могли удалить — не дольше секунды).
        withTimeoutOrNull(1000) { snapshotFlow { pulse.all { it in bounds } }.first { it } }
        // Ушли с экрана посреди пульса — всё равно сбросить, иначе он сыграет при следующем возврате.
        try {
            pulseAnim.snapTo(0f)
            pulseAnim.animateTo(1f, tween(600))
            pulseAnim.snapTo(0f)
        } finally {
            currentOnPulsed()
        }
    }

    // Тап по статье — операция со счётом последней такой операции (нет — первый счёт).
    val scope = rememberCoroutineScope()
    fun tapCategory(node: Node) = scope.launch {
        val expense = node.kind == NodeKind.EXPENSE
        val account = dao.lastAccount(expense) ?: balances.firstOrNull()?.accountId ?: return@launch
        val acc = Node(NodeKind.ACCOUNT, account)
        if (expense) onDrop(acc, node) else onDrop(node, acc)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun cellModifier(cell: Cell, dragAfterLongPress: Boolean = false): Modifier {
        val node = cell.node
        val currentCell by rememberUpdatedState(cell) // сумма меняется — жест не перезапускается
        // Свои границы: у счёта бывает вторая копия (ленту пересобирают) — её уход не стирает
        // границы видимой карточки, перетаскивание начинается от своей.
        val mine = remember { arrayOfNulls<Rect>(1) }
        DisposableEffect(node) {
            onDispose {
                val left = copies[node]?.apply { remove(mine) }
                val other = left?.values?.lastOrNull()
                if (other != null) bounds[node] = other else bounds.remove(node)
            }
        }
        // Перетаскивание — сразу, как палец сдвинулся (без задержки); тап — открыть. Экран листается
        // свайпом по заголовкам секций и по расходам: они не тащатся.
        // Расход — только цель броска: сам не тащится.
        val base = Modifier
            .onGloballyPositioned {
                mine[0] = it.boundsInRoot()
                copies.getOrPut(node) { LinkedHashMap() }[mine] = it.boundsInRoot()
                bounds[node] = it.boundsInRoot()
            }
            .then(if (node.kind == NodeKind.EXPENSE) Modifier else Modifier.pointerInput(node, dragAfterLongPress) {
                val start = { p: Offset ->
                    if (absorbing == null) mine[0]?.let {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        drag = Dragging(currentCell, it.topLeft + p)
                    }
                }
                val end = {
                    dragEndedAt = SystemClock.uptimeMillis()
                    val d = drag
                    drag = null
                    // Палец над шапкой — кружки, прокрученные под неё, не цели.
                    if (d != null && visible.contains(d.pos)) {
                        val hit = bounds.entries.firstOrNull { it.key != node && it.value.contains(d.pos) }
                        if (hit != null && dropType(node, hit.key) != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            absorbing = Absorb(d.cell, d.pos, hit.value.center, node, hit.key)
                        }
                    }
                }
                val cancel = {
                    dragEndedAt = SystemClock.uptimeMillis()
                    drag = null
                }
                val move = { change: PointerInputChange, delta: Offset ->
                    change.consume()
                    drag = drag?.let { it.copy(pos = it.pos + delta) }
                }
                // Карточки в ленте: свайп листает ленту, перетаскивание — после долгого нажатия.
                if (dragAfterLongPress) {
                    detectDragGesturesAfterLongPress(start, end, cancel, move)
                } else {
                    detectDragGestures(start, end, cancel, move)
                }
            })
        // Подписи действий для TalkBack: «Двойное нажатие — …», «Двойное нажатие с удержанием — …».
        val action = when (node.kind) {
            NodeKind.ACCOUNT -> "открыть операции счёта"
            NodeKind.EXPENSE -> "добавить расход"
            NodeKind.INCOME -> "добавить доход"
        }
        // Долгий тап у статьи — лента; перетаскивание дохода начинается по сдвигу пальца, раньше долгого тапа.
        val feed = node.kind != NodeKind.ACCOUNT
        return base.combinedClickable(
            onClickLabel = action,
            onLongClickLabel = if (feed) "открыть операции статьи" else null,
            onLongClick = if (feed) { { if (clickAllowed()) onCategoryFeed(node.id) } } else null,
        ) {
            if (!clickAllowed()) return@combinedClickable
            when (node.kind) {
                NodeKind.ACCOUNT -> onAccount(node.id)
                else -> tapCategory(node)
            }
        }
    }

    Scaffold(
        topBar = {
            Surface(tonalElevation = 3.dp) {
                // Баланс и расходы за день — две плашки равной высоты; расходы за день — вход в ленту дня.
                // Расходов за месяц здесь нет: месяц — вкладка «История».
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().height(IntrinsicSize.Min)
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Баланс — акцентная плашка, крупнее и жирнее сумм расходов.
                    HeaderValue(
                        "Баланс",
                        multi(balanceByCurrency, precisions, compact = false, sep = "\n"),
                        Modifier.weight(1.3f), // длиннее сумм расходов
                        accent = true,
                        maxLines = 4,
                        onClickLabel = "Порядок валют и курсы",
                        onClick = { editRates = true },
                    )
                    HeaderValue(
                        "Расходы за день",
                        multi(dayExpenseByCurrency, precisions, compact = false, sep = "\n"),
                        Modifier.weight(1f),
                        onClickLabel = "Операции за сегодня",
                    ) { onToday(today) } // тот же день, что в сумме
                }
            }
        },
    ) { padding ->
        Box(
            Modifier.padding(padding).fillMaxSize().onGloballyPositioned {
                origin = it.positionInRoot()
                visible = it.boundsInRoot()
            },
        ) {
            // Цель подсвечена и пока в неё «втягивается» брошенный кружок.
            val target = hover ?: absorbing?.to
            val pulsePhase = { pulseAnim.value }
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Grid("Доходы", incomeCells, target, pulse, pulsePhase, onAdd = { newCategory = CategoryKind.INCOME }) { cellModifier(it) }
                if (cards) {
                    Cards("Счета", accountCells, target, pulse, pulsePhase, onAdd = onNewAccount) { cellModifier(it, dragAfterLongPress = true) }
                } else {
                    Grid("Счета", accountCells, target, pulse, pulsePhase, onAdd = onNewAccount, addLabel = "Новый счёт") { cellModifier(it) }
                }
                Grid("Расходы", expenseCells, target, pulse, pulsePhase, onAdd = { newCategory = CategoryKind.EXPENSE }) { cellModifier(it) }
            }
            absorbing?.let { a ->
                Circle(
                    a.cell,
                    Modifier
                        .offset {
                            val p = lerp(a.start, a.end, absorb.value)
                            IntOffset((p.x - origin.x - half).roundToInt(), (p.y - origin.y - half).roundToInt())
                        }
                        .graphicsLayer {
                            val t = absorb.value
                            scaleX = 1f - 0.7f * t
                            scaleY = 1f - 0.7f * t
                            alpha = 1f - t
                        },
                )
            }
            dragCell?.let { cell ->
                Circle(
                    cell,
                    Modifier.offset { // позиция читается при раскладке, без перекомпозиции
                        val p = drag?.pos ?: return@offset IntOffset.Zero
                        IntOffset((p.x - origin.x - half).roundToInt(), (p.y - origin.y - half).roundToInt())
                    },
                )
            }
        }
    }

    if (editRates) {
        CurrencyDialog(
            balanceByCurrency.keys.toList(),
            base = currencies.firstOrNull()?.code, // базовая — первая по id, как в окне операции
            rates = remember { CurrencyPrefs.rates(context) },
            precisions = precisions,
            onDismiss = { editRates = false },
        ) { order, rates ->
            CurrencyPrefs.save(context, order, rates)
            currencyOrder = order
            editRates = false
        }
    }

    newCategory?.let { kind ->
        NameDialog(if (kind == CategoryKind.INCOME) "Новая статья дохода" else "Новая статья расхода", "", onDismiss = { newCategory = null }) { n ->
            newCategory = null
            scope.launch { dao.insertCategory(Category(name = n, kind = kind)) }
        }
    }
}

/**
 * Окно плашки «Баланс»: порядок валют (↑↓) и курс каждой к базовой [base] — «1 $ = 41,5 ₴».
 * Курс подставляется в обмен и валютный расход; пустое поле — курса нет (берётся из прошлой операции).
 */
@Composable
private fun CurrencyDialog(
    codes: List<String>,
    base: String?,
    rates: Map<String, Long>,
    precisions: Map<String, Int>,
    onDismiss: () -> Unit,
    onSave: (order: List<String>, rates: Map<String, Long>) -> Unit,
) {
    val order = remember { codes.toMutableStateList() }
    val texts = remember { mutableStateMapOf<String, String>().apply { rates.forEach { (c, v) -> put(c, toExpr(v)) } } }
    // Пусто — курса нет; иначе число > 0 (не больше 4 знаков после запятой).
    fun parsed(code: String): Long? = texts[code].orEmpty().trim().let { t ->
        if (t.isEmpty()) 0L else runCatching { Money.parse(t) }.getOrNull()?.takeIf { it > 0 }
    }
    val rated = order.filter { it != base }
    val valid = rated.all { parsed(it) != null }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Валюты") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((i, code) in order.withIndex()) key(code) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(symbol(code), style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(40.dp))
                        if (base != null && code != base) {
                            OutlinedTextField(
                                value = texts[code].orEmpty(),
                                onValueChange = { texts[code] = it },
                                label = { Text("1 ${symbol(code)} = … ${symbol(base)}") },
                                singleLine = true,
                                isError = parsed(code) == null,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Text("базовая", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                        IconButton(enabled = i > 0, onClick = { order.add(i - 1, order.removeAt(i)) }) {
                            Icon(Icons.Filled.KeyboardArrowUp, "Выше: $code")
                        }
                        IconButton(enabled = i < order.lastIndex, onClick = { order.add(i + 1, order.removeAt(i)) }) {
                            Icon(Icons.Filled.KeyboardArrowDown, "Ниже: $code")
                        }
                    }
                }
                // Конвертер — по курсам из полей выше (и ещё не сохранённым).
                if (base != null && order.size > 1) {
                    val current = rated.mapNotNull { c -> parsed(c)?.takeIf { it > 0 }?.let { c to it } }.toMap()
                    Converter(order, base, current, precisions)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                // Курсы валют, которых сейчас нет на счетах, не теряются.
                val kept = rates.filterKeys { it !in order }
                onSave(order.toList(), kept + rated.mapNotNull { c -> parsed(c)?.takeIf { it > 0 }?.let { c to it } })
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

// Material «swap_vert» (Apache 2.0) — в базовом наборе иконок её нет.
private val SwapVert = ImageVector.Builder("swap_vert", 24.dp, 24.dp, 24f, 24f).apply {
    addPath(PathParser().parsePathString("M16 17.01V10h-2v7.01h-3L15 21l4-3.99h-3zM9 3L5 6.99h3V14h2V6.99h3L9 3z").toNodes(), fill = SolidColor(Color.Black))
}.build()

/**
 * Конвертер окна «Валюты»: две строки «сумма + валюта»; ввод в одну — пересчёт во второй по курсам
 * [rates] к базовой [base]. ⇅ — поменять валюты местами.
 */
@Composable
private fun Converter(codes: List<String>, base: String, rates: Map<String, Long>, precisions: Map<String, Int>) {
    // Как у Google: сверху первая небазовая валюта («1 $ = … ₴»), снизу базовая.
    var top by remember { mutableStateOf(codes.first { it != base }) }
    var bottom by remember { mutableStateOf(base) }
    var text by remember { mutableStateOf("1") }
    var editedTop by remember { mutableStateOf(true) } // в какую строку вводили
    val (src, dst) = if (editedTop) top to bottom else bottom to top
    val amount = runCatching { Money.parse(text) }.getOrNull()?.takeIf { it >= 0 }
    val rate = presetRate(rates, base, src, dst)
    val result = amount?.let { a -> rate?.let { convert(a, it, precisions[dst] ?: 2) } }
    val other = result?.let(::toExpr).orEmpty() // в поле — только число: правка поля даёт новый ввод
    // Почему пусто — подписью под полем, а не текстом в нём.
    val note = when {
        amount == null -> null
        rate == null -> "нет курса"
        result == null -> "слишком большая сумма"
        else -> null
    }
    Text("Конвертер", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
    @Composable
    fun line(code: String, value: String, editable: Boolean, onCode: (String) -> Unit, onValue: () -> Unit) {
        val hint = if (editable) null else note
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = value,
                onValueChange = { text = it; onValue() },
                singleLine = true,
                isError = editable && amount == null && text.isNotEmpty(),
                supportingText = hint?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            var open by remember { mutableStateOf(false) }
            Box(Modifier.width(112.dp)) { // одна ширина — поля строк ровные
                TextButton(onClick = { open = true }) { Text("${symbol(code)} $code ▾") }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    for (c in codes) DropdownMenuItem(text = { Text("${symbol(c)} $c") }, onClick = { onCode(c); open = false })
                }
            }
        }
    }
    line(top, if (editedTop) text else other, editedTop, { top = it }) { editedTop = true }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        IconButton(onClick = { val t = top; top = bottom; bottom = t }) { Icon(SwapVert, "Поменять валюты местами") }
    }
    line(bottom, if (editedTop) other else text, !editedTop, { bottom = it }) { editedTop = false }
}

@Composable
private fun HeaderValue(
    title: String,
    value: String,
    modifier: Modifier,
    accent: Boolean = false,
    maxLines: Int = 3,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.fillMaxHeight().heightIn(min = 48.dp) // палец не промахивается
            .clip(shape)
            .then(if (accent) Modifier.background(accentGradient()) else Modifier.background(colors.surfaceContainerHighest))
            .then(if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        val content = if (accent) colors.onPrimaryContainer else colors.onSurface
        Text(title, style = MaterialTheme.typography.labelMedium, color = content)
        Text(
            value,
            style = if (accent) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            fontWeight = if (accent) FontWeight.Bold else null,
            color = content,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
/** Ряд кружков с заголовком; [onAdd] — кнопка «+» справа в заголовке (новая статья). */
private fun Grid(
    title: String,
    cells: List<Cell>,
    hover: Node?,
    pulse: Set<Node>,
    pulsePhase: () -> Float,
    onAdd: (() -> Unit)? = null,
    addLabel: String = "Новая статья: $title",
    cellModifier: @Composable (Cell) -> Modifier,
) = Section {
    SectionHeader(title, onAdd, addLabel)
    // Подписи ряда в две строки, если хоть одно название из нескольких слов не влезает в одну (длинное
    // название, крупный шрифт). Одно слово переносится только по слогам, а на это система не всегда
    // способна, — такое слово остаётся в одну строку с «…», а не рвётся посередине.
    // Высота подписи одна на ряд, текст прижат к кружку — кружки ряда стоят ровно.
    val labelStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Ширина текста: экран − поля плашки и ряда 2×(8+4)dp, на 4 ячейки, − отступы подписи 2×4dp.
    val textWidth = with(density) { ((LocalConfiguration.current.screenWidthDp.dp - 24.dp) / 4 - 8.dp).roundToPx() }
    val labels = cells.map { it.label }
    val lineHeight = remember(labelStyle, density) { with(density) { measurer.measure("Ag", labelStyle).size.height.toDp() } }
    val twoLines = remember(labels, textWidth, labelStyle, density) {
        val fits = Constraints(maxWidth = textWidth.coerceAtLeast(1))
        labels.map { ' ' in it.trim() && measurer.measure(it, labelStyle, maxLines = 1, constraints = fits).hasVisualOverflow }
            .chunked(4).map { row -> row.any { it } }
    }
    for ((r, row) in cells.chunked(4).withIndex()) {
        val labelLines = if (twoLines.getOrElse(r) { false }) 2 else 1
        val labelHeight = lineHeight * labelLines
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            for (c in row) key(c.node) { // эффекты и bounds следуют за кружком, а не за позицией
                Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                    Column(
                        cellModifier(c).fillMaxWidth().padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.height(labelHeight).padding(horizontal = 4.dp), contentAlignment = Alignment.BottomCenter) {
                            Text(
                                c.label, style = labelStyle, maxLines = if (' ' in c.label.trim()) labelLines else 1,
                                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                            )
                        }
                        val pulsing = c.node in pulse
                        Circle(c, Modifier.padding(4.dp), highlighted = c.node == hover, pulse = if (pulsing) pulsePhase else null)
                        val amountColor = if (c.negative) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        Text(
                            c.amount,
                            style = MaterialTheme.typography.labelMedium,
                            // Фаза читается в композиции: ряд перерисуется ~600 мс раз за пульс — приемлемо.
                            color = if (pulsing) lerp(amountColor, MaterialTheme.colorScheme.primary, bump(pulsePhase())) else amountColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/**
 * Раздел (главная, аналитика) — скруглённая плашка вместо линий-разделителей. Без clip: подсвеченный
 * (увеличенный) кружок у края не обрезается.
 */
@Composable
fun Section(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
        .background(plaqueColor(), RoundedCornerShape(20.dp))
        .padding(bottom = 8.dp),
    content = content,
)

/** Заголовок секции; [onAdd] — «+» справа. */
@Composable
private fun SectionHeader(title: String, onAdd: (() -> Unit)?, addLabel: String) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = if (onAdd == null) 12.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (onAdd != null) {
            IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, addLabel) }
        }
    }
}

/** Счета карточками (эксперимент): видно две целиком и край третьей; лента от первого счёта до последнего. */
@Composable
private fun Cards(
    title: String,
    cells: List<Cell>,
    hover: Node?,
    pulse: Set<Node>,
    pulsePhase: () -> Float,
    onAdd: () -> Unit,
    cellModifier: @Composable (Cell) -> Modifier,
) = Section {
    SectionHeader(title, onAdd, "Новый счёт")
    val state = rememberLazyListState()
    val width = (LocalConfiguration.current.screenWidthDp.dp - 32.dp) / 2.3f // экран − поля плашки и ленты
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start), // карточка встаёт к левому краю
        contentPadding = PaddingValues(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        items(cells) { c ->
            AccountCard(c, cellModifier(c).width(width), highlighted = c.node == hover, pulse = if (c.node in pulse) pulsePhase else null)
        }
    }
}

/** Текст на карточке: тёмный на светлом цвете счёта, белый на тёмном. */
private fun onCard(color: Color) = if (color.luminance() > 0.5f) Color(0xFF1C1B1F) else Color.White

/** Карточка счёта: имя сверху, остаток крупно снизу; [highlighted] — цель броска, [pulse] — как у кружка. */
@Composable
private fun AccountCard(cell: Cell, modifier: Modifier, highlighted: Boolean, pulse: (() -> Float)?) {
    val scale by animateFloatAsState(if (highlighted) 1.06f else 1f, label = "drop-target")
    val shape = RoundedCornerShape(16.dp)
    val text = onCard(cell.color)
    Column(
        modifier
            .graphicsLayer {
                val s = scale * (1f + 0.06f * (pulse?.let { bump(it()) } ?: 0f))
                scaleX = s
                scaleY = s
            }
            .height(104.dp)
            .then(if (highlighted) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .clip(shape)
            .background(softGradient(cell.color))
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(cell.label, color = text, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            cell.amount,
            color = if (cell.negative) MaterialTheme.colorScheme.error else text,
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * [highlighted] — цель под пальцем при перетаскивании: крупнее и с обводкой. [pulse] — фаза 0..1
 * пульса после записи операции (читается при отрисовке, без перекомпозиции).
 */
@Composable
private fun Circle(cell: Cell, modifier: Modifier = Modifier, highlighted: Boolean = false, pulse: (() -> Float)? = null) {
    val scale by animateFloatAsState(if (highlighted) 1.18f else 1f, label = "drop-target")
    Box(
        modifier
            .graphicsLayer {
                val s = scale * (1f + 0.15f * (pulse?.let { bump(it()) } ?: 0f))
                scaleX = s
                scaleY = s
            }
            .size(BubbleSize)
            .then(if (highlighted) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
            .clip(CircleShape)
            .background(softGradient(cell.color)),
        contentAlignment = Alignment.Center,
    ) {
        // Иконка или инициалы — картинка, TalkBack читает полное имя из подписи.
        if (cell.icon != null) {
            Icon(cell.icon, null, tint = onCircle(cell.color), modifier = Modifier.size(28.dp))
        } else {
            Text(
                cell.initials, color = onCircle(cell.color), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, softWrap = false, // код валюты из трёх букв не переносится при крупном шрифте
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}
