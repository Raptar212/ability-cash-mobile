package app.cashbook.ui

import app.cashbook.data.Currency
import app.cashbook.data.Money
import app.cashbook.data.PairRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CurrencyRatesTest {
    private val rates = listOf(PairRate("USD", "UAH", Money.parse("41.5")), PairRate("EUR", "UAH", Money.parse("45")))

    /** Курс пары в обе стороны; без своего курса — через главную; без курса — null. */
    @Test fun pairRateViaMain() {
        assertEquals(Rate(perFrom = true, value = Money.parse("41.5")), pairRate(rates, "UAH", "USD", "UAH"))
        assertEquals(Rate(perFrom = false, value = Money.parse("41.5")), pairRate(rates, "UAH", "UAH", "USD"))
        // 1 € = 45/41,5 $ ≈ 1,0843 $
        assertEquals(Rate(perFrom = true, value = Money.parse("1.0843")), pairRate(rates, "UAH", "EUR", "USD"))
        assertNull(pairRate(rates, "UAH", "PLN", "UAH"))
        assertNull(pairRate(emptyList(), "UAH", "USD", "UAH"))
        // Одна валюта с обеих сторон — 1 к 1 и без заданного курса.
        assertEquals(Rate(perFrom = true, value = Money.parse("1")), pairRate(emptyList(), "UAH", "PLN", "PLN"))
    }

    /** Свой курс пары (обменник) главнее пути через главную, в обе стороны. */
    @Test fun ownPairRateWins() {
        val own = rates + PairRate("EUR", "USD", Money.parse("1.1"))
        assertEquals(Rate(perFrom = true, value = Money.parse("1.1")), pairRate(own, "UAH", "EUR", "USD"))
        assertEquals(Rate(perFrom = false, value = Money.parse("1.1")), pairRate(own, "UAH", "USD", "EUR"))
        // Главная — USD: ₴ к $ — обратный курс «1 $ = 41,5 ₴».
        assertEquals("0,0241", ratioText(pairRatio(rates, "USD", "UAH", "USD")!!))
        // € к ₴ при главной $ — прямой курс пары.
        assertEquals("45", ratioText(pairRatio(rates, "USD", "EUR", "UAH")!!))
    }

    /** Заданный курс пересчитывает сумму как курс из прошлой операции. */
    @Test fun pairRateConverts() {
        val r = pairRate(rates, "UAH", "UAH", "USD")!!
        assertEquals(Money.parse("100"), convert(Money.parse("4150"), r, 2))
        // Переполнение — null (в конвертере это «слишком большая сумма», а не «нет курса»).
        assertNull(convert(Money.parse("99999999999999"), pairRate(rates, "UAH", "USD", "UAH")!!, 2))
    }

    /** Поле пары — в направлении записанного курса, иначе где число ≥ 1, иначе по порядку. */
    @Test fun rateFieldDirection() {
        val uah = Currency(1, "UAH", "Гривна")
        val usd = Currency(2, "USD", "Доллар")
        val eur = Currency(3, "EUR", "Евро")
        assertEquals(RateField(usd, uah, "41,5"), rateField(uah, usd, rates, "UAH"))
        assertEquals(RateField(eur, usd, ""), rateField(usd, eur, rates, "UAH")) // 1 € ≈ 1,08 $
        assertEquals(RateField(usd, eur, ""), rateField(usd, eur, emptyList(), "UAH"))
    }

    /** Заданный курс — «=», посчитанный через главную — «≈», нет — null («не задано»). */
    @Test fun ratioLines() {
        assertEquals("1 $ = 41,5 ₴", ratioLine(rates, "UAH", "USD", "UAH"))
        assertEquals("1 ₴ = 0,0241 $", ratioLine(rates, "UAH", "UAH", "USD"))
        assertEquals("1 € ≈ 1,0843 $", ratioLine(rates, "UAH", "EUR", "USD"))
        assertEquals("1 ₴ ≈ 0 $", ratioLine(listOf(PairRate("USD", "UAH", Money.parse("99999"))), "UAH", "UAH", "USD"))
        assertNull(ratioLine(rates, "UAH", "PLN", "UAH"))
    }

    @Test fun parsesRateInput() {
        assertEquals(0L, parseRate("  "))
        assertEquals(Money.parse("41.5"), parseRate("41,5"))
        assertNull(parseRate("0"))
        assertNull(parseRate("-1"))
        assertNull(parseRate("abc"))
    }

    /** Главная — отмеченная, иначе первая по id; порядок — по позиции, затем по id. */
    @Test fun mainAndOrder() {
        val list = listOf(Currency(2, "USD", "", position = 1), Currency(1, "UAH", "", position = 1), Currency(3, "EUR", "", position = 0))
        assertEquals("UAH", list.main()!!.code)
        assertEquals("EUR", list.map { it.copy(main = it.code == "EUR") }.main()!!.code)
        assertEquals(listOf("EUR", "UAH", "USD"), list.inOrder().map { it.code })
    }
}
