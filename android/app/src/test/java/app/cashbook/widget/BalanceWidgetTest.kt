package app.cashbook.widget

import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import app.cashbook.R
import app.cashbook.data.AccountBalance
import app.cashbook.data.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class BalanceWidgetTest {
    private fun acc(id: Long, code: String, balance: String, precision: Int = 2) =
        AccountBalance(id, "Счёт $id", code, precision, Money.parse(balance))

    private val wallet = AccountBalance(1, "Кошелёк", "UAH", 2, Money.parse("1000"))
    private val card = AccountBalance(2, "Карта", "UAH", 2, Money.parse("2300"))
    private val box = AccountBalance(3, "Коробка", "USD", 2, Money.parse("300"))
    private val all = listOf(wallet, card, box)
    private val precisions = mapOf("UAH" to 2, "USD" to 2, "JPY" to 0)

    private fun plain(s: String?) = s?.replace(' ', ' ')

    @Test fun sameCurrencyAccountsAreSummed() {
        val c = widgetContent(WidgetSettings(), all, emptyMap(), precisions)
        assertEquals(listOf("3 300,00 ₴", "300,00 $"), plain(c.totals)?.lines()) // 1000 + 2300, валюта на строку
        assertNull(c.expenses)
        assertNull(c.accounts)
        assertEquals(1L, c.addAccountId) // счёт не выбран — первый
    }

    @Test fun precisionAndNegativePerCurrency() {
        val c = widgetContent(WidgetSettings(), listOf(acc(1, "UAH", "1000,5"), acc(3, "UAH", "-200"), acc(4, "JPY", "15", 0)), emptyMap(), precisions)
        assertEquals(listOf("800,50 ₴", "15 ¥"), plain(c.totals)?.lines()) // знак — из списка ISO
    }

    @Test fun hiddenCurrenciesSelectedAccountsAndExpenses() {
        val s = WidgetSettings(
            hiddenCurrencies = setOf("USD"), showExpenses = true, showAccounts = true,
            accountIds = setOf(2, 3), addAccountId = 3,
        )
        val c = widgetContent(s, all, mapOf("UAH" to Money.parse("450"), "USD" to Money.parse("5")), precisions)
        assertEquals("3 300,00 ₴", plain(c.totals))
        assertEquals("Расходы за месяц: 450,00 ₴", plain(c.expenses))
        assertEquals("Карта: 2 300,00 ₴\nКоробка: 300,00 $", plain(c.accounts)) // счёт показывается и в скрытой валюте
        assertEquals(3L, c.addAccountId)
        val allHidden = widgetContent(WidgetSettings(hiddenCurrencies = setOf("UAH", "USD")), all, emptyMap(), precisions)
        assertEquals("—", allHidden.totals) // не ложный ноль
    }

    @Test fun sectionsOffAndEmptyData() {
        val off = widgetContent(WidgetSettings(showTotals = false, showAdd = false), all, emptyMap(), precisions)
        assertNull(off.totals)
        assertNull(off.addAccountId)
        val empty = widgetContent(WidgetSettings(showExpenses = true, showAccounts = true, addAccountId = 99), emptyList(), emptyMap(), precisions)
        assertEquals("0", empty.totals)
        assertEquals("Расходы за месяц: 0", empty.expenses)
        assertEquals("Счетов нет", empty.accounts)
        assertNull(empty.addAccountId) // счетов нет — кнопки нет
        assertFalse(empty.receipt)
    }

    /** «Чек» включается отдельно от «+», у каждой кнопки свой интент. */
    @Test fun receiptButton() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        fun widget(s: WidgetSettings) = BalanceWidget.views(ctx, widgetContent(s, all, emptyMap(), precisions), s.theme).apply(ctx, FrameLayout(ctx))
        for (theme in WidgetTheme.entries) {
            val off = widget(WidgetSettings(showReceipt = false, theme = theme))
            assertEquals(View.GONE, off.findViewById<View>(R.id.receipt).visibility)
            assertEquals(View.VISIBLE, off.findViewById<View>(R.id.add).visibility)
            val on = widget(WidgetSettings(showAdd = false, theme = theme))
            assertEquals(View.VISIBLE, on.findViewById<View>(R.id.receipt).visibility)
            assertEquals(View.GONE, on.findViewById<View>(R.id.add).visibility)
        }
        val both = widget(WidgetSettings())
        both.findViewById<View>(R.id.receipt).performClick()
        val receipt = shadowOf(ctx).nextStartedActivity
        assertTrue(receipt.getBooleanExtra(BalanceWidget.EXTRA_RECEIPT, false))
        assertFalse(receipt.hasExtra(BalanceWidget.EXTRA_ADD_ACCOUNT))
        both.findViewById<View>(R.id.add).performClick()
        val add = shadowOf(ctx).nextStartedActivity
        assertEquals(1L, add.getLongExtra(BalanceWidget.EXTRA_ADD_ACCOUNT, 0))
        assertFalse(add.hasExtra(BalanceWidget.EXTRA_RECEIPT))
        for (i in listOf(receipt, add)) assertEquals(0, i.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK) // незаписанное не стирается
    }

    @Test fun settingsRoundTrip() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(WidgetSettings(), WidgetSettings.load(ctx)) // по умолчанию
        val s = WidgetSettings(false, setOf("EUR"), true, true, setOf(5, 7), false, 7, WidgetTheme.DARK, showReceipt = false)
        WidgetSettings.save(ctx, s)
        assertEquals(s, WidgetSettings.load(ctx))
    }

    /** Валюта с нулём в итогах не выводится; видимые все по нулям — «0», а не «—». */
    @Test fun zeroCurrencySkippedInTotals() {
        val zero = AccountBalance(4, "Пусто", "EUR", 2, 0)
        fun totals(s: WidgetSettings, vararg b: AccountBalance) = widgetContent(s, b.toList(), emptyMap(), emptyMap()).totals
        assertEquals("1 000,00 ₴", totals(WidgetSettings(showTotals = true), wallet, zero))
        assertEquals("0", totals(WidgetSettings(showTotals = true), zero))
        assertEquals("0", totals(WidgetSettings(showTotals = true, hiddenCurrencies = setOf("UAH")), wallet, zero))
    }
}
