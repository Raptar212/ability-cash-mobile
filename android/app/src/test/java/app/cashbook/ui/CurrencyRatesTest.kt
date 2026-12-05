package app.cashbook.ui

import app.cashbook.data.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CurrencyRatesTest {
    private val rates = mapOf("USD" to Money.parse("41.5"), "EUR" to Money.parse("45"))

    /** Курс к базовой и обратно, между двумя небазовыми — через базовую; без курса — null. */
    @Test fun presetRateBetweenPairs() {
        assertEquals(Rate(perFrom = true, value = Money.parse("41.5")), presetRate(rates, "UAH", "USD", "UAH"))
        assertEquals(Rate(perFrom = false, value = Money.parse("41.5")), presetRate(rates, "UAH", "UAH", "USD"))
        // 1 € = 45/41,5 $ ≈ 1,0843 $
        assertEquals(Rate(perFrom = true, value = Money.parse("1.0843")), presetRate(rates, "UAH", "EUR", "USD"))
        assertNull(presetRate(rates, "UAH", "PLN", "UAH"))
        assertNull(presetRate(emptyMap(), "UAH", "USD", "UAH"))
        // Одна валюта с обеих сторон — 1 к 1 и без заданного курса.
        assertEquals(Rate(perFrom = true, value = Money.parse("1")), presetRate(emptyMap(), "UAH", "PLN", "PLN"))
    }

    /** Заданный курс пересчитывает сумму как курс из прошлой операции. */
    @Test fun presetRateConverts() {
        val r = presetRate(rates, "UAH", "UAH", "USD")!!
        assertEquals(Money.parse("100"), convert(Money.parse("4150"), r, 2))
        // Переполнение — null (в конвертере это «слишком большая сумма», а не «нет курса»).
        assertNull(convert(Money.parse("99999999999999"), presetRate(rates, "UAH", "USD", "UAH")!!, 2))
    }

    /** Валюты в порядке пользователя; новые — в конце, в прежнем порядке. */
    @Test fun sortsByUserOrder() {
        assertEquals(listOf("USD", "UAH", "EUR"), CurrencyPrefs.sort(listOf("UAH", "USD", "EUR"), listOf("USD", "UAH")))
        assertEquals(listOf("UAH", "USD"), CurrencyPrefs.sort(listOf("UAH", "USD"), emptyList()))
    }
}
