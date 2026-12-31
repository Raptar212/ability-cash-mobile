package app.cashbook.ui

import android.app.Activity
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.cashbook.data.CashDao
import app.cashbook.data.CategoryKind
import app.cashbook.widget.BalanceWidget
import app.cashbook.widget.WidgetContent
import app.cashbook.widget.WidgetSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private val TABS = listOf("Вид", "Счета", "Валюты", "Лимиты", "Виджет")

/** Вкладка «Валюты» — её открывает ⚙ окна «Валюты и калькулятор». */
const val CURRENCY_TAB = 2

/**
 * «Настройка приложения»: сверху просмотр на данных пользователя теми же компонентами, что на главной и
 * на виджете, под ним — настройки. Меняется черновик ([AppSettings]); сохраняет его только «Применить».
 * [onTheme] — перекрасить приложение; при уходе возвращается сохранённая тема.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppSettingsScreen(dao: CashDao, today: Long, onTheme: (AppTheme) -> Unit, onBack: () -> Unit, startTab: Int = 0) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val month = remember(today) {
        val now = LocalDate.ofEpochDay(today)
        now.withDayOfMonth(1).toEpochDay() to now.withDayOfMonth(now.lengthOfMonth()).toEpochDay()
    }
    val storedCurrencies by remember { dao.currencies() }.collectAsState(initial = emptyList())
    val balances by remember { dao.balances() }.collectAsState(initial = emptyList())
    val categories by remember { dao.allCategories() }.collectAsState(initial = emptyList())
    val sums by remember(month) { dao.reportSums(month.first, month.second) }.collectAsState(initial = emptyList())

    var saved by rememberSaveable { mutableStateOf<AppSettings?>(null) }
    var draft by rememberSaveable { mutableStateOf<AppSettings?>(null) }
    LaunchedEffect(Unit) {
        if (saved == null) {
            saved = AppSettings.load(context, dao)
            draft = saved
        }
    }
    var tab by rememberSaveable { mutableStateOf(startTab) }
    var account by rememberSaveable { mutableStateOf<Long?>(null) } // чей цвет; null — первый счёт
    var category by rememberSaveable { mutableStateOf<Long?>(null) } // чей лимит; null — первая статья
    var asking by rememberSaveable { mutableStateOf(false) } // уходят с неприменёнными изменениями
    var adding by rememberSaveable { mutableStateOf(false) } // выбор новой валюты
    var applying by remember { mutableStateOf(false) }

    val s = draft
    val dirty = s?.normalized() != saved
    val currencies = s?.applyTo(storedCurrencies).orEmpty()
    // Почему «Применить» недоступно; пусто — можно.
    val problems = buildList {
        val limits = s?.badLimits(currencies).orEmpty()
        if (limits.isNotEmpty()) add("Проверьте лимит: ${categories.filter { it.id in limits }.joinToString { it.name }}")
        val codes = currencies.associate { it.id to it.code }
        val rates = s?.badRates().orEmpty()
        if (rates.isNotEmpty()) add("Проверьте курс: ${rates.joinToString { "${codes[it.from]} – ${codes[it.to]}" }}")
    }

    // Тема и копейки — общее состояние приложения: на время экрана — из черновика, при уходе — сохранённые.
    SideEffect {
        if (s != null) {
            onTheme(s.theme)
            Kopecks.hidden = s.hideKopecks
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            onTheme(AppTheme.load(context))
            Kopecks.load(context)
        }
    }
    // С клавиатурой окно сжимается (imePadding), а не едет вверх: иначе просмотр ушёл бы под строку состояния.
    val window = (context as? Activity)?.window
    DisposableEffect(window) {
        @Suppress("DEPRECATION") // на Android 8–10 отступ клавиатуры приходит только с ADJUST_RESIZE
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // «Не задано», как в манифесте, вернуть нельзя: система держит последний режим. PAN — тот, что она выбирает сама.
        onDispose { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN) }
    }

    fun apply(leave: Boolean) {
        val new = draft?.normalized() ?: return
        val old = saved ?: return
        if (applying) return
        applying = true
        scope.launch {
            try {
                // Начатое сохранение доводится до конца и при пересоздании экрана: база и настройки не расходятся.
                withContext(NonCancellable) {
                    new.save(context, dao, old)
                    saved = AppSettings.load(context, dao) ?: new // у новых валют теперь настоящие id
                    draft = saved
                }
                if (leave) onBack() else Toast.makeText(context, "Настройки применены", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "Не удалось сохранить: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                applying = false
            }
        }
    }
    fun leave() {
        if (applying) return
        if (dirty) asking = true else onBack()
    }
    BackHandler { leave() }

    SettingsScaffold("Настройка приложения", ::leave) {
        if (s == null || storedCurrencies.isEmpty()) return@SettingsScaffold
        fun update(n: AppSettings) {
            if (!applying) draft = n
        }
        val main = currencies.main() ?: return@SettingsScaffold
        val order = currencies.inOrder()
        val codes = order.map { it.code }
        val precisions = currencies.associate { it.code to it.precision }
        val accounts = AccountOrder.sort(balances, s.accountOrder) { it.accountId }
        val rolled = remember(categories, sums, codes) { rollUp(categories, sums.sortedBy { codes.indexOf(it.currencyCode) }) }
        val tops = categories.filter { it.parentId == null }
        val expenseTops = tops.filter { it.kind == CategoryKind.EXPENSE }
        val rates = s.pairRates(currencies)
        val uses = limitUses(categories, sums, s.validLimits(currencies), currencies)
        val chosenAccount = accounts.find { it.accountId == account } ?: accounts.firstOrNull()
        val chosenCategory = expenseTops.find { it.id == category } ?: expenseTops.firstOrNull()

        BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
            val previewMax = maxHeight * 0.5f // настройкам остаётся место и при крупном шрифте
            // Просмотр выбирает ячейку: чей цвет или лимит настраивается ниже; null — выбирать нечего.
            @Composable
            fun AccountsPreview(focus: Boolean) {
                val cells = accounts.map { accountCell(it, s.cards, Color(accountArgb(it.accountId, s.colors[it.accountId]))) }
                val modifier: @Composable (Cell) -> Modifier = {
                    if (focus) Modifier.focusCell(it.node.id == chosenAccount?.accountId, previewMax) { account = it.node.id } else Modifier
                }
                if (s.cards) {
                    Cards("Счета", cells, null, emptySet(), { 0f }, onAdd = null, state = rememberLazyListState(), rowModifier = Modifier, cellModifier = modifier)
                } else {
                    Grid("Счета", cells, null, emptySet(), { 0f }, cellModifier = modifier)
                }
            }
            @Composable
            fun ExpensesPreview(focus: Boolean) {
                val cells = expenseTops.map { expenseCell(it, uses[it.id], rolled[it.id], precisions, s.limitRing, s.limitDigits) }.withInitials()
                Grid("Расходы", cells, null, emptySet(), { 0f }) {
                    if (focus) {
                        Modifier.focusCell(it.node.id == chosenCategory?.id, previewMax to it.amount.lines().size) { category = it.node.id }
                    } else {
                        Modifier
                    }
                }
            }
            @Composable
            fun BalancePreview() = HeaderValue(
                "Баланс",
                AnnotatedString(balanceText(balanceGroups(accounts, codes), main.code, precisions)),
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                accent = true,
                maxLines = 4,
            )

            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().heightIn(max = previewMax).verticalScroll(remember(tab) { ScrollState(0) })) {
                    when (tab) {
                        0 -> {
                            BalancePreview()
                            Grid("Доходы", tops.filter { it.kind == CategoryKind.INCOME }.map { incomeCell(it, rolled[it.id], precisions) }.withInitials(), null, emptySet(), { 0f }) { Modifier }
                            AccountsPreview(focus = false)
                            ExpensesPreview(focus = false)
                        }
                        1 -> {
                            BalancePreview()
                            AccountsPreview(focus = s.cards) // цвет виден только на карточках
                        }
                        CURRENCY_TAB -> CurrencyCards(order, main, rates)
                        3 -> ExpensesPreview(focus = true)
                        else -> WidgetPreview(dao, s.widget, s.accountOrder, s.hideKopecks)
                    }
                }
                if (tab == 4) {
                    Text(
                        "Долгое нажатие на рабочем столе → Виджеты → Cashbook. Растяните виджет, чтобы поместилось всё",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                }
                PrimaryTabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
                    TABS.forEachIndexed { i, title ->
                        // Без полей обычной вкладки: иначе пять названий не помещаются.
                        Tab(selected = tab == i, onClick = { tab = i }) {
                            Text(title, Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(remember(tab) { ScrollState(0) }).padding(vertical = 4.dp)) {
                    when (tab) {
                        0 -> {
                            Section {
                                Text("Тема", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
                                Chips {
                                    for (t in AppTheme.entries) {
                                        FilterChip(selected = s.theme == t, onClick = { update(s.copy(theme = t)) }, label = { Text(t.title) })
                                    }
                                }
                            }
                            Section {
                                SwitchRow("Без копеек", "Суммы целыми, с округлением; в базе и при вводе копейки остаются", s.hideKopecks) { update(s.copy(hideKopecks = it)) }
                            }
                        }
                        1 -> {
                            Section {
                                SwitchRow("Счета карточками", "На главной счета — карточки в ленте, а не кружки", s.cards) { update(s.copy(cards = it)) }
                            }
                            if (s.cards && chosenAccount != null) Block {
                                Text("Цвет «${chosenAccount.name}»", style = MaterialTheme.typography.titleSmall)
                                Hint("Другой счёт выберите нажатием на его карточку")
                                ColorPicker(accountArgb(chosenAccount.accountId, s.colors[chosenAccount.accountId])) {
                                    update(s.copy(colors = s.colors + (chosenAccount.accountId to it)))
                                }
                            }
                            if (accounts.size > 1) Block {
                                Text("Порядок счетов", style = MaterialTheme.typography.titleSmall)
                                OrderRows(accounts, { it.accountId }, { it.name }) { update(s.copy(accountOrder = it)) }
                            }
                        }
                        CURRENCY_TAB -> {
                            OutlinedButton(onClick = { adding = true }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                                Icon(Icons.Filled.Add, null, Modifier.padding(end = 8.dp))
                                Text("Добавить валюту")
                            }
                            if (order.size > 1) {
                                Block {
                                    Text("Соотношение", style = MaterialTheme.typography.titleSmall)
                                    Hint("Курс пары работает в обе стороны. Пусто — курс через главную валюту")
                                    RateRows(s.rateFields(order, main.code), rates, main.code) { f, text -> update(s.withRate(f, text)) }
                                }
                                Block {
                                    MainCurrencyAndOrder(order, main, { update(s.copy(mainCurrency = it)) }, { update(s.copy(currencyOrder = it)) })
                                }
                            }
                            if (adding) IsoPickerDialog(currencies.map { it.code }.toSet(), onDismiss = { adding = false }) { iso ->
                                adding = false
                                update(s.withCurrency(iso.code))
                            }
                        }
                        3 -> {
                            Section {
                                SwitchRow("Ободок", "На главной вокруг кружка статьи; от 100% — со значком «!»", s.limitRing) { update(s.copy(limitRing = it)) }
                                SwitchRow("Цифры лимита", "Под суммой статьи на главной: «из 5 000»", s.limitDigits) { update(s.copy(limitDigits = it)) }
                            }
                            if (chosenCategory == null) {
                                Block { Text("Статей расхода нет — заведите их на главной") }
                            } else {
                                Block {
                                    val id = chosenCategory.id
                                    val limit = s.limits[id]
                                    val currency = limit?.currencyId ?: main.id
                                    Text("Лимит «${chosenCategory.name}»", style = MaterialTheme.typography.titleSmall)
                                    LimitFields(
                                        limit?.text.orEmpty(), { update(s.withLimit(id, it, currency)) },
                                        currency, { update(s.withLimit(id, limit?.text.orEmpty(), it)) }, currencies,
                                    )
                                    uses[id]?.let { LimitStatus(it) }
                                    Hint("Другую статью выберите нажатием. Подстатьи входят в лимит своей статьи, траты в другой валюте — нет")
                                }
                            }
                        }
                        else -> WidgetForm(accounts, s.widget) { update(s.copy(widget = it)) }
                    }
                }
                // При клавиатуре прячется: иначе на поле ввода не остаётся места.
                if (dirty && !WindowInsets.isImeVisible) Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Problems(problems)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { draft = saved }, enabled = !applying, modifier = Modifier.weight(1f)) { Text("Не применять") }
                            Button(onClick = { apply(leave = false) }, enabled = !applying && problems.isEmpty(), modifier = Modifier.weight(1f)) { Text("Применить") }
                        }
                    }
                }
            }
        }
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Применить изменения?") },
            text = {
                Column {
                    Text("Настройки изменены, но не применены.")
                    Problems(problems)
                }
            },
            confirmButton = {
                TextButton(enabled = !applying && problems.isEmpty(), onClick = {
                    asking = false
                    apply(leave = true)
                }) { Text("Применить") }
            },
            dismissButton = {
                TextButton(enabled = !applying, onClick = {
                    asking = false
                    onBack()
                }) { Text("Не применять") }
            },
        )
    }
}

@Composable
private fun Problems(lines: List<String>) {
    if (lines.isNotEmpty()) Text(lines.joinToString("\n"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

/** Плашка с полями вокруг содержимого. */
@Composable
private fun Block(content: @Composable ColumnScope.() -> Unit) = Section {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/**
 * Ячейка просмотра: выбранная — в рамке, остальные бледнее; нажатие выбирает. Изменился [room]
 * (высота просмотра из-за клавиатуры, число строк под кружком) — выбранная прокручивается в видимую часть.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.focusCell(selected: Boolean, room: Any, onClick: () -> Unit): Modifier {
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(selected, room) { if (selected) view.bringIntoView() }
    val shape = RoundedCornerShape(16.dp)
    return bringIntoViewRequester(view).alpha(if (selected) 1f else 0.6f)
        .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
        .clip(shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)
}

/** Настоящий виджет с данными пользователя на условных обоях; нажатия на нём ничего не открывают. */
@Composable
private fun WidgetPreview(dao: CashDao, settings: WidgetSettings, order: List<Long>, hideKopecks: Boolean) {
    val context = LocalContext.current
    // Пара «содержимое + тема» меняется разом: без кадра с новой темой и старым текстом.
    val shown by produceState<Pair<WidgetContent, WidgetSettings>?>(null, settings, order, hideKopecks) {
        value = BalanceWidget.load(dao, settings, order, hideKopecks) to settings
    }
    val wallpaper = Brush.linearGradient(listOf(Color(0xFF35608A), Color(0xFF6B4E8E)))
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).background(wallpaper, RoundedCornerShape(20.dp)).padding(24.dp)) {
        AndroidView(
            factory = { FrameLayout(it).apply { layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT) } },
            update = { frame ->
                val (content, s) = shown ?: return@AndroidView
                frame.removeAllViews()
                frame.addView(BalanceWidget.views(context, content, s.theme, clicks = false).apply(context, frame))
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
