package app.cashbook.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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

/** Валюты схемы 5: курсы пар, главная, порядок, перенос из SharedPreferences. */
@RunWith(RobolectricTestRunner::class)
class CurrencyDbTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: AppDatabase
    private lateinit var dao: CashDao

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .addCallback(SeedCallback())
            .allowMainThreadQueries()
            .build()
        dao = db.dao()
    }

    @After fun tearDown() = db.close()

    private suspend fun id(code: String) = dao.currencyId(code)!!

    /** Курс пары заменяет прежний в любом направлении; 0 — курс убран. */
    @Test fun saveRatesReplacesPairInEitherDirection() = runBlocking {
        val (uah, usd) = id("UAH") to id("USD")
        dao.saveRates(listOf(CurrencyRate(usd, uah, Money.parse("41.5"))))
        dao.saveRates(listOf(CurrencyRate(uah, usd, Money.parse("0.025"))))
        assertEquals(listOf(PairRate("UAH", "USD", Money.parse("0.025"))), dao.rates().first())
        dao.saveRates(listOf(CurrencyRate(usd, uah, 0)))
        assertTrue(dao.rates().first().isEmpty())
    }

    /** Новая валюта — последней в порядке; повтор не дублирует. Главная — одна. */
    @Test fun addCurrencyMainAndOrder() = runBlocking {
        val pln = dao.addCurrency("PLN", "Злотый", 2)
        assertEquals(pln, dao.addCurrency("PLN", "Злотый", 2))
        assertEquals(4, dao.currencies().first().size)
        assertEquals(1, dao.currencies().first().single { it.code == "PLN" }.position)

        dao.setMainCurrency(id("USD"))
        dao.setMainCurrency(pln)
        assertEquals(listOf("PLN"), dao.currencies().first().filter { it.main }.map { it.code })

        dao.setCurrencyOrder(listOf(pln, id("EUR"), id("UAH"), id("USD")))
        assertEquals(listOf("PLN", "EUR", "UAH", "USD"), dao.currencies().first().sortedBy { it.position }.map { it.code })
    }

    /** Курсы к первой по id и порядок из SharedPreferences переносятся в базу один раз; ключи удаляются. */
    @Test fun importsLegacyPrefsOnce() = runBlocking {
        val prefs = ctx.getSharedPreferences("currencies-test", Context.MODE_PRIVATE)
        prefs.edit().putString("order", "USD,UAH").putString("rates", "USD=415000,EUR=450000,XXX=1,UAH=10000,PLN=bad").commit()
        val raw = db.openHelper.writableDatabase

        importLegacyCurrencyPrefs(raw, prefs)

        assertEquals(
            setOf(PairRate("USD", "UAH", 415000), PairRate("EUR", "UAH", 450000)),
            dao.rates().first().toSet(),
        )
        // USD, UAH — как в порядке; не упомянутый EUR — после них.
        assertEquals(listOf("USD", "UAH", "EUR"), dao.currencies().first().sortedBy { it.position }.map { it.code })
        assertFalse(prefs.contains("rates") || prefs.contains("order"))

        dao.saveRates(listOf(CurrencyRate(id("USD"), id("UAH"), 0)))
        importLegacyCurrencyPrefs(raw, prefs) // ключей нет — второй перенос ничего не возвращает
        assertEquals(listOf(PairRate("EUR", "UAH", 450000)), dao.rates().first())
    }

    /** Статья сохраняется вместе с лимитом: у статьи он один — новый заменяет прежний, null убирает. */
    @Test fun saveCategoryReplacesAndRemovesLimit() = runBlocking {
        val food = Category(id = dao.insertCategory(Category(name = "Еда", kind = CategoryKind.EXPENSE)), name = "Еда", kind = CategoryKind.EXPENSE)
        dao.saveCategory(food, CategoryLimit(food.id, id("UAH"), 50_000_000))
        dao.saveCategory(food.copy(name = "Продукты"), CategoryLimit(food.id, id("USD"), 1_000_000))
        assertEquals(listOf(CategoryLimit(food.id, id("USD"), 1_000_000)), dao.limits().first())
        assertEquals("Продукты", dao.allCategories().first().single().name)
        dao.saveCategory(food, null)
        assertTrue(dao.limits().first().isEmpty())
    }
}
