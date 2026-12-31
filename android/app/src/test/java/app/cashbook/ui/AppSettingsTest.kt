package app.cashbook.ui

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cashbook.R
import app.cashbook.data.Account
import app.cashbook.data.AppDatabase
import app.cashbook.data.Category
import app.cashbook.data.CategoryKind
import app.cashbook.data.CategoryLimit
import app.cashbook.data.Currency
import app.cashbook.data.CurrencyRate
import app.cashbook.data.Money
import app.cashbook.data.PairRate
import app.cashbook.widget.BalanceWidget
import app.cashbook.widget.WidgetContent
import app.cashbook.widget.WidgetSettings
import app.cashbook.widget.WidgetTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream

@RunWith(RobolectricTestRunner::class)
class AppSettingsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
    private val dao = db.dao()
    private var uah = 0L
    private var usd = 0L
    private var wallet = 0L
    private var card = 0L
    private var food = 0L
    private var cafe = 0L

    @Before fun setUp() = runBlocking {
        uah = dao.insertCurrency(Currency(code = "UAH", name = "Гривна", main = true))
        usd = dao.insertCurrency(Currency(code = "USD", name = "Доллар", position = 1))
        wallet = dao.insertAccount(Account(name = "А кошелёк", currencyId = uah, comment = "мой"))
        card = dao.insertAccount(Account(name = "Б карта", currencyId = usd))
        food = dao.insertCategory(Category(name = "Еда", kind = CategoryKind.EXPENSE))
        cafe = dao.insertCategory(Category(name = "Кафе", kind = CategoryKind.EXPENSE))
        dao.saveLimit(CategoryLimit(food, uah, Money.parse("5000")))
        LimitView.load(ctx)
    }

    @After fun tearDown() {
        db.close()
        Kopecks.hidden = false // общее состояние процесса
        LimitView.save(ctx, ring = true, digits = true)
    }

    private fun load() = runBlocking { AppSettings.load(ctx, dao)!! }

    @Test fun savesEveryChangeAndLoadsItBack() = runBlocking {
        val old = load()
        val new = old.copy(
            theme = AppTheme.DARK, hideKopecks = true, cards = true, limitRing = false, limitDigits = false,
            accountOrder = listOf(card, wallet), colors = old.colors + (wallet to ACCOUNT_COLORS[3]),
            mainCurrency = usd, currencyOrder = listOf(usd, uah), widget = WidgetSettings(showAccounts = true, theme = WidgetTheme.LIGHT),
        ).withLimit(food, "", uah).withLimit(cafe, "1 000,50", usd).normalized()
        new.save(ctx, dao, old)
        val back = load()
        assertEquals(new.copy(limits = back.limits), back) // «1000,50» и «1000,5» — один лимит
        assertEquals(listOf(CategoryLimit(cafe, usd, Money.parse("1000.5"))), dao.limits().first())
        assertEquals("мой", dao.account(wallet)!!.comment) // у счёта меняется только цвет
    }

    /** Черновик без «Применить» ничего не пишет; возврат к прежнему значению — уже не изменение. */
    @Test fun draftIsNotSavedAndRevertIsClean() = runBlocking {
        val old = load()
        val draft = old.withLimit(food, "77", uah).copy(theme = AppTheme.DARK, mainCurrency = usd)
        assertFalse(draft == old)
        assertEquals(old, load())
        assertEquals(old, draft.withLimit(food, "5 000", uah).copy(theme = old.theme, mainCurrency = old.mainCurrency))
        assertEquals(old, old.withLimit(cafe, "1", uah).withLimit(cafe, "", uah).normalized())
    }

    /** Сумму стёрли и набрали заново — валюта лимита прежняя, а не главная. */
    @Test fun retypedLimitKeepsCurrency() = runBlocking {
        dao.saveLimit(CategoryLimit(food, usd, Money.parse("100")))
        val erased = load().withLimit(food, "", usd)
        assertEquals(LimitText("", usd), erased.limits[food])
        assertEquals(emptySet<Long>(), erased.badLimits(dao.currencies().first()))
        assertEquals(emptyList<CategoryLimit>(), erased.validLimits(dao.currencies().first()))
        assertFalse(erased.normalized() == load()) // лимит снят — это изменение
    }

    /** Новая валюта, её курс, порядок, главная и лимит в ней сохраняются вместе: временный id заменяет настоящий. */
    @Test fun addedCurrencyIsSavedWithEverythingPointingAtIt() = runBlocking {
        dao.saveRates(listOf(CurrencyRate(usd, uah, Money.parse("41.5"))))
        val old = load()
        val stored = dao.currencies().first()
        var s = old.withCurrency("EUR")
        val all = s.applyTo(stored)
        val eur = all.first { it.code == "EUR" }
        assertEquals(listOf("UAH", "USD", "EUR"), all.inOrder().map { it.code })
        val field = s.rateFields(all.inOrder(), "UAH").first { it.to.id == eur.id && it.from.id == uah }
        s = s.withRate(field, "0,022").copy(mainCurrency = eur.id, currencyOrder = listOf(eur.id, usd, uah)).withLimit(food, "10", eur.id)
        assertEquals(old, load()) // до «Применить» в базе ничего нового
        assertEquals(2, dao.currencies().first().size)

        s.normalized().save(ctx, dao, old)
        val now = dao.currencies().first()
        val id = now.first { it.code == "EUR" }.id
        assertTrue(id > 0)
        assertEquals("EUR", now.main()?.code)
        assertEquals(listOf("EUR", "USD", "UAH"), now.inOrder().map { it.code })
        assertEquals(listOf(CategoryLimit(food, id, Money.parse("10"))), dao.limits().first())
        assertEquals(
            setOf(PairRate("USD", "UAH", Money.parse("41.5")), PairRate("UAH", "EUR", Money.parse("0.022"))),
            dao.rates().first().toSet(),
        )
        assertEquals(emptyList<String>(), load().added)
    }

    /** Курс: ошибка мешает применить, стёртый — удаляется, а поле остаётся в том же направлении. */
    @Test fun ratesAreCheckedAndRemoved() = runBlocking {
        dao.saveRates(listOf(CurrencyRate(usd, uah, Money.parse("41.5"))))
        val old = load()
        val currencies = dao.currencies().first()
        val field = old.rateFields(currencies, "UAH").single()
        assertEquals(listOf("USD", "UAH", "41,5"), listOf(field.from.code, field.to.code, field.text))
        assertEquals(old, old.withRate(field, "4").withRate(field, "41,5"))

        val wrong = old.withRate(field, "0")
        assertEquals(1, wrong.badRates().size)
        assertEquals(emptyList<PairRate>(), wrong.pairRates(currencies))

        val erased = old.withRate(field, "")
        assertEquals(emptyList<RateText>(), erased.badRates())
        assertEquals(field.copy(text = ""), erased.rateFields(currencies, "UAH").single())
        erased.normalized().save(ctx, dao, old)
        assertEquals(emptyList<PairRate>(), dao.rates().first())
    }

    /** Сбой базы — не сохранено ничего: ни часть базы, ни настройки телефона. */
    @Test fun failedSaveChangesNothing() = runBlocking {
        val old = load()
        val broken = old.copy(theme = AppTheme.DARK, mainCurrency = usd).withCurrency("EUR").withLimit(9999, "5", uah) // такой статьи нет
        assertTrue(runCatching { broken.save(ctx, dao, old) }.isFailure)
        assertEquals(old, load())
        assertEquals(2, dao.currencies().first().size)
    }

    @Test fun badLimitsBlockAndStayOutOfPreview() {
        val currencies = runBlocking { dao.currencies().first() }
        val s = load().withLimit(cafe, "0", uah)
        assertEquals(setOf(cafe), s.badLimits(currencies))
        assertEquals(listOf(food), s.validLimits(currencies).map { it.categoryId })
        assertEquals(emptySet<Long>(), load().badLimits(currencies))
    }

    @Test fun previewCurrenciesFollowDraft() {
        val currencies = runBlocking { dao.currencies().first() }
        val shown = load().copy(mainCurrency = usd, currencyOrder = listOf(usd, uah)).applyTo(currencies)
        assertEquals("USD", shown.main()?.code)
        assertEquals(listOf("USD", "UAH"), shown.inOrder().map { it.code })
    }

    /** Черновик переживает пересоздание экрана (Bundle). */
    @Test fun survivesSerialization() {
        val s = load().withCurrency("EUR").withRate(RateField(Currency(uah, "UAH", ""), Currency(usd, "USD", ""), ""), "2").withLimit(cafe, "12", usd).withLimit(food, "", uah).copy(widget = WidgetSettings(accountIds = setOf(1), hiddenCurrencies = setOf("USD")))
        val bytes = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(s) }.toByteArray()
        assertEquals(s, ObjectInputStream(ByteArrayInputStream(bytes)).readObject())
    }

    /** Просмотр — настоящий макет виджета; нажатия на нём не открывают приложение. */
    @Test fun widgetPreviewHasNoClicks() {
        val content = WidgetContent("100 ₴", null, "Карта: 100 ₴", 1)
        for (theme in WidgetTheme.entries) {
            val preview = BalanceWidget.views(ctx, content, theme, clicks = false).apply(ctx, FrameLayout(ctx))
            assertEquals("100 ₴", preview.findViewById<TextView>(R.id.amounts).text.toString())
            assertFalse(preview.findViewById<TextView>(R.id.add).hasOnClickListeners())
            assertFalse(preview.findViewById<View>(android.R.id.background).hasOnClickListeners())
            val real = BalanceWidget.views(ctx, content, theme).apply(ctx, FrameLayout(ctx))
            assertTrue(real.findViewById<TextView>(R.id.add).hasOnClickListeners())
        }
    }
}
