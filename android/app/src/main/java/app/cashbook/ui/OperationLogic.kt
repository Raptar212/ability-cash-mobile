package app.cashbook.ui

import app.cashbook.data.AccountBalance
import app.cashbook.data.Category
import app.cashbook.data.DaySum
import app.cashbook.data.Exchange
import app.cashbook.data.Money
import app.cashbook.data.Operation
import app.cashbook.data.OperationType
import app.cashbook.data.ReportSum
import app.cashbook.data.type
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Collator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sign

/** Кружок главного экрана: статья дохода, счёт или статья расхода. */
enum class NodeKind { INCOME, ACCOUNT, EXPENSE }

data class Node(val kind: NodeKind, val id: Long)

/** Какую операцию даёт перетаскивание [from] → [to]; null — пара ничего не создаёт. */
fun dropType(from: Node, to: Node): OperationType? = when {
    from.kind == NodeKind.INCOME && to.kind == NodeKind.ACCOUNT -> OperationType.INCOME
    from.kind == NodeKind.ACCOUNT && to.kind == NodeKind.EXPENSE -> OperationType.EXPENSE
    from.kind == NodeKind.ACCOUNT && to.kind == NodeKind.ACCOUNT && from.id != to.id -> OperationType.TRANSFER
    else -> null
}

/** «INCOME:3>ACCOUNT:5» — для rememberSaveable (переживает поворот). */
fun encodeDrop(from: Node, to: Node) = "${from.kind}:${from.id}>${to.kind}:${to.id}"

fun decodeDrop(s: String): Pair<Node, Node> {
    val (a, b) = s.split('>').map { part ->
        val (kind, id) = part.split(':')
        Node(NodeKind.valueOf(kind), id.toLong())
    }
    return a to b
}

/**
 * Операция из перетаскивания. [amount] — списано (или получено для дохода), [received] —
 * зачислено при обмене (null — та же сумма), у расхода/дохода — сумма в базовой валюте
 * (`baseAmount`, null — нет). [categoryId] null — статья самого кружка.
 */
fun buildOperation(
    from: Node,
    to: Node,
    amount: Long,
    received: Long?,
    categoryId: Long?,
    date: Long,
    position: Int,
    comment: String,
): Operation = when (dropType(from, to)) {
    OperationType.INCOME -> Operation(
        date = date, position = position, incomeAccountId = to.id, incomeAmount = amount,
        categoryId = categoryId ?: from.id, comment = comment, baseAmount = received,
    )
    OperationType.EXPENSE -> Operation(
        date = date, position = position, expenseAccountId = from.id, expenseAmount = amount,
        categoryId = categoryId ?: to.id, comment = comment, baseAmount = received,
    )
    OperationType.TRANSFER -> Operation(
        date = date, position = position, expenseAccountId = from.id, expenseAmount = amount,
        incomeAccountId = to.id, incomeAmount = received ?: amount, comment = comment,
    )
    null -> throw IllegalArgumentException("Перетаскивание $from → $to не создаёт операцию")
}

/**
 * Курс между суммой «из» и суммой «в»: `perFrom` — «1 из = value в», иначе «1 в = value из».
 * Сторона выбирается так, чтобы value ≥ 1 (41,5 ₴ за $, а не 0,0241 $ за ₴). value ×10000.
 */
data class Rate(val perFrom: Boolean, val value: Long)

/** Курс из двух сумм (обе > 0), 4 знака после запятой. */
fun rateOf(from: Long, to: Long): Rate {
    val perFrom = to >= from
    val (num, den) = if (perFrom) to to from else from to to
    return Rate(perFrom, BigDecimal(num).divide(BigDecimal(den), 4, RoundingMode.HALF_UP).movePointRight(4).toLong())
}

/** Курс для пары [fromCode] → [toCode] из прошлой операции [e] (в любом направлении). */
fun rateFrom(e: Exchange, fromCode: String): Rate =
    if (e.fromCode == fromCode) rateOf(e.fromAmount, e.toAmount) else rateOf(e.toAmount, e.fromAmount)

/** Сумма «в» по сумме «из» [amount] и курсу, с округлением до [precision]; null — курс 0 или переполнение. */
fun convert(amount: Long, rate: Rate, precision: Int): Long? {
    if (rate.value <= 0) return null
    val a = BigDecimal.valueOf(amount, 4)
    val r = BigDecimal.valueOf(rate.value, 4)
    val out = if (rate.perFrom) a.multiply(r) else a.divide(r, precision, RoundingMode.HALF_UP)
    return try {
        out.setScale(precision, RoundingMode.HALF_UP).movePointRight(4).longValueExact()
    } catch (e: ArithmeticException) {
        null
    }
}

/**
 * Вторая сумма сохранённой операции остаётся в силе, пока первая ([amount]) равна записанной [saved];
 * первую исправили — вторая считается по курсу. Введённая руками ([touched]) главнее курса всегда.
 */
fun keepsSecond(second: String, touched: Boolean, amount: Long?, saved: Long?): Boolean =
    second.isNotEmpty() && (touched || (amount != null && amount == saved))

/** Вторая сумма записанной операции: зачисление перевода, у расхода и дохода — сумма в базовой валюте; null — нет. */
fun secondOf(op: Operation): Long? = if (op.type == OperationType.TRANSFER) op.incomeAmount else op.baseAmount

/**
 * В форме есть незаписанный ввод: строки сумм или комментарий не те, с которых она открылась (поля [seed], у новой
 * операции пусто). [moved] — сменили счёт, статью или дату; в новой операции одно это ещё не ввод.
 */
fun hasInput(seed: Operation?, expr: String, expr2: String, comment: String, moved: Boolean): Boolean =
    expr != seed?.let { toExpr(it.expenseAmount ?: it.incomeAmount!!) }.orEmpty() ||
        expr2 != seed?.let(::secondOf)?.let(::toExpr).orEmpty() ||
        comment.trim() != seed?.comment.orEmpty().trim() ||
        (seed != null && moved)

/**
 * Вторая сумма (строка ввода) после смены счетов на другие валюты: вернулись к валютам операции [seed] —
 * снова её сумма, иначе пусто (посчитается по курсу). Валюты — списания и зачисления, null — сторона статьи.
 */
fun secondAfterSwitch(seed: Operation?, original: Pair<String?, String?>, now: Pair<String?, String?>): String =
    if (now == original) seed?.let(::secondOf)?.let(::toExpr).orEmpty() else ""

/** Суммы обмена в строках ввода; [touched] — вторая держится, даже когда первую меняют. */
data class SwappedSums(val first: String, val second: String, val touched: Boolean)

/**
 * Обмен развернули (100 $ → 4 150 ₴ стал ₴ → $): суммы меняются местами вместе с валютами. Вторая ещё не
 * известна (нет курса) — введённая сумма остаётся в своей валюте, а первую надо ввести.
 */
fun swapSums(amount: Long?, received: Long?) =
    SwappedSums(received?.let(::toExpr).orEmpty(), amount?.let(::toExpr).orEmpty(), touched = received == null)

/**
 * Перевод [seed] в одной валюте с разными суммами (комиссия, из AbilityCash): в окне видны обе, иначе
 * правка их уравняла бы. [codes] — валюты прежних и выбранных счетов: сменилась — это уже не он.
 */
fun isFeeTransfer(seed: Operation?, codes: List<String?>): Boolean =
    seed?.type == OperationType.TRANSFER && seed.incomeAmount != seed.expenseAmount && codes.distinct().size == 1

/** Счета перевода после выбора [id] для списания ([source]) или зачисления; выбран счёт другой стороны — меняются местами. */
fun pickTransfer(from: Long, to: Long, source: Boolean, id: Long): Pair<Long, Long> = when {
    source -> id to (if (id == to) from else to)
    else -> (if (id == from) to else from) to id
}

/** Потолок суммы операции: остатки и суммы за месяц остаются в диапазоне `Money.format`. */
val MAX_OPERATION = Money.parse("1000000000000")

/** Ошибка суммы для показа; null — сумма годится. */
fun amountError(amount: Long?): String? = when {
    amount == null -> "Неверная сумма"
    amount <= 0 -> "Сумма должна быть больше нуля"
    amount > MAX_OPERATION -> "Слишком большая сумма"
    else -> null
}

/**
 * Свёртка сумм по статьям до верхнего уровня: id верхней статьи → (код валюты → сумма).
 * Подстатьи любой глубины складываются в своего верхнего предка; операции без статьи не входят.
 */
fun rollUp(categories: List<Category>, sums: List<ReportSum>): Map<Long, Map<String, Long>> {
    val byId = categories.associateBy { it.id }
    val out = mutableMapOf<Long, MutableMap<String, Long>>()
    for (s in sums) {
        val m = out.getOrPut(topCategory(byId, s.categoryId ?: continue)) { mutableMapOf() }
        m[s.currencyCode] = (m[s.currencyCode] ?: 0L) + s.amount
    }
    return out
}

/** Все доходы из [sums] по валютам, без пересчёта, вместе с доходами без статьи; валюты — в порядке [order]. */
fun incomeTotals(sums: List<ReportSum>, order: List<String>): Map<String, Long> =
    sums.filter { !it.expense }.sortedBy { order.indexOf(it.currencyCode) }
        .groupingBy { it.currencyCode }.fold(0L) { total, s -> total + s.amount }

/** Верхний предок статьи [id] (сама, если верхняя или неизвестна). */
fun topCategory(byId: Map<Long, Category>, id: Long): Long {
    var c = byId[id] ?: return id
    repeat(byId.size) { c = byId[c.parentId ?: return c.id] ?: return c.id }
    return c.id // цикл в parentId — не зависаем
}

/** Перетаскивание, которым создаётся [op], — для окна правки; доход/расход без статьи или на удалённой — с [NO_CATEGORY_ID]. */
fun dropOf(op: Operation, categories: List<Category>): Pair<Node, Node> {
    val top = topKey(categories.associateBy { it.id }, op.categoryId)
    return when (op.type) {
        OperationType.INCOME -> Node(NodeKind.INCOME, top) to Node(NodeKind.ACCOUNT, op.incomeAccountId!!)
        OperationType.EXPENSE -> Node(NodeKind.ACCOUNT, op.expenseAccountId!!) to Node(NodeKind.EXPENSE, top)
        OperationType.TRANSFER -> Node(NodeKind.ACCOUNT, op.expenseAccountId!!) to Node(NodeKind.ACCOUNT, op.incomeAccountId!!)
    }
}

/** Служебные слова не дают букву инициалам: «Кафе и рестораны» → «КР», а не «КИ». */
private val STOP_WORDS = setOf("и", "в", "во", "на", "с", "со", "для", "по", "за", "о", "об", "от", "из", "к", "and", "of", "for")

/**
 * Инициалы кружков одного ряда — разные у разных названий: «Подработка» → «По», «Подарки» → «Пд».
 * Два слова и больше — первые буквы двух первых значимых слов («Прочие доходы» → «ПД»), одно — первая
 * буква и следующая по слову, ещё не занятая в ряду. Все варианты заняты — повтор первого.
 */
fun circleInitials(names: List<String>): List<String> {
    val used = mutableSetOf<String>()
    return names.map { name ->
        val words = name.split(Regex("[^\\p{L}\\d]+")).filter { w -> w.any { it.isLetter() } }
        val meaningful = words.filter { it.lowercase() !in STOP_WORDS }.ifEmpty { words }
        val first = meaningful.firstOrNull().orEmpty().filter { it.isLetter() }
        val candidates = buildList {
            if (meaningful.size >= 2) add("${first.first()}${meaningful[1].first { it.isLetter() }}".uppercase())
            if (first.isNotEmpty()) {
                val head = first.first().uppercaseChar()
                for (c in first.drop(1)) add("$head$c") // регистр второй буквы — как в названии: «USD» → «US»
                add(head.toString())
            }
        }.distinct()
        val pick = candidates.firstOrNull { it !in used } ?: candidates.firstOrNull().orEmpty()
        used += pick
        pick
    }
}

/** Показ ввода калькулятора: разряды целой части через пробел, как в `Money.format` («12500,5+1000» → «12 500,5+1 000»). */
fun groupDigits(expr: String): String =
    Regex("(?<![,\\d])\\d{4,}").replace(expr) { it.value.reversed().chunked(3).joinToString(" ").reversed() }

/** Сумма как ввод калькулятора: 125000 → «12,5», без пробелов и лишних нулей. */
fun toExpr(amount: Long): String = Money.format(amount, 4).replace(" ", "").trimEnd('0').trimEnd(',')

/** День ленты: операции в порядке запроса и расходы дня по коду валюты. */
data class Day(val date: Long, val operations: List<Operation>, val expenses: Map<String, Long>)

/** Группировка по дням с сохранением порядка [ops]; [currencyOf] — код валюты по id счёта. */
fun byDay(ops: List<Operation>, currencyOf: Map<Long, String>): List<Day> =
    ops.groupBy { it.date }.map { (date, list) ->
        val expenses = list.filter { it.type == OperationType.EXPENSE }
            .groupBy({ currencyOf[it.expenseAccountId] ?: "?" }, { it.expenseAmount!! })
            .mapValues { it.value.sum() }
        Day(date, list, expenses)
    }

/**
 * Подходит ли [op] под поиск [query]: подстрока в комментарии, названии статьи (и её родителей) или
 * счёта; строка-сумма («120», «12,5», «12.5») — ещё и равенство суммы расхода/дохода. Регистр —
 * в Kotlin, а не `LIKE`: SQLite не различает регистр только у ASCII, кириллицу бы не нашёл.
 */
fun matchesQuery(op: Operation, query: String, categories: Map<Long, Category>, accountNames: Map<Long, String>): Boolean {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return true
    val amount = runCatching { Money.parse(q) }.getOrNull()
    if (amount != null && (op.expenseAmount == amount || op.incomeAmount == amount)) return true
    val texts = buildList {
        add(op.comment)
        var id = op.categoryId
        var guard = categories.size + 1 // цикл в parentId — не зависаем
        while (id != null && guard-- > 0) {
            val c = categories[id] ?: break
            add(c.name)
            id = c.parentId
        }
        op.expenseAccountId?.let { accountNames[it] }?.let(::add)
        op.incomeAccountId?.let { accountNames[it] }?.let(::add)
    }
    return texts.any { it.lowercase().contains(q) }
}

/** Доходы и расходы одной валюты за период; [net] — разница. */
data class PeriodTotal(val code: String, val income: Long, val expense: Long) {
    val net get() = income - expense
}

/** Итоги [ops] по валюте счёта (не `baseAmount`), по коду; переводы не считаются. */
fun periodTotals(ops: List<Operation>, currencyOf: Map<Long, String>): List<PeriodTotal> {
    val income = mutableMapOf<String, Long>()
    val expense = mutableMapOf<String, Long>()
    for (op in ops) when (op.type) {
        OperationType.EXPENSE -> expense.merge(currencyOf[op.expenseAccountId] ?: "?", op.expenseAmount!!, Long::plus)
        OperationType.INCOME -> income.merge(currencyOf[op.incomeAccountId] ?: "?", op.incomeAmount!!, Long::plus)
        OperationType.TRANSFER -> Unit
    }
    return (income.keys + expense.keys).sorted().map { PeriodTotal(it, income[it] ?: 0, expense[it] ?: 0) }
}

/** Строка итога валюты: «Доходы +1 000 ₴ · Расходы −300 ₴ · Итог 700 ₴»; нулевая часть скрыта, при одной части «Итог» не нужен. */
fun totalLine(t: PeriodTotal, precision: Int): String {
    fun sum(v: Long) = "${fmt(v, precision)} ${symbol(t.code)}"
    val parts = buildList {
        if (t.income != 0L) add("Доходы +${sum(t.income)}")
        if (t.expense != 0L) add("Расходы −${sum(t.expense)}")
        if (t.income != 0L && t.expense != 0L) add("Итог ${sum(t.net)}")
    }
    return parts.joinToString(" · ")
}

/** Подсказки комментария: из [recent] те, что содержат введённое [typed] (без регистра) и не равны ему. */
fun commentHints(recent: List<String>, typed: String): List<String> {
    val t = typed.trim()
    return recent.filter { it != t && it.contains(t, ignoreCase = true) }
}

/** Операция трогает один из счетов [ids] (например, архивных) — по ней нельзя вводить новую. */
fun usesAccount(op: Operation, ids: Set<Long>) = listOfNotNull(op.expenseAccountId, op.incomeAccountId).any { it in ids }

/** Статьи в списках выбора — по алфавиту (русская сортировка: «ё» рядом с «е», регистр не главный). */
val ByName: Comparator<Category> = Collator.getInstance(Locale("ru")).let { collator -> compareBy(collator) { it.name } }

/** Потомки статьи в порядке дерева (родитель, затем его дети), с глубиной для отступа; братья — по алфавиту. */
fun descendants(categories: List<Category>, rootId: Long): List<Pair<Category, Int>> {
    val children = categories.groupBy { it.parentId }
    val out = mutableListOf<Pair<Category, Int>>()
    fun walk(id: Long, depth: Int) {
        for (c in children[id].orEmpty().sortedWith(ByName)) {
            out += c to depth
            walk(c.id, depth + 1)
        }
    }
    walk(rootId, 0)
    return out
}

/** Калькулятор суммы: выражение из цифр, «,» и + − × ÷; арифметика в ×10000 без Float. */
object Calc {
    const val OPS = "+−×÷"
    private const val MAX_DIGITS = 13

    /** Строка выражения после нажатия [key] (цифра, ',', оператор или '⌫'). */
    fun press(expr: String, key: Char): String {
        val cur = expr.takeLastWhile { it !in OPS }
        return when {
            key == '⌫' -> expr.dropLast(1)
            key in OPS -> when {
                expr.isEmpty() -> expr
                expr.last() in OPS -> expr.dropLast(1) + key
                else -> expr + key
            }
            key == ',' -> when {
                ',' in cur -> expr
                cur.isEmpty() -> "${expr}0,"
                else -> "$expr,"
            }
            key in '0'..'9' -> when {
                ',' in cur && cur.substringAfter(',').length >= 4 -> expr
                cur.count { it != ',' } >= MAX_DIGITS -> expr
                cur == "0" -> expr.dropLast(1) + key
                else -> expr + key
            }
            else -> expr
        }
    }

    /** Значение выражения, округлённое до [precision] знаков; null — пусто, ÷0 или переполнение. */
    fun eval(expr: String, precision: Int = 2): Long? = try {
        val e = expr.trimEnd { it in OPS }
        if (e.isEmpty()) {
            null
        } else {
            val nums = mutableListOf<Long>()
            val ops = mutableListOf<Char>()
            var start = 0
            for ((i, c) in e.withIndex()) {
                if (c in OPS) {
                    nums += Money.parse(e.substring(start, i))
                    ops += c
                    start = i + 1
                }
            }
            nums += Money.parse(e.substring(start))
            // Сначала × и ÷, потом + и −.
            val terms = mutableListOf(nums[0])
            val addOps = mutableListOf<Char>()
            for (i in ops.indices) {
                val b = nums[i + 1]
                when (ops[i]) {
                    '×' -> terms[terms.lastIndex] = roundDiv(Math.multiplyExact(terms.last(), b), Money.SCALE)
                    '÷' -> {
                        if (b == 0L) throw ArithmeticException("÷0")
                        terms[terms.lastIndex] = roundDiv(Math.multiplyExact(terms.last(), Money.SCALE), b)
                    }
                    else -> {
                        addOps += ops[i]
                        terms += b
                    }
                }
            }
            var acc = terms[0]
            for (i in addOps.indices) {
                acc = if (addOps[i] == '+') Math.addExact(acc, terms[i + 1]) else Math.subtractExact(acc, terms[i + 1])
            }
            roundDiv(acc, Money.pow10(4 - precision)) * Money.pow10(4 - precision)
        }
    } catch (e: ArithmeticException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    /** n / d с округлением половины от нуля. */
    private fun roundDiv(n: Long, d: Long): Long {
        val q = n / d
        val r = n % d
        if (r == 0L) return q
        val twice = Math.multiplyExact(Math.abs(r), 2L)
        val sign = if ((n < 0) != (d < 0)) -1 else 1
        return if (twice >= Math.abs(d)) q + sign else q
    }
}

/** Строка «+/− за день» валюты [code]; [sign] 1 — доходов больше (зелёный), −1 — расходов (красный), 0 — серый. */
data class NetLine(val code: String, val text: String, val sign: Int)

/** Место валюты в порядке пользователя [order]; неизвестная — в конец. */
private fun rank(order: List<String>, code: String) = order.indexOf(code).let { if (it < 0) Int.MAX_VALUE else it }

/**
 * Доходы − расходы за день по валюте счёта (без пересчёта), в порядке [order]. Знак и цвет — по
 * показанному числу: с «Без копеек» −0,18 → ноль. Валюты с нулём не показываются; всё по нулям —
 * одна серая строка «0» со знаком главной валюты [main].
 */
fun dayNet(sums: List<DaySum>, order: List<String>, main: String?, precisions: Map<String, Int>): List<NetLine> {
    val net = sums.groupBy { it.currencyCode }.mapValues { (_, v) -> v.sumOf { if (it.expense) -it.amount else it.amount } }
    val lines = net.entries.sortedBy { rank(order, it.key) }.mapNotNull { (code, v) ->
        val shown = fmt(abs(v), precisions[code] ?: 2)
        // «—» (вне диапазона формата) — не ноль: строка остаётся, сумма не пропадает молча.
        if (shown != "—" && shown.none { it in '1'..'9' }) null else NetLine(code, "${if (v > 0) "+" else "−"}$shown ${symbol(code)}", v.sign)
    }
    return lines.ifEmpty { listOf(NetLine(main.orEmpty(), if (main == null) "0" else "0 ${symbol(main)}", 0)) }
}

/**
 * Доходы ([expense] false) или расходы за день по валютам в порядке [order], валюта на строку:
 * «+900,00 ₴», «−400,18 ₴\n−10,00 $». Как в [dayNet], валюта, чья сумма показывается нулём
 * («Без копеек», −0,18), отбрасывается; ничего не осталось — null.
 */
fun daySide(sums: List<DaySum>, expense: Boolean, order: List<String>, precisions: Map<String, Int>): String? {
    val byCode = sums.filter { it.expense == expense }.groupBy { it.currencyCode }.mapValues { (_, v) -> v.sumOf { it.amount } }
    val sign = if (expense) "−" else "+"
    return byCode.entries.sortedBy { rank(order, it.key) }
        .map { (code, v) -> code to fmt(v, precisions[code] ?: 2) }
        .filter { (_, shown) -> shown == "—" || shown.any { it in '1'..'9' } }
        .joinToString("\n") { (code, shown) -> "$sign$shown ${symbol(code)}" }
        .ifEmpty { null }
}

/** Шаг автопрокрутки при перетаскивании: палец ближе [edge] к концу — [step], к началу — −[step], иначе 0. */
fun edgeScroll(pos: Float, start: Float, end: Float, edge: Float, step: Float): Float = when {
    pos > end - edge -> step
    pos < start + edge -> -step
    else -> 0f
}

/** Сумма [shown] (из [fmt]) показана нулём; «—» (вне диапазона формата) — не ноль. */
fun showsZero(shown: String) = shown != "—" && shown.none { it in '1'..'9' }

/** Баланс валюты [code]: сумма [total] остатков счетов [accounts]. */
data class BalanceGroup(val code: String, val total: Long, val accounts: List<AccountBalance>)

/** Счета по валютам в порядке [order]; внутри валюты — в порядке [balances]. */
fun balanceGroups(balances: List<AccountBalance>, order: List<String>): List<BalanceGroup> =
    balances.groupBy { it.currencyCode }.map { (code, v) -> BalanceGroup(code, v.sumOf { it.balance }, v) }
        .sortedBy { rank(order, it.code) }

/**
 * Плашка «Баланс», валюта на строку. Как в [dayNet], валюта, чья сумма показывается нулём, не
 * выводится; всё по нулям — одна строка «0» со знаком главной валюты [main].
 */
fun balanceText(groups: List<BalanceGroup>, main: String?, precisions: Map<String, Int>): String =
    groups.map { it.code to fmt(it.total, precisions[it.code] ?: 2) }
        .filterNot { (_, shown) -> showsZero(shown) }
        .joinToString("\n") { (code, shown) -> "$shown ${symbol(code)}" }
        .ifEmpty { if (main == null) "0" else "0 ${symbol(main)}" }
