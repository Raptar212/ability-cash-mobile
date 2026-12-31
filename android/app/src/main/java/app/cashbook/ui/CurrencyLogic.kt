package app.cashbook.ui

import app.cashbook.data.Currency
import app.cashbook.data.Money
import app.cashbook.data.PairRate
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Валюта из встроенного списка: код ISO-4217, название, знак на кружке, знаков после запятой. */
data class IsoCurrency(val code: String, val name: String, val symbol: String, val precision: Int = 2)

/** Популярные валюты: заводятся в базе, когда их выбирают (счёт, «Настройка приложения» → «Валюты»). */
val ISO_CURRENCIES = listOf(
    IsoCurrency("UAH", "Гривна", "₴"),
    IsoCurrency("USD", "Доллар США", "$"),
    IsoCurrency("EUR", "Евро", "€"),
    IsoCurrency("PLN", "Польский злотый", "zł"),
    IsoCurrency("GBP", "Фунт стерлингов", "£"),
    IsoCurrency("CHF", "Швейцарский франк", "Fr"),
    IsoCurrency("CZK", "Чешская крона", "Kč"),
    IsoCurrency("HUF", "Венгерский форинт", "Ft"),
    IsoCurrency("RON", "Румынский лей", "lei"),
    IsoCurrency("MDL", "Молдавский лей", "L"),
    IsoCurrency("GEL", "Грузинский лари", "₾"),
    IsoCurrency("TRY", "Турецкая лира", "₺"),
    IsoCurrency("KZT", "Казахстанский тенге", "₸"),
    IsoCurrency("ILS", "Израильский шекель", "₪"),
    IsoCurrency("SEK", "Шведская крона", "SEK"),
    IsoCurrency("NOK", "Норвежская крона", "NOK"),
    IsoCurrency("DKK", "Датская крона", "DKK"),
    IsoCurrency("CAD", "Канадский доллар", "C$"),
    IsoCurrency("AUD", "Австралийский доллар", "A$"),
    IsoCurrency("JPY", "Японская иена", "¥", precision = 0),
    IsoCurrency("CNY", "Китайский юань", "元"),
    IsoCurrency("AED", "Дирхам ОАЭ", "AED"),
)

private val SYMBOLS = ISO_CURRENCIES.associate { it.code to it.symbol }

/** Знак валюты на кружке и в суммах (₴, $, €…); нет в списке — код. */
fun symbol(code: String) = SYMBOLS[code] ?: code

/** Главная валюта: отмеченная, иначе первая по id. */
fun List<Currency>.main(): Currency? = firstOrNull { it.main } ?: minByOrNull { it.id }

/** Валюты в порядке пользователя (равные позиции — по id). */
fun List<Currency>.inOrder(): List<Currency> = sortedWith(compareBy({ it.position }, { it.id }))

/** Сколько [to] за 1 [from] по заданному курсу пары (прямому или обратному); null — пара без курса. */
private fun direct(rates: List<PairRate>, from: String, to: String): BigDecimal? {
    rates.find { it.fromCode == from && it.toCode == to && it.value > 0 }?.let { return BigDecimal.valueOf(it.value, 4) }
    rates.find { it.fromCode == to && it.toCode == from && it.value > 0 }?.let {
        return BigDecimal.ONE.divide(BigDecimal.valueOf(it.value, 4), MathContext.DECIMAL64)
    }
    return null
}

/** Сколько [to] за 1 [from]: курс пары, иначе через главную [main]; null — курса нет. */
fun pairRatio(rates: List<PairRate>, main: String, from: String, to: String): BigDecimal? {
    if (from == to) return BigDecimal.ONE
    direct(rates, from, to)?.let { return it }
    val f = if (from == main) BigDecimal.ONE else direct(rates, from, main) ?: return null
    val t = if (to == main) BigDecimal.ONE else direct(rates, to, main) ?: return null
    return f.divide(t, MathContext.DECIMAL64)
}

/** Курс [from] → [to] для обмена и конвертера (см. [pairRatio]); null — нет курса или он вне Long. */
fun pairRate(rates: List<PairRate>, main: String, from: String, to: String): Rate? =
    pairRatio(rates, main, from, to)?.let(::rateOfRatio)

/** «1 из = [r] в» → [Rate] со значением ≥ 1, 4 знака после запятой. */
fun rateOfRatio(r: BigDecimal): Rate? = try {
    if (r.signum() <= 0) {
        null
    } else if (r >= BigDecimal.ONE) {
        Rate(perFrom = true, value = r.movePointRight(4).setScale(0, RoundingMode.HALF_UP).longValueExact())
    } else {
        Rate(perFrom = false, value = BigDecimal.ONE.divide(r, MathContext.DECIMAL64).movePointRight(4).setScale(0, RoundingMode.HALF_UP).longValueExact())
    }
} catch (e: ArithmeticException) {
    null
}

/** «1 $ = 41,5 ₴»; курс посчитан через главную [main] или округлён до нуля — «≈»; null — курса нет. */
fun ratioLine(rates: List<PairRate>, main: String, from: String, to: String): String? {
    val r = pairRatio(rates, main, from, to) ?: return null
    val text = ratioText(r)
    val exact = direct(rates, from, to) != null && !text.startsWith("≈")
    return "1 ${symbol(from)} ${if (exact) "=" else "≈"} ${text.removePrefix("≈")} ${symbol(to)}"
}

/** «0,0241» — [r] с 4 знаками после запятой, без хвостовых нулей; меньше 0,0001 — «≈0». */
fun ratioText(r: BigDecimal): String {
    val v = r.setScale(4, RoundingMode.HALF_UP)
    if (v.signum() == 0) return "≈0"
    return runCatching { toExpr(v.movePointRight(4).longValueExact()) }.getOrDefault("—")
}

/**
 * Поле курса пары: «1 [from] = [text] [to]». Направление — то, в каком курс записан, иначе то, где
 * число ≥ 1 (41,5 ₴ за $, а не 0,0241 $ за ₴), иначе по порядку. [text] — заданный курс или пусто.
 */
data class RateField(val from: Currency, val to: Currency, val text: String)

fun rateField(a: Currency, b: Currency, rates: List<PairRate>, main: String): RateField {
    rates.find { it.fromCode == a.code && it.toCode == b.code }?.let { return RateField(a, b, toExpr(it.value)) }
    rates.find { it.fromCode == b.code && it.toCode == a.code }?.let { return RateField(b, a, toExpr(it.value)) }
    val r = pairRatio(rates, main, a.code, b.code)
    return if (r != null && r < BigDecimal.ONE) RateField(b, a, "") else RateField(a, b, "")
}

/** Ввод поля курса: пусто — курса нет (0), иначе число > 0 не больше 4 знаков; null — ошибка. */
fun parseRate(text: String): Long? = text.trim().let { t ->
    if (t.isEmpty()) 0L else runCatching { Money.parse(t) }.getOrNull()?.takeIf { it > 0 }
}
