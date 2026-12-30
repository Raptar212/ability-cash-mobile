package app.cashbook.ui

import app.cashbook.data.Category
import app.cashbook.data.CategoryKind
import app.cashbook.data.DaySum
import app.cashbook.data.Operation
import app.cashbook.data.OperationType
import app.cashbook.data.ReportSum
import app.cashbook.data.type
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

/** Доля круга: статья ([id] null — «Другое»), сумма, есть ли у статьи подстатьи для раскрытия, число операций. */
data class Slice(val id: Long?, val name: String, val amount: Long, val hasChildren: Boolean, val count: Int = 0)

/** Период графиков: месяц, год или всё время. */
enum class Period { MONTH, YEAR, ALL }

/** Пара столбиков периода [key] (месяц или год): расходы и доходы в одной валюте. */
data class Bar<K>(val key: K, val expense: Long, val income: Long)

const val NO_SUBCATEGORY = "Без подстатьи"
const val OTHER = "Другое"
const val NO_CATEGORY = "Без статьи"
/** id строки [NO_CATEGORY]: операции без статьи или на удалённой статье. */
const val NO_CATEGORY_ID = -1L

/** Строка верхнего уровня для статьи [cat]: её верхний предок; без статьи или удалена — [NO_CATEGORY_ID]. */
internal fun topKey(byId: Map<Long, Category>, cat: Long?): Long =
    if (cat == null || cat !in byId) NO_CATEGORY_ID else topCategory(byId, cat)

/**
 * Расходы или доходы ([kind]) в валюте счёта [code] по статьям, по убыванию: [parent] null — свёрнуты до
 * верхних статей и «Без статьи», иначе до прямых подстатей [parent] (операции на ней самой — «Без подстатьи»).
 */
fun slices(categories: List<Category>, sums: List<ReportSum>, kind: CategoryKind, code: String, parent: Long?): List<Slice> {
    val byId = categories.associateBy { it.id }
    val withChildren = categories.mapNotNull { it.parentId }.toSet()
    val acc = LinkedHashMap<Long, Long>()
    val counts = HashMap<Long, Int>()
    for (s in sums) {
        if (s.currencyCode != code || s.expense != (kind == CategoryKind.EXPENSE)) continue
        val key = if (parent == null) topKey(byId, s.categoryId) else childUnder(byId, s.categoryId ?: continue, parent) ?: continue
        acc[key] = (acc[key] ?: 0L) + s.amount
        counts[key] = (counts[key] ?: 0) + s.count
    }
    return acc.filter { it.value > 0 }
        .map { (id, v) ->
            val n = counts[id] ?: 0
            when (id) {
                parent -> Slice(id, NO_SUBCATEGORY, v, false, n)
                NO_CATEGORY_ID -> Slice(id, NO_CATEGORY, v, false, n)
                else -> Slice(id, byId[id]?.name ?: "?", v, id in withChildren, n)
            }
        }
        .sortedByDescending { it.amount }
}

/** Сумма операции в аналитике, как в `CashDao.reportSums`: в валюте счёта, без пересчёта. */
fun reportAmount(op: Operation): Long = op.expenseAmount ?: op.incomeAmount!!

/**
 * Операции строки аналитики [sliceId] — те же, что в её сумме и числе из [slices]: расходы или доходы ([kind])
 * на счетах в валюте [code] (по [currencyOf]), без переводов. [parent] null — верхняя статья с подстатьями
 * или [NO_CATEGORY_ID]; иначе подстатья [parent] со своими, а [sliceId] == [parent] — только операции
 * на самой [parent] («Без подстатьи»).
 */
fun sliceOperations(
    ops: List<Operation>,
    categories: List<Category>,
    currencyOf: Map<Long, String>,
    kind: CategoryKind,
    code: String,
    sliceId: Long,
    parent: Long?,
): List<Operation> {
    val byId = categories.associateBy { it.id }
    return ops.filter { op ->
        if (op.type == OperationType.TRANSFER || (op.expenseAccountId != null) != (kind == CategoryKind.EXPENSE)) return@filter false
        if (currencyOf[op.expenseAccountId ?: op.incomeAccountId] != code) return@filter false
        val cat = op.categoryId
        (if (parent == null) topKey(byId, cat) else cat?.let { childUnder(byId, it, parent) }) == sliceId
    }
}

/** Предок статьи [id] — прямой потомок [parent]; сама [parent] — [parent]; не под ней — null. */
fun childUnder(byId: Map<Long, Category>, id: Long, parent: Long): Long? {
    var c = byId[id] ?: return null
    repeat(byId.size + 1) {
        if (c.id == parent) return parent
        if (c.parentId == parent) return c.id
        c = byId[c.parentId ?: return null] ?: return null
    }
    return null // цикл в parentId
}

/** Не больше [max] долей: крупнейшие [max]−1 и «Другое» из остальных. */
fun fold(slices: List<Slice>, max: Int = 6): List<Slice> =
    if (slices.size <= max) {
        slices
    } else {
        val rest = slices.drop(max - 1)
        slices.take(max - 1) + Slice(null, OTHER, rest.sumOf { it.amount }, false, rest.sumOf { it.count })
    }

/** «1 операция», «3 операции», «5 операций». */
fun operationsCount(n: Int): String {
    val word = when {
        n % 100 in 11..14 -> "операций"
        n % 10 == 1 -> "операция"
        n % 10 in 2..4 -> "операции"
        else -> "операций"
    }
    return "$n $word"
}

/** Процент [amount] от [total], округление половины вверх, без Float. */
fun percent(amount: Long, total: Long): Int =
    if (total <= 0) 0 else BigDecimal(amount).multiply(BigDecimal(100)).divide(BigDecimal(total), 0, RoundingMode.HALF_UP).toInt()

/** 12 месяцев до [end] включительно: расходы и доходы в валюте [code]; пустой месяц — нули. */
fun monthly(rows: List<DaySum>, end: YearMonth, code: String): List<Bar<YearMonth>> =
    bars(rows, code, (11 downTo 0).map { end.minusMonths(it.toLong()) }) { YearMonth.from(it) }

/** По годам от первого года с операциями в [code] до [now] включительно; операций нет — пусто. */
fun yearly(rows: List<DaySum>, code: String, now: Int): List<Bar<Int>> {
    val years = rows.filter { it.currencyCode == code }.map { LocalDate.ofEpochDay(it.date).year }
    if (years.isEmpty()) return emptyList()
    return bars(rows, code, (years.min()..maxOf(now, years.max())).toList()) { it.year }
}

/** Суммы расходов и доходов в [code] по ключам [keys] (ключ дня — [keyOf]); пустой ключ — нули. */
private fun <K> bars(rows: List<DaySum>, code: String, keys: List<K>, keyOf: (LocalDate) -> K): List<Bar<K>> {
    val expense = HashMap<K, Long>()
    val income = HashMap<K, Long>()
    for (r in rows) {
        if (r.currencyCode != code) continue
        val k = keyOf(LocalDate.ofEpochDay(r.date))
        val target = if (r.expense) expense else income
        target[k] = (target[k] ?: 0L) + r.amount
    }
    return keys.map { Bar(it, expense[it] ?: 0L, income[it] ?: 0L) }
}
