package app.cashbook.ui

import app.cashbook.data.Category
import app.cashbook.data.CategoryKind
import app.cashbook.data.DaySum
import app.cashbook.data.Money
import app.cashbook.data.Operation
import app.cashbook.data.ReportSum
import app.cashbook.data.OperationType
import app.cashbook.data.type
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class ChartLogicTest {
    private fun m(s: String) = Money.parse(s)

    private val tree = listOf(
        Category(id = 1, name = "Работа", kind = CategoryKind.INCOME),
        Category(id = 13, name = "Продукты", kind = CategoryKind.EXPENSE),
        Category(id = 14, name = "Хлебобулочные", parentId = 13, kind = CategoryKind.EXPENSE),
        Category(id = 15, name = "Хлеб", parentId = 14, kind = CategoryKind.EXPENSE),
        Category(id = 19, name = "Молочка", parentId = 13, kind = CategoryKind.EXPENSE),
        Category(id = 27, name = "Подарки", kind = CategoryKind.EXPENSE),
    )
    private fun r(cat: Long?, code: String, sum: String, count: Int = 0, expense: Boolean = true) =
        ReportSum(cat, expense, code, m(sum), count)
    private val sums = listOf(
        r(13, "UAH", "10"),  // на самой статье
        r(15, "UAH", "5"),   // внук → Хлебобулочные
        r(14, "UAH", "1"),
        r(19, "UAH", "20"),
        r(19, "USD", "2"),   // другая валюта
        r(27, "UAH", "7"),
        r(1, "UAH", "500", expense = false),  // доход
    )

    @Test fun topLevelSlicesByKindAndCurrencySortedDesc() {
        val s = slices(tree, sums, CategoryKind.EXPENSE, "UAH", null)
        assertEquals(listOf(Slice(13, "Продукты", m("36"), true), Slice(27, "Подарки", m("7"), false)), s)
        assertEquals(listOf(Slice(13, "Продукты", m("2"), true)), slices(tree, sums, CategoryKind.EXPENSE, "USD", null))
        assertEquals(listOf(Slice(1, "Работа", m("500"), false)), slices(tree, sums, CategoryKind.INCOME, "UAH", null))
    }

    @Test fun drillDownRollsIntoDirectChildrenAndOwnAmount() {
        val s = slices(tree, sums, CategoryKind.EXPENSE, "UAH", 13)
        assertEquals(
            listOf(
                Slice(19, "Молочка", m("20"), false),
                Slice(13, NO_SUBCATEGORY, m("10"), false),
                Slice(14, "Хлебобулочные", m("6"), true),
            ),
            s,
        )
        // Подарки — не под Продуктами.
        assertEquals(emptyList<Slice>(), slices(tree, listOf(r(27, "UAH", "7")), CategoryKind.EXPENSE, "UAH", 13))
    }

    @Test fun noCategoryAndDeletedCategoryGoToOwnRowOnlyAtTopLevel() {
        val s = listOf(r(null, "USD", "3", 1), r(99, "USD", "4", 2), r(1, "USD", "50", 1, expense = false)) // 99 — удалена
        assertEquals(listOf(Slice(NO_CATEGORY_ID, NO_CATEGORY, m("7"), false, 3)), slices(tree, s, CategoryKind.EXPENSE, "USD", null))
        assertEquals(listOf(Slice(1, "Работа", m("50"), false, 1)), slices(tree, s, CategoryKind.INCOME, "USD", null))
        assertEquals(emptyList<Slice>(), slices(tree, s, CategoryKind.EXPENSE, "USD", 13))
    }

    @Test fun foldKeepsFiveAndOther() {
        val many = (1..8).map { Slice(it.toLong(), "c$it", (10 - it).toLong(), false) } // 9, 8 … 2
        val f = fold(many)
        assertEquals(6, f.size)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), f.take(5).map { it.id })
        assertEquals(Slice(null, OTHER, 4L + 3L + 2L, false), f.last())
        assertEquals(many.take(6), fold(many.take(6))) // 6 долей — без «Другого»
    }

    @Test fun countsRollUpToSliceAndOther() {
        val sums = listOf(
            r(13, "UAH", "10", 2),
            r(15, "UAH", "5", 3), // внук → Продукты
            r(27, "UAH", "7", 1),
        )
        val s = slices(tree, sums, CategoryKind.EXPENSE, "UAH", null)
        assertEquals(listOf(5, 1), s.map { it.count })
        val many = (1..8).map { Slice(it.toLong(), "c$it", (10 - it).toLong(), false, it) }
        assertEquals(6 + 7 + 8, fold(many).last().count)
    }

    @Test fun operationsCountRussianPlural() {
        assertEquals(
            listOf("1 операция", "3 операции", "5 операций", "11 операций", "21 операция", "112 операций", "0 операций"),
            listOf(1, 3, 5, 11, 21, 112, 0).map(::operationsCount),
        )
    }

    @Test fun percentRoundsHalfUpWithoutOverflow() {
        assertEquals(33, percent(1, 3))
        assertEquals(67, percent(2, 3))
        assertEquals(50, percent(1, 2))
        assertEquals(0, percent(5, 0))
        assertEquals(100, percent(Long.MAX_VALUE / 2, Long.MAX_VALUE / 2))
    }

    @Test fun monthlyTwelveMonthsPerCurrencyWithEmptyMonths() {
        fun d(s: String) = LocalDate.parse(s).toEpochDay()
        val rows = listOf(
            DaySum(d("2026-11-03"), true, "UAH", m("10")),
            DaySum(d("2026-11-20"), true, "UAH", m("5")),
            DaySum(d("2026-11-20"), false, "UAH", m("100")),
            DaySum(d("2026-11-21"), true, "USD", m("9")),
            DaySum(d("2025-12-31"), true, "UAH", m("1")),
            DaySum(d("2025-11-30"), true, "UAH", m("999")), // за окном 12 месяцев
        )
        val bars = monthly(rows, YearMonth.of(2026, 11), "UAH")
        assertEquals(12, bars.size)
        assertEquals(Bar(YearMonth.of(2025, 12), m("1"), 0), bars.first())
        assertEquals(Bar(YearMonth.of(2026, 11), m("15"), m("100")), bars.last())
        assertEquals(Bar(YearMonth.of(2026, 5), 0L, 0L), bars[5])
    }

    @Test fun yearlyFromFirstYearToNowPerCurrencyWithEmptyYears() {
        fun d(s: String) = LocalDate.parse(s).toEpochDay()
        val rows = listOf(
            DaySum(d("2023-03-01"), true, "UAH", m("10")),
            DaySum(d("2023-12-31"), false, "UAH", m("50")),
            DaySum(d("2025-01-01"), true, "UAH", m("7")),
            DaySum(d("2020-06-01"), true, "USD", m("9")), // другая валюта не раздвигает годы
        )
        assertEquals(
            listOf(Bar(2023, m("10"), m("50")), Bar(2024, 0L, 0L), Bar(2025, m("7"), 0L), Bar(2026, 0L, 0L)),
            yearly(rows, "UAH", now = 2026),
        )
        assertEquals(emptyList<Bar<Int>>(), yearly(rows, "EUR", now = 2026))
    }

    // Счёт 1 — гривны, счёт 2 — доллары; базовая — UAH.
    private val currencyOf = mapOf(1L to "UAH", 2L to "USD")
    private fun spend(id: Long, cat: Long?, sum: String, account: Long = 1, base: String? = null) =
        Operation(id = id, date = 0, expenseAccountId = account, expenseAmount = m(sum), categoryId = cat, baseAmount = base?.let(::m))
    private val ops = listOf(
        spend(1, 13, "10"),
        spend(2, 15, "5"),
        spend(3, 14, "1"),
        spend(4, 19, "20"),
        spend(5, 19, "2", account = 2),                // USD без пересчёта — в доллары
        spend(6, 19, "3", account = 2, base = "120"), // USD с пересчётом — всё равно в доллары
        spend(7, 27, "7"),
        spend(8, null, "9"),                            // без статьи
        Operation(id = 9, date = 0, incomeAccountId = 1, incomeAmount = m("500"), categoryId = 1),
        Operation(id = 10, date = 0, expenseAccountId = 1, expenseAmount = m("4"), incomeAccountId = 2, incomeAmount = m("1"), categoryId = 13),
    )

    /** То же, что `CashDao.reportSums`, по списку операций: строка аналитики и её окно должны совпасть. */
    private fun sumsOf(list: List<Operation>) = list
        .filter { it.type != OperationType.TRANSFER }
        .groupBy { Triple(it.categoryId, it.expenseAccountId != null, currencyOf[it.expenseAccountId ?: it.incomeAccountId]!!) }
        .map { (k, v) -> ReportSum(k.first, k.second, k.third, v.sumOf(::reportAmount), v.size) }

    private fun ids(sliceId: Long, parent: Long?, code: String = "UAH", kind: CategoryKind = CategoryKind.EXPENSE) =
        sliceOperations(ops, tree, currencyOf, kind, code, sliceId, parent).map { it.id }

    @Test fun sliceOperationsPickTheSameOperationsAsTheSlice() {
        assertEquals(listOf(1L, 2, 3, 4), ids(13, null))           // статья с подстатьями
        assertEquals(listOf(5L, 6), ids(13, null, code = "USD"))   // пересчитанная — тоже в валюте счёта
        assertEquals(listOf(8L), ids(NO_CATEGORY_ID, null))
        assertEquals(listOf(7L), ids(27, null))
        assertEquals(listOf(9L), ids(1, null, kind = CategoryKind.INCOME))
        assertEquals(listOf(2L, 3), ids(14, 13))                    // подстатья с внуком
        assertEquals(listOf(1L), ids(13, 13))                       // «Без подстатьи» — только на самой статье
        assertEquals(emptyList<Long>(), ids(27, null, kind = CategoryKind.INCOME))

        // Сумма и число в окне — как в строке аналитики, на обоих уровнях.
        val sums = sumsOf(ops)
        for (parent in listOf(null, 13L)) {
            for (s in slices(tree, sums, CategoryKind.EXPENSE, "UAH", parent)) {
                val picked = sliceOperations(ops, tree, currencyOf, CategoryKind.EXPENSE, "UAH", s.id!!, parent)
                assertEquals(s.name, s.amount, picked.sumOf(::reportAmount))
                assertEquals(s.name, s.count, picked.size)
            }
        }
    }
}
