package app.cashbook.ui

import app.cashbook.data.Category
import app.cashbook.data.CategoryKind
import app.cashbook.data.CategoryLimit
import app.cashbook.data.Currency
import app.cashbook.data.Money
import app.cashbook.data.ReportSum

/** Насколько выбран лимит: до 80%, от 80%, от 100%. */
enum class LimitLevel { OK, NEAR, FULL }

/** Лимит статьи и расход за месяц в валюте лимита; траты в других валютах сюда не входят. */
data class LimitUse(val spent: Long, val limit: Long, val code: String, val precision: Int) {
    val level
        get() = when {
            spent >= limit -> LimitLevel.FULL
            spent >= limit - limit / 5 -> LimitLevel.NEAR
            else -> LimitLevel.OK
        }

    /** Заполнение ободка 0..1 — только для рисования. */
    val fraction get() = (spent.toDouble() / limit).coerceIn(0.0, 1.0).toFloat()
}

/** Лимиты верхних статей расхода по их id: в «потрачено» входят подстатьи; [sums] — за месяц. */
fun limitUses(
    categories: List<Category>,
    sums: List<ReportSum>,
    limits: List<CategoryLimit>,
    currencies: List<Currency>,
): Map<Long, LimitUse> {
    val tops = categories.filter { it.parentId == null && it.kind == CategoryKind.EXPENSE }.map { it.id }.toSet()
    val byId = currencies.associateBy { it.id }
    val spent = rollUp(categories, sums.filter { it.expense })
    return limits.filter { it.categoryId in tops && it.amount > 0 }.mapNotNull { l ->
        val c = byId[l.currencyId] ?: return@mapNotNull null
        l.categoryId to LimitUse(spent[l.categoryId]?.get(c.code) ?: 0L, l.amount, c.code, c.precision)
    }.toMap()
}

/** «3 200 из 5 000 ₴» — для «Аналитики» и списка лимитов. */
fun limitLine(u: LimitUse) = "${fmt(u.spent, u.precision)} из ${fmt(u.limit, u.precision)} ${symbol(u.code)}"

/** «Лимит: 1 302 из 1 000 ₴ · превышен на 302 ₴» — внутри статьи в «Аналитике» и в окне её операций. */
fun limitStatus(u: LimitUse): String {
    val left = u.limit - u.spent
    val rest = "${fmt(kotlin.math.abs(left), u.precision)} ${symbol(u.code)}"
    return "Лимит: ${limitLine(u)} · " + when {
        left < 0 -> "превышен на $rest"
        left == 0L -> "исчерпан"
        else -> "осталось $rest"
    }
}

/** Начало строки с лимитом под кружком: по нему она рисуется мельче. */
const val LIMIT_PREFIX = "из "

/**
 * Суммы под кружком статьи с лимитом, по строке: «3 200 ₴», «из 5 000», затем другие валюты.
 * В валюте лимита трат нет — «из 5 000 ₴» со знаком: рядом может стоять сумма в другой валюте.
 */
fun limitAmounts(sums: Map<String, Long>?, u: LimitUse, precisions: Map<String, Int>): String {
    val own = sums?.get(u.code)
    val limit = LIMIT_PREFIX + fmt(u.limit, 0)
    return buildList {
        if (own != null) {
            add(multi(mapOf(u.code to own), precisions, compact = true))
            add(limit)
        } else {
            add("$limit ${symbol(u.code)}")
        }
        val rest = sums.orEmpty() - u.code
        if (rest.isNotEmpty()) add(multi(rest, precisions, compact = true, sep = "\n"))
    }.joinToString("\n")
}

/** Ошибка поля лимита; пустое поле — «без лимита», не ошибка. */
fun limitError(text: String, precision: Int): String? {
    if (text.isBlank()) return null
    val amount = runCatching { Money.parse(text) }.getOrNull() ?: return "Неверная сумма"
    return when {
        amount <= 0 -> "Лимит должен быть больше нуля"
        amount % Money.pow10(4 - precision) != 0L -> "Не больше $precision знаков после запятой"
        else -> null
    }
}

/** Лимит из проверенного [limitError] поля; пустое — null (без лимита). */
fun limitOf(categoryId: Long, currencyId: Long, text: String): CategoryLimit? =
    if (text.isBlank()) null else CategoryLimit(categoryId, currencyId, Money.parse(text))

/** Лимит текстом для поля ввода: целый — без «,00»; вне диапазона `Money.format` (испорченная копия) — пусто. */
fun limitInput(amount: Long, precision: Int): String =
    runCatching { Money.format(amount, if (amount % Money.SCALE == 0L) 0 else precision) }.getOrDefault("")
