package app.cashbook.ui

import app.cashbook.data.Category
import app.cashbook.data.CategoryKind
import app.cashbook.data.CategoryLimit
import app.cashbook.data.Currency
import app.cashbook.data.Money
import app.cashbook.data.ReportSum
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LimitLogicTest {
    private fun m(s: String) = Money.parse(s)
    private fun use(spent: String, limit: String = "5000") = LimitUse(m(spent), m(limit), "UAH", 2)

    private val currencies = listOf(Currency(1, "UAH", "Гривна"), Currency(2, "USD", "Доллар"))
    private val tree = listOf(
        Category(id = 1, name = "Работа", kind = CategoryKind.INCOME),
        Category(id = 13, name = "Еда", kind = CategoryKind.EXPENSE),
        Category(id = 14, name = "Кафе", parentId = 13, kind = CategoryKind.EXPENSE),
        Category(id = 15, name = "Кофе", parentId = 14, kind = CategoryKind.EXPENSE),
        Category(id = 27, name = "Подарки", kind = CategoryKind.EXPENSE),
    )

    @Test fun levelChangesAt80And100Percent() {
        assertEquals(LimitLevel.OK, use("0").level)
        assertEquals(LimitLevel.OK, use("3999.99").level)
        assertEquals(LimitLevel.NEAR, use("4000").level)
        assertEquals(LimitLevel.NEAR, use("4999.99").level)
        assertEquals(LimitLevel.FULL, use("5000").level)
        assertEquals(LimitLevel.FULL, use("5400").level)
    }

    @Test fun ringFillsUpToFullCircle() {
        assertEquals(0f, use("0").fraction)
        assertEquals(0.5f, use("2500").fraction)
        assertEquals(1f, use("99999999").fraction)
    }

    /** Подстатьи входят, другая валюта, доход и чужие статьи — нет; лимит не у верхней статьи расхода не учитывается. */
    @Test fun spentIncludesSubcategoriesInLimitCurrencyOnly() {
        val sums = listOf(
            ReportSum(13, true, "UAH", m("100"), 1),
            ReportSum(14, true, "UAH", m("20"), 1),
            ReportSum(15, true, "UAH", m("3"), 1),
            ReportSum(15, true, "USD", m("7"), 1),
            ReportSum(13, false, "UAH", m("50"), 1),
            ReportSum(27, true, "UAH", m("900"), 1),
            ReportSum(null, true, "UAH", m("800"), 1),
        )
        val limits = listOf(CategoryLimit(13, 1, m("500")), CategoryLimit(14, 1, m("10")), CategoryLimit(1, 1, m("10")), CategoryLimit(99, 1, m("10")))
        assertEquals(mapOf(13L to LimitUse(m("123"), m("500"), "UAH", 2)), limitUses(tree, sums, limits, currencies))
        assertEquals(mapOf(27L to LimitUse(0, m("5"), "USD", 2)), limitUses(tree, sums, listOf(CategoryLimit(27, 2, m("5"))), currencies))
    }

    @Test fun amountsUnderCircle() {
        val p = mapOf("UAH" to 2, "USD" to 2)
        assertEquals("3 200 ₴\nиз 5 000", limitAmounts(mapOf("UAH" to m("3200")), use("3200"), p))
        assertEquals("3 200 ₴\nиз 5 000\n5 $", limitAmounts(mapOf("USD" to m("5"), "UAH" to m("3200")), use("3200"), p))
        assertEquals("из 5 000 ₴", limitAmounts(null, use("0"), p))
        assertEquals("из 5 000 ₴\n5 $", limitAmounts(mapOf("USD" to m("5")), use("0"), p))
    }

    @Test fun statusTellsLeftOrExceeded() {
        assertEquals("Лимит: 3 200 из 5 000 ₴ · осталось 1 800 ₴", limitStatus(use("3200").copy(precision = 0)))
        assertEquals("Лимит: 5 000 из 5 000 ₴ · исчерпан", limitStatus(use("5000").copy(precision = 0)))
        assertEquals("Лимит: 5 400 из 5 000 ₴ · превышен на 400 ₴", limitStatus(use("5400").copy(precision = 0)))
    }

    @Test fun fieldChecksAndConverts() {
        assertNull(limitError("", 2))
        assertNull(limitError("5 000,50", 2))
        assertEquals("Неверная сумма", limitError("много", 2))
        assertEquals("Лимит должен быть больше нуля", limitError("0", 2))
        assertEquals("Лимит должен быть больше нуля", limitError("-5", 2))
        assertEquals("Не больше 2 знаков после запятой", limitError("1,234", 2))
        assertNull(limitOf(13, 1, " "))
        assertEquals(CategoryLimit(13, 1, m("5000.5")), limitOf(13, 1, "5 000,50"))
        assertEquals(m("5000"), Money.parse(limitInput(m("5000"), 2)))
        assertEquals(m("5000.5"), Money.parse(limitInput(m("5000.5"), 2)))
        assertEquals("", limitInput(Long.MAX_VALUE, 2))
    }
}
