package app.cashbook.ui

import android.os.SystemClock
import android.widget.Toast
import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.rememberTextMeasurer
import app.cashbook.data.AccountBalance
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

/** Операцию начали, а счетов ещё нет. */
const val NO_ACCOUNTS = "Сначала заведите счёт: «+» у «Счета» на главном экране"

/**
 * «Без копеек» (Настройки → Настройка приложения → Вид): суммы на экранах и в виджете — целыми, с округлением.
 * Только показ: в базе и при вводе копейки остаются. Хранится в SharedPreferences `app`;
 * [hidden] — состояние Compose, переключение сразу перерисовывает экраны.
 */
object Kopecks {
    var hidden by mutableStateOf(false)

    private fun prefs(context: Context) = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun load(context: Context) {
        hidden = saved(context)
    }

    /** Сохранённое значение; [hidden] на время «Настройки приложения» — из неприменённого черновика. */
    fun saved(context: Context) = prefs(context).getBoolean("hide_kopecks", false)

    fun save(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("hide_kopecks", on).apply()
        hidden = on
    }
}

/** Свёрнута ли панель — помнится между запусками (SharedPreferences `app`, ключ [key]). */
internal class CollapsedPanel(private val key: String) {
    private fun prefs(context: Context) = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun collapsed(context: Context) = prefs(context).getBoolean(key, false)

    fun save(context: Context, on: Boolean) = prefs(context).edit().putBoolean(key, on).apply()
}

private val IncomePanel = CollapsedPanel("income_collapsed")

/**
 * Формат для экрана: минус — «−» (U+2212, шириной с «+»), вне диапазона `Money.format` — «—».
 * При [hideKopecks] — без дробной части; [exact] — всё равно с копейками (итог калькулятора при вводе).
 */
fun fmt(amount: Long, precision: Int, exact: Boolean = false, hideKopecks: Boolean = Kopecks.hidden): String =
    runCatching { Money.format(amount, if (hideKopecks && !exact) 0 else precision).replace('-', '−') }.getOrDefault("—")

/** «1 234 ₴ · 20 $»; пусто — «0». [precisions] — точность по коду валюты, [sep] — между валютами. */
fun multi(sums: Map<String, Long>?, precisions: Map<String, Int>, compact: Boolean, sep: String = " · "): String {
    if (sums.isNullOrEmpty()) return "0"
    return sums.entries.joinToString(sep) { (code, v) ->
        "${fmt(v, if (compact) 0 else precisions[code] ?: 2)} ${symbol(code)}"
    }
}

/** Ячейка ряда: кружок статьи или счёта с подписью и суммой; [negative] — сумма красным. */
internal data class Cell(
    val node: Node, val label: String, val amount: String, val color: Color,
    val negative: Boolean = false, val initials: String = "",
    val icon: ImageVector? = null, // иконка статьи; null — инициалы
    val limit: LimitUse? = null, // ободок лимита; null — без него
)

/** Инициалы ряда — уникальные в ряду ([circleInitials]). */
internal fun List<Cell>.withInitials() = zip(circleInitials(map { it.label })) { c, i -> c.copy(initials = i) }

/** Статья дохода на главной. */
internal fun incomeCell(c: Category, sums: Map<String, Long>?, precisions: Map<String, Int>) =
    Cell(Node(NodeKind.INCOME, c.id), c.name, multi(sums, precisions, compact = true, sep = "\n"), IncomeColor, icon = categoryIcon(c.icon))

/** Статья расхода на главной; [use] — её лимит: показывать ли ободок [ring] и цифры [digits]. */
internal fun expenseCell(
    c: Category, use: LimitUse?, sums: Map<String, Long>?, precisions: Map<String, Int>,
    ring: Boolean = LimitView.ring, digits: Boolean = LimitView.digits,
): Cell {
    val amount = if (use != null && digits) limitAmounts(sums, use, precisions) else multi(sums, precisions, compact = true, sep = "\n")
    return Cell(Node(NodeKind.EXPENSE, c.id), c.name, amount, ExpenseColor, icon = categoryIcon(c.icon), limit = use.takeIf { ring })
}

/**
 * Счёт на главной. На кружке — знак его валюты (₴, $, €; прочие — код): различает счета по валюте, имя — подпись.
 * Карточка ([cards]) — в цвете счёта [color] и с копейками, если не включено «Без копеек» (остаток крупно); кружок — общий жёлтый.
 */
internal fun accountCell(b: AccountBalance, cards: Boolean, color: Color?) = Cell(
    Node(NodeKind.ACCOUNT, b.accountId), b.name,
    "${fmt(b.balance, if (cards) b.precision else 0)} ${symbol(b.currencyCode)}",
    if (cards) color ?: AccountColor else AccountColor,
    b.balance < 0, initials = symbol(b.currencyCode),
)

private data class Dragging(val cell: Cell, val pos: Offset)

/** Принятый бросок: кружок [cell] летит из [start] в центр цели [end] (координаты корня), затем onDrop. */
private data class Absorb(val cell: Cell, val start: Offset, val end: Offset, val from: Node, val to: Node)

/** Горб 0→1→0 по фазе анимации 0..1 — пульс и подсветка суммы. */
private fun bump(phase: Float) = sin(PI * phase).toFloat()

@Composable
fun HomeScreen(
    dao: CashDao,
    today: Long, // epochDay; после полуночи новый приходит при возврате в приложение
    onAccount: (Long) -> Unit,
    onCategoryFeed: (Long) -> Unit, // долгий тап по статье — её лента (расход или доход)
    onNewAccount: () -> Unit,
    onReceipt: () -> Unit, // «Чек» в заголовке «Расходы»
    onDrop: (Node, Node) -> Unit,
    onToday: (epochDay: Long) -> Unit,
    onCurrencies: () -> Unit,
    backupError: String? = null, // последняя автокопия не удалась — почему
    onBackupError: () -> Unit = {},
    pulse: Set<Node> = emptySet(),
    onPulsed: () -> Unit = {},
) {
    var newCategory by remember { mutableStateOf<CategoryKind?>(null) } // «+» в заголовке «Доходы»/«Расходы»
    val month = remember(today) {
        val now = LocalDate.ofEpochDay(today)
        now.withDayOfMonth(1).toEpochDay() to now.withDayOfMonth(now.lengthOfMonth()).toEpochDay()
    }
    val balances by remember { dao.balances() }.collectAsState(initial = emptyList())
    val categories by remember { dao.allCategories() }.collectAsState(initial = emptyList())
    // В валюте счёта, без пересчёта — как в «Аналитике» и на виджете.
    val sums by remember(month) { dao.reportSums(month.first, month.second) }.collectAsState(initial = emptyList())
    val dayTotals by remember(today) { dao.dayTotals(today, today) }.collectAsState(initial = emptyList())
    val currencies by remember { dao.currencies() }.collectAsState(initial = emptyList())
    val limits by remember { dao.limits() }.collectAsState(initial = emptyList())
    // Эксперимент «счета карточками» — читается при входе на главный (переключают в настройках).
    val context = LocalContext.current
    val cards = remember { AccountCards.enabled(context) }
    var incomeCollapsed by remember { mutableStateOf(IncomePanel.collapsed(context)) }
    val accountColors by remember { if (cards) dao.allAccounts() else flowOf(emptyList()) }.collectAsState(initial = emptyList())
    val colorById = accountColors.associate { it.id to Color(accountArgb(it.id, it.color)) }

    val precisions = currencies.associate { it.code to it.precision }
    val order = currencies.inOrder().map { it.code } // валюты под кружками — в порядке окна «Валюты»
    val rolled = remember(categories, sums, order) { rollUp(categories, sums.sortedBy { order.indexOf(it.currencyCode) }) }
    val tops = categories.filter { it.parentId == null }
    val incomeCells = tops.filter { it.kind == CategoryKind.INCOME }.map { incomeCell(it, rolled[it.id], precisions) }.withInitials()
    // Свёрнутая панель: доходы за месяц; переносится только между валютами, число не рвётся по разрядам.
    val incomeTotal = multi(incomeTotals(sums, order), precisions, compact = true, sep = "\n")
        .replace(' ', '\u00A0').replace("\n", " · ")
    val expenseTops = tops.filter { it.kind == CategoryKind.EXPENSE }
    val limitUses = remember(categories, sums, limits, currencies) { limitUses(categories, sums, limits, currencies) }
    val expenseCells = expenseTops.map { expenseCell(it, limitUses[it.id], rolled[it.id], precisions) }.withInitials()
    val accountCells = balances.inUserOrder().map { accountCell(it, cards, colorById[it.accountId]) }

    // Валюты на плашке «Баланс» — в порядке окна «Валюты» (тап по плашке — оно).
    val balanceLines = balanceText(balanceGroups(balances, currencies.inOrder().map { it.code }), currencies.main()?.code, precisions)
    val dayNetLines = dayNet(dayTotals, currencies.inOrder().map { it.code }, currencies.main()?.code, precisions)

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
    val cardsState = rememberLazyListState()
    var cardsRow by remember { mutableStateOf(Rect.Zero) } // видимая часть ленты карточек; кружками — пусто
    val cardsEdge = with(density) { 48.dp.toPx() }
    val cardsStep = with(density) { 4.dp.toPx() } // карточка проезжает за ~0,6 с — на неё успевают навести

    // Автопрокрутка: палец с кружком у верхнего/нижнего края видимой области — ряды едут,
    // у левого/правого края ленты карточек — едет лента (иначе до счетов за краем не дотащить).
    // drag меняется каждый кадр — экран читает только производные (derivedStateOf), иначе
    // при перетаскивании перерисовывался бы целиком.
    val dragging by remember { derivedStateOf { drag != null } }
    LaunchedEffect(dragging) {
        while (dragging) {
            val pos = drag?.pos ?: break
            val step = edgeScroll(pos.y, visible.top, visible.bottom, edge, 24f)
            if (step != 0f) scroll.scrollBy(step)
            if (pos.y >= cardsRow.top && pos.y < cardsRow.bottom) {
                val side = edgeScroll(pos.x, cardsRow.left, cardsRow.right, cardsEdge, cardsStep)
                // Приоритет выше пальца: карточку могли схватить, пока лента ещё ехала.
                if (side != 0f) cardsState.scroll(MutatePriority.PreventUserInput) { scrollBy(side) }
            }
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
        // Кружков свёрнутой панели не будет — их не ждём.
        withTimeoutOrNull(1000) {
            snapshotFlow { pulse.all { it in bounds || incomeCollapsed && it.kind == NodeKind.INCOME } }.first { it }
        }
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
        val account = dao.lastAccount(expense) ?: dao.balances().first().firstOrNull()?.accountId
        if (account == null) {
            Toast.makeText(context, NO_ACCOUNTS, Toast.LENGTH_LONG).show()
            return@launch
        }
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
        val mine = remember { arrayOfNulls<Offset>(1) }
        DisposableEffect(node) {
            onDispose {
                val left = copies[node]?.apply { remove(mine) }
                val other = left?.values?.lastOrNull()
                if (other != null) bounds[node] = other else bounds.remove(node)
            }
        }
        // Карточку, которую тащат, лента не выбрасывает, уехав от неё, — иначе жест оборвётся.
        val pinnable = LocalPinnableContainer.current
        val held = dragCell?.node == node
        DisposableEffect(pinnable, held) {
            val pin = if (held) pinnable?.pin() else null
            onDispose { pin?.release() }
        }
        // Перетаскивание — сразу, как палец сдвинулся (без задержки); тап — открыть. Экран листается
        // свайпом по заголовкам секций и по расходам: они не тащатся.
        // Расход — только цель броска: сам не тащится.
        val base = Modifier
            .onGloballyPositioned {
                mine[0] = it.positionInRoot() // не boundsInRoot: тот обрезан краем ленты, а палец — от края карточки
                copies.getOrPut(node) { LinkedHashMap() }[mine] = it.boundsInRoot()
                bounds[node] = it.boundsInRoot()
            }
            .then(if (node.kind == NodeKind.EXPENSE) Modifier else Modifier.pointerInput(node, dragAfterLongPress) {
                val start = { p: Offset ->
                    if (absorbing == null) mine[0]?.let {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        drag = Dragging(currentCell, it + p)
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
                // Отмена приходит и от карточки, которую лента выбросила за край, — чужое перетаскивание не трогаем.
                val cancel = {
                    if (drag?.cell?.node == node) {
                        dragEndedAt = SystemClock.uptimeMillis()
                        drag = null
                    }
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
                // Баланс и «+/− за день» — две плашки равной высоты; «+/− за день» — вход в ленту дня.
                // Расходов за месяц здесь нет: месяц — вкладка «История».
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().height(IntrinsicSize.Min)
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Баланс — акцентная плашка, крупнее и жирнее сумм расходов.
                    HeaderValue(
                        "Баланс",
                        AnnotatedString(balanceLines),
                        Modifier.weight(1.3f), // длиннее сумм за день
                        accent = true,
                        maxLines = 4,
                        onClickLabel = "Валюты и курсы",
                        onClick = onCurrencies,
                    )
                    HeaderValue(
                        "+/− за день",
                        netText(dayNetLines),
                        Modifier.weight(1f),
                        maxLines = 4, // строка на валюту, как у баланса
                        onClickLabel = "Статистика за день",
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
                backupError?.let { BackupWarning(it, onBackupError) }
                Grid(
                    "Доходы", incomeCells, target, pulse, pulsePhase, onAdd = { newCategory = CategoryKind.INCOME },
                    collapsed = incomeCollapsed, summary = incomeTotal,
                    onToggle = {
                        // Не посреди перетаскивания: кружок исчез бы вместе с жестом, и бросок завис бы.
                        if (clickAllowed()) {
                            incomeCollapsed = !incomeCollapsed
                            IncomePanel.save(context, incomeCollapsed)
                        }
                    },
                ) { cellModifier(it) }
                if (cards) {
                    Cards(
                        "Счета", accountCells, target, pulse, pulsePhase, onAdd = onNewAccount,
                        state = cardsState, rowModifier = Modifier.onGloballyPositioned { cardsRow = it.boundsInRoot() },
                    ) { cellModifier(it, dragAfterLongPress = true) }
                } else {
                    Grid("Счета", accountCells, target, pulse, pulsePhase, onAdd = onNewAccount, addLabel = "Новый счёт") { cellModifier(it) }
                }
                Grid(
                    "Расходы", expenseCells, target, pulse, pulsePhase, onAdd = { newCategory = CategoryKind.EXPENSE },
                    action = { FilledTonalButton(onClick = { if (clickAllowed()) onReceipt() }) { Text("Чек") } },
                ) { cellModifier(it) }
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

    newCategory?.let { kind ->
        NameDialog(if (kind == CategoryKind.INCOME) "Новая статья дохода" else "Новая статья расхода", "", onDismiss = { newCategory = null }) { n ->
            newCategory = null
            scope.launch { dao.insertCategory(Category(name = n, kind = kind)) }
        }
    }
}

/** Автокопия не удалась: без этого о сбое узнали бы, только заглянув в «Настройки» → «Данные». */
@Composable
private fun BackupWarning(error: String, onClick: () -> Unit) = Surface(
    onClick = onClick,
    color = MaterialTheme.colorScheme.errorContainer,
    shape = RoundedCornerShape(16.dp),
    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp),
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("Автокопия не удалась", style = MaterialTheme.typography.titleSmall)
        Text("Причина: $error. Нажмите, чтобы открыть «Данные».", style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
}

/** Строки «+/− за день» своими цветами: плюс — зелёный, минус — красный, ноль — серый. */
@Composable
private fun netText(lines: List<NetLine>): AnnotatedString {
    val plus = incomeColor()
    val minus = MaterialTheme.colorScheme.error
    val zero = MaterialTheme.colorScheme.onSurfaceVariant
    return buildAnnotatedString {
        lines.forEachIndexed { i, l ->
            if (i > 0) append("\n")
            withStyle(SpanStyle(color = if (l.sign > 0) plus else if (l.sign < 0) minus else zero)) { append(l.text) }
        }
    }
}

@Composable
internal fun HeaderValue(
    title: String,
    value: AnnotatedString,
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
/**
 * Ряд кружков с заголовком; [onAdd] — кнопка «+» справа в заголовке (новая статья).
 * [onToggle] — панель сворачивается нажатием на заголовок; у свёрнутой ([collapsed]) вместо кружков [summary].
 */
internal fun Grid(
    title: String,
    cells: List<Cell>,
    hover: Node?,
    pulse: Set<Node>,
    pulsePhase: () -> Float,
    onAdd: (() -> Unit)? = null,
    addLabel: String = "Новая статья: $title",
    collapsed: Boolean = false,
    summary: String = "",
    onToggle: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    cellModifier: @Composable (Cell) -> Modifier,
) = Section(bottom = if (collapsed) 0.dp else 8.dp) { // свёрнутая — одна строка, по центру плашки
    SectionHeader(title, onAdd, addLabel, collapsed, summary, onToggle, action)
    if (collapsed) return@Section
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
                        // Строка на валюту — отдельным текстом: длинное число обрезается «…», а не рвётся по разрядам.
                        for (line in c.amount.lines()) Text(
                            line,
                            style = if (line.startsWith(LIMIT_PREFIX)) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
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
fun Section(bottom: Dp = 8.dp, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
        .background(plaqueColor(), RoundedCornerShape(20.dp))
        .padding(bottom = bottom),
    content = content,
)

/** Заголовок секции; [onAdd] — «+» справа, [action] — кнопка перед ним; [onToggle] — вся строка, кроме «+», сворачивает секцию. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SectionHeader(
    title: String,
    onAdd: (() -> Unit)?,
    addLabel: String,
    collapsed: Boolean = false,
    summary: String = "",
    onToggle: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val toggle = if (onToggle == null) Modifier else Modifier
        .clip(RoundedCornerShape(20.dp))
        .clickable(onClickLabel = if (collapsed) "развернуть" else "свернуть", role = Role.Button, onClick = onToggle)
    Row(
        Modifier.fillMaxWidth().then(toggle).padding(start = 16.dp, top = if (onAdd == null) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Сумма не влезла рядом с названием — целиком уходит на строку ниже.
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (onToggle != null) {
                    Icon(if (collapsed) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp, null, Modifier.padding(start = 4.dp, end = 8.dp))
                }
            }
            if (collapsed) Text(summary, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleSmall)
        }
        action?.invoke()
        if (onAdd != null) {
            AddButton(addLabel, Modifier.padding(horizontal = 4.dp), onAdd)
        }
    }
}

/** «+» во всех разделах: на фоне, чтобы было видно, что это кнопка. */
@Composable
internal fun AddButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    FilledTonalIconButton(onClick = onClick, modifier = modifier) { Icon(Icons.Filled.Add, label) }

/** Счета карточками (эксперимент): видно две целиком и край третьей; лента от первого счёта до последнего. */
@Composable
internal fun Cards(
    title: String,
    cells: List<Cell>,
    hover: Node?,
    pulse: Set<Node>,
    pulsePhase: () -> Float,
    onAdd: (() -> Unit)?,
    state: LazyListState,
    rowModifier: Modifier,
    cellModifier: @Composable (Cell) -> Modifier,
) = Section {
    SectionHeader(title, onAdd, "Новый счёт")
    val width = (LocalConfiguration.current.screenWidthDp.dp - 32.dp) / 2.3f // экран − поля плашки и ленты
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start), // карточка встаёт к левому краю
        contentPadding = PaddingValues(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).then(rowModifier),
    ) {
        items(cells) { c ->
            AccountCard(c, cellModifier(c).width(width), highlighted = c.node == hover, pulse = if (c.node in pulse) pulsePhase else null)
        }
    }
}

/** Текст на карточке: тёмный на светлом цвете счёта, белый на тёмном. */
internal fun onCard(color: Color) = if (color.luminance() > 0.5f) Color(0xFF1C1B1F) else Color.White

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
            // Подсветка цели важнее: ободок лимита на это время скрыт.
            .then(if (highlighted) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape) else cell.limit?.let { Modifier.limitRing(it) } ?: Modifier)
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
