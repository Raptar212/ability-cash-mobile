package app.cashbook.ui

import app.cashbook.data.Money
import app.cashbook.widget.WidgetSettings
import app.cashbook.widget.widgetContent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class KopecksTest {
    private fun m(s: String) = Money.parse(s)

    @After
    fun reset() {
        Kopecks.hidden = false
    }

    @Test
    fun shownByDefault() {
        assertEquals("1 844,18", fmt(m("1844.18"), 2))
    }

    @Test
    fun hiddenRoundsHalfAwayFromZero() {
        Kopecks.hidden = true
        assertEquals("1 844", fmt(m("1844.18"), 2))
        assertEquals("1 845", fmt(m("1844.5"), 2))
        assertEquals("−1 845", fmt(m("-1844.5"), 2))
        assertEquals("0", fmt(m("-0.18"), 2))
    }

    @Test
    fun exactKeepsKopecksForInput() {
        Kopecks.hidden = true
        assertEquals("18,50", fmt(m("18.5"), 2, exact = true))
    }

    @Test
    fun widgetFollowsSetting() {
        Kopecks.hidden = true
        // Настоящий виджет берёт сохранённое значение, а не черновик настроек из Kopecks.hidden.
        val saved = widgetContent(WidgetSettings(showExpenses = true), emptyList(), mapOf("UAH" to m("0.18")), mapOf("UAH" to 2), hideKopecks = false)
        assertEquals("Расходы за месяц: 0,18 ₴", saved.expenses)
        val c = widgetContent(WidgetSettings(showExpenses = true), emptyList(), mapOf("UAH" to m("0.18")), mapOf("UAH" to 2))
        assertEquals("Расходы за месяц: 0 ₴", c.expenses)
    }
}
