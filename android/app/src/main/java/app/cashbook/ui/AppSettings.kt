package app.cashbook.ui

import android.content.Context
import app.cashbook.data.CashDao
import app.cashbook.data.CategoryLimit
import app.cashbook.data.Currency
import app.cashbook.data.CurrencyRate
import app.cashbook.data.PairRate
import app.cashbook.widget.BalanceWidget
import app.cashbook.widget.WidgetSettings
import kotlinx.coroutines.flow.first
import java.io.Serializable

/** Поле лимита: текст без пробелов («5 000» и «5000» — не изменение) и валюта. */
data class LimitText(val text: String, val currencyId: Long) : Serializable {
    companion object {
        fun of(text: String, currencyId: Long) = LimitText(text.filterNot { it.isWhitespace() }, currencyId)
    }
}

/** Поле курса: «1 [from] = [text] [to]», id валют; текст без пробелов. */
data class RateText(val from: Long, val to: Long, val text: String) : Serializable

/** Временный id валюты, добавленной в черновике: настоящий даёт база при «Применить». */
private fun draftId(code: String) = -1L - ISO_CURRENCIES.indexOfFirst { it.code == code }

/**
 * Всё, что меняет «Настройка приложения». Экран держит две копии — сохранённую и черновик: они
 * различаются — есть неприменённые изменения. [Serializable] — черновик переживает пересоздание экрана.
 */
data class AppSettings(
    val theme: AppTheme,
    val hideKopecks: Boolean,
    val cards: Boolean,
    val limitRing: Boolean,
    val limitDigits: Boolean,
    val accountOrder: List<Long>, // активные счета сверху вниз
    val colors: Map<Long, Int?>, // цвет счёта; null — авто
    val mainCurrency: Long,
    val currencyOrder: List<Long>,
    val limits: Map<Long, LimitText>, // по статье; нет в наборе — без лимита
    val widget: WidgetSettings,
    val rates: Map<Set<Long>, RateText>, // по паре валют; нет в наборе — курс не задан
    val added: List<String> = emptyList(), // коды новых валют, id — [draftId]
) : Serializable {
    /** Новая валюта — последней в порядке. */
    fun withCurrency(code: String) = copy(added = added + code, currencyOrder = currencyOrder + draftId(code))

    /** Курс пары из поля [f]; стёртое поле помнит направление, чтобы строка не перевернулась под рукой. */
    fun withRate(f: RateField, text: String) = copy(
        rates = rates + (setOf(f.from.id, f.to.id) to RateText(f.from.id, f.to.id, text.filterNot { it.isWhitespace() })),
    )

    /** Лимит статьи из поля; стёртое поле помнит валюту — перенабранная сумма останется в ней. */
    fun withLimit(category: Long, text: String, currencyId: Long) =
        copy(limits = limits + (category to LimitText.of(text, currencyId)))

    /** Вид для сравнения и сохранения: пустое поле — статья без лимита, пара без курса. */
    fun normalized() = copy(limits = limits.filterValues { it.text.isNotEmpty() }, rates = rates.filterValues { it.text.isNotEmpty() })

    private fun addedCurrencies() = ISO_CURRENCIES.filter { it.code in added }
        .map { Currency(id = draftId(it.code), code = it.code, name = it.name, precision = it.precision) }

    /** Валюты базы и новые, с выбранной главной и порядком — для просмотра. */
    fun applyTo(currencies: List<Currency>): List<Currency> =
        (currencies + addedCurrencies().filter { a -> currencies.none { it.code == a.code } }).map { it.copy(main = it.id == mainCurrency, position = currencyOrder.indexOf(it.id)) }

    /** Поля курсов всех пар [currencies]; [main] — код главной. */
    fun rateFields(currencies: List<Currency>, main: String): List<RateField> {
        val byId = currencies.associateBy { it.id }
        val known = pairRates(currencies)
        return currencies.flatMapIndexed { i, a ->
            currencies.drop(i + 1).map { b ->
                val own = rates[setOf(a.id, b.id)]
                if (own != null) RateField(byId.getValue(own.from), byId.getValue(own.to), own.text) else rateField(a, b, known, main)
            }
        }
    }

    /** Введённые без ошибок курсы — для просмотра и подсказок. */
    fun pairRates(currencies: List<Currency>): List<PairRate> {
        val codes = currencies.associate { it.id to it.code }
        return rates.values.mapNotNull { r ->
            val value = parseRate(r.text)?.takeIf { it > 0 } ?: return@mapNotNull null
            PairRate(codes[r.from] ?: return@mapNotNull null, codes[r.to] ?: return@mapNotNull null, value)
        }
    }

    /** Курсы, введённые с ошибкой, — применить нельзя. */
    fun badRates(): List<RateText> = rates.values.filter { parseRate(it.text) == null }

    /** Статьи, у которых лимит введён с ошибкой, — применить нельзя. */
    fun badLimits(currencies: List<Currency>): Set<Long> = limits.filterValues { l ->
        limitError(l.text, currencies.find { it.id == l.currencyId }?.precision ?: 2) != null
    }.keys

    /** Лимиты без ошибок. */
    fun validLimits(currencies: List<Currency>): List<CategoryLimit> =
        (limits - badLimits(currencies)).mapNotNull { (id, l) -> limitOf(id, l.currencyId, l.text) }

    /**
     * Сохранить отличия от [old]: база — одной транзакцией и первой (сбой — не сохранено ничего), затем
     * настройки телефона. Неизменённое не пишется.
     */
    suspend fun save(context: Context, dao: CashDao, old: AppSettings) {
        val changedLimits = (limits.keys + old.limits.keys).filter { limits[it] != old.limits[it] }
        dao.saveSettings(
            main = mainCurrency.takeIf { it != old.mainCurrency },
            order = currencyOrder.takeIf { it != old.currencyOrder },
            colors = colors.filter { (id, color) -> color != old.colors[id] },
            limits = changedLimits.associateWith { id -> limits[id]?.let { limitOf(id, it.currencyId, it.text) } },
            added = addedCurrencies(),
            // Был курс и убран — 0: dao удалит пару.
            rates = (rates.keys + old.rates.keys).filter { rates[it] != old.rates[it] }.map { pair ->
                rates[pair]?.let { CurrencyRate(it.from, it.to, parseRate(it.text) ?: error("Неверный курс")) }
                    ?: old.rates.getValue(pair).let { CurrencyRate(it.from, it.to, 0) }
            },
        )
        if (theme != old.theme) AppTheme.save(context, theme)
        if (hideKopecks != old.hideKopecks) Kopecks.save(context, hideKopecks)
        if (cards != old.cards) AccountCards.save(context, cards)
        if (limitRing != old.limitRing || limitDigits != old.limitDigits) LimitView.save(context, limitRing, limitDigits)
        if (accountOrder != old.accountOrder) AccountOrder.save(context, accountOrder)
        if (widget != old.widget) WidgetSettings.save(context, widget)
        BalanceWidget.refresh(context)
    }

    companion object {
        /** Сохранённые настройки; null — валют в базе нет. */
        suspend fun load(context: Context, dao: CashDao): AppSettings? {
            val currencies = dao.currencies().first()
            val main = currencies.main() ?: return null
            val precisions = currencies.associate { it.id to it.precision }
            val ids = currencies.associate { it.code to it.id }
            return AppSettings(
                theme = AppTheme.load(context),
                hideKopecks = Kopecks.saved(context),
                cards = AccountCards.enabled(context),
                limitRing = LimitView.ring,
                limitDigits = LimitView.digits,
                accountOrder = AccountOrder.sort(dao.balances().first(), AccountOrder.load(context)) { it.accountId }.map { it.accountId },
                colors = dao.accounts().first().associate { it.id to it.color },
                mainCurrency = main.id,
                currencyOrder = currencies.inOrder().map { it.id },
                limits = dao.limits().first().associate { it.categoryId to LimitText.of(limitInput(it.amount, precisions[it.currencyId] ?: 2), it.currencyId) }
                    .filterValues { it.text.isNotBlank() },
                widget = WidgetSettings.load(context),
                rates = dao.rates().first().map { RateText(ids.getValue(it.fromCode), ids.getValue(it.toCode), toExpr(it.value)) }
                    .associateBy { setOf(it.from, it.to) },
            )
        }
    }
}
