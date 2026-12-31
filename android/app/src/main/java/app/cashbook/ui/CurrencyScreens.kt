package app.cashbook.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.cashbook.data.CashDao
import app.cashbook.data.Currency
import app.cashbook.data.Money
import app.cashbook.data.PairRate

private val ConverterPanel = CollapsedPanel("converter_collapsed")

/** Окно плашки «Баланс»: карточки валют с курсами выбранной и калькулятор, он сворачивается. ⚙ — [onSettings]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CurrencyScreen(dao: CashDao, onBack: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val currencies by remember { dao.currencies() }.collectAsState(initial = null)
    val rates by remember { dao.rates() }.collectAsState(initial = null)
    var collapsed by remember { mutableStateOf(ConverterPanel.collapsed(context)) }
    val converterState = rememberSaveableStateHolder() // ввод переживает сворачивание
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Валюты и калькулятор") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Настройка валют") } },
            )
        },
    ) { padding ->
        val list = currencies?.inOrder() ?: return@Scaffold
        val main = list.main() ?: return@Scaffold
        val r = rates ?: return@Scaffold
        Column(Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState())) {
            CurrencyCards(list, main, r)
            if (list.size > 1) Section(bottom = if (collapsed) 12.dp else 8.dp) {
                SectionHeader("Калькулятор", null, "", collapsed, onToggle = {
                    collapsed = !collapsed
                    ConverterPanel.save(context, collapsed)
                })
                if (!collapsed) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    converterState.SaveableStateProvider("converter") {
                        Converter(list.map { it.code }, main.code, r, list.associate { it.code to it.precision })
                    }
                }
            }
        }
    }
}

// Без красного и розового: на них не видно красной ленты «главная».
private val CURRENCY_COLORS = ACCOUNT_COLORS.filterIndexed { i, _ -> i != 1 && i != 6 }

/** Цвет карточки валюты — по коду: не меняется от порядка валют. */
private fun currencyColor(code: String): Color {
    val i = ISO_CURRENCIES.indexOfFirst { it.code == code }
    return Color(CURRENCY_COLORS[Math.floorMod(if (i >= 0) i else code.hashCode(), CURRENCY_COLORS.size)])
}

/** Карточка валюты: знак сверху, название снизу; выбранная — крупнее и в рамке, у главной — красная лента через угол. */
@Composable
private fun CurrencyCard(c: Currency, selected: Boolean, main: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scale by animateFloatAsState(if (selected) 1.06f else 1f, label = "currency")
    val shape = RoundedCornerShape(16.dp)
    val color = currencyColor(c.code)
    Box(
        // Без ряби: она прямоугольная и меньше увеличенной карточки.
        modifier.selectable(selected, remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton, onClick = onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .clip(shape)
            .background(softGradient(color)),
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 92.dp).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                symbol(c.code), color = onCard(color),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
            )
            // Длинное слово («Казахстанский») — мельче, чтобы не рвалось посередине.
            val long = c.name.split(' ').any { it.length > 10 }
            Text(
                c.name, color = onCard(color), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = if (long) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
            )
        }
        if (main) {
            // Центр ленты — в 26dp от обоих краёв угла; концы обрезает форма карточки.
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 34.dp, y = 17.dp).rotate(45f).size(120.dp, 18.dp).background(Color(0xFFC62828)),
                contentAlignment = Alignment.Center,
            ) { Text("главная", color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
        }
    }
}

/** Лента карточек валют; под ней — курсы выбранной ко всем остальным (сначала выбрана главная [main]). */
@Composable
internal fun CurrencyCards(list: List<Currency>, main: Currency, rates: List<PairRate>) = Section {
    var picked by rememberSaveable { mutableStateOf<String?>(null) } // код: у новой валюты id временный
    val selected = list.find { it.code == picked } ?: main
    val width = (LocalConfiguration.current.screenWidthDp.dp - 32.dp) / 3 // видны почти три: край третьей обрезан — ленту можно листать
    val index = list.indexOf(selected).coerceAtLeast(0)
    val state = rememberLazyListState(index)
    // Выбрана не нажатием, а как главная: сменили её или порядок — карточка не остаётся за краем.
    LaunchedEffect(index, main.code) { if (picked == null) state.animateScrollToItem(index) }
    SectionHeader("Валюты", null, "")
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        items(list, key = { it.code }) { c ->
            CurrencyCard(c, selected = c.code == selected.code, main = c.id == main.id, Modifier.width(width)) { picked = c.code }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (list.size == 1) Hint("Других валют нет — добавьте в «Настройке приложения» → «Валюты»")
        for (c in list) if (c.code != selected.code) key(c.code) {
            val there = ratioLine(rates, main.code, selected.code, c.code)
            val back = ratioLine(rates, main.code, c.code, selected.code)
            Column {
                Text(there ?: "${symbol(c.code)} ${c.name} — не задано", style = MaterialTheme.typography.titleMedium)
                if (back != null) Hint(back)
            }
        }
    }
}

/** Выбор главной валюты и порядок (↑↓); сохраняет вызывающий, стоит в его колонке. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MainCurrencyAndOrder(list: List<Currency>, main: Currency, onMain: (Long) -> Unit, onOrder: (List<Long>) -> Unit) {
    Text("Главная валюта", style = MaterialTheme.typography.titleSmall)
    Hint("Отмечена на карточке; у пары без своего курса он считается через главную")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (c in list) {
            FilterChip(
                selected = c.id == main.id,
                onClick = { onMain(c.id) },
                label = { Text("${symbol(c.code)} ${c.code}") },
            )
        }
    }

    Text("Порядок валют", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
    Hint("Так валюты идут на плашке «Баланс» и в окне «Валюты и калькулятор»")
    OrderRows(list, { it.id }, { "${symbol(it.code)}  ${it.code} · ${it.name}" }, onOrder)
}

@Composable
internal fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Курсы пар: строки «1 € = [ … ] $»; пустое поле подсказывает курс через главную [main] или «не задано». */
@Composable
internal fun RateRows(fields: List<RateField>, rates: List<PairRate>, main: String, onText: (RateField, String) -> Unit) {
    for (f in fields) key(f.from.id, f.to.id) {
        // Подсказка — без своего курса пары: он сам и подменил бы «через главную».
        val others = rates.filterNot { setOf(it.fromCode, it.toCode) == setOf(f.from.code, f.to.code) }
        val hint = pairRatio(others, main, f.from.code, f.to.code)?.let { "≈ ${ratioText(it).removePrefix("≈")}" } ?: "не задано"
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("1 ${symbol(f.from.code)} =", style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(72.dp))
            OutlinedTextField(
                value = f.text,
                onValueChange = { onText(f, it) },
                placeholder = { Text(hint) },
                singleLine = true,
                isError = parseRate(f.text) == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            Text(symbol(f.to.code), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp).width(40.dp))
        }
    }
}

/** Выбор валюты из [ISO_CURRENCIES], кроме уже заведённых [existing]. */
@Composable
fun IsoPickerDialog(existing: Set<String>, onDismiss: () -> Unit, onPick: (IsoCurrency) -> Unit) {
    val left = ISO_CURRENCIES.filter { it.code !in existing }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить валюту") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (left.isEmpty()) Text("Все валюты списка уже добавлены")
                for (iso in left) {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(iso) }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(iso.symbol, style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(48.dp))
                        Text("${iso.code} · ${iso.name}")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

// Material «swap_vert» (Apache 2.0) — в базовом наборе иконок её нет.
private val SwapVert = ImageVector.Builder("swap_vert", 24.dp, 24.dp, 24f, 24f).apply {
    addPath(PathParser().parsePathString("M16 17.01V10h-2v7.01h-3L15 21l4-3.99h-3zM9 3L5 6.99h3V14h2V6.99h3L9 3z").toNodes(), fill = SolidColor(Color.Black))
}.build()

/**
 * Калькулятор валют: две строки «сумма + валюта»; ввод в одну — пересчёт во второй
 * по курсам [rates] (пара, иначе через главную [main]). ⇅ — поменять валюты местами.
 */
@Composable
private fun Converter(codes: List<String>, main: String, rates: List<PairRate>, precisions: Map<String, Int>) {
    // Как у Google: сверху первая неглавная валюта («1 $ = … ₴»), снизу главная.
    var top by rememberSaveable { mutableStateOf(codes.first { it != main }) }
    var bottom by rememberSaveable { mutableStateOf(main) }
    var text by rememberSaveable { mutableStateOf("1") }
    var editedTop by rememberSaveable { mutableStateOf(true) } // в какую строку вводили
    val (src, dst) = if (editedTop) top to bottom else bottom to top
    val amount = runCatching { Money.parse(text) }.getOrNull()?.takeIf { it >= 0 }
    val rate = pairRate(rates, main, src, dst)
    val result = amount?.let { a -> rate?.let { convert(a, it, precisions[dst] ?: 2) } }
    val other = result?.let(::toExpr).orEmpty() // в поле — только число: правка поля даёт новый ввод
    // Почему пусто — подписью под полем, а не текстом в нём.
    val note = when {
        amount == null -> null
        rate == null -> "нет курса"
        result == null -> "слишком большая сумма"
        else -> null
    }
    @Composable
    fun line(code: String, value: String, editable: Boolean, onCode: (String) -> Unit, onValue: () -> Unit) {
        val hint = if (editable) null else note
        // Валюта — внутри поля справа: поле во всю ширину, блок симметричен по центру.
        OutlinedTextField(
            value = value,
            onValueChange = { text = it; onValue() },
            singleLine = true,
            isError = editable && amount == null && text.isNotEmpty(),
            supportingText = hint?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            trailingIcon = {
                var open by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { open = true }) { Text("${symbol(code)} $code ▾") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        for (c in codes) DropdownMenuItem(text = { Text("${symbol(c)} $c") }, onClick = { onCode(c); open = false })
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        line(top, if (editedTop) text else other, editedTop, { top = it }) { editedTop = true }
        IconButton(onClick = { val t = top; top = bottom; bottom = t }) { Icon(SwapVert, "Поменять валюты местами") }
        line(bottom, if (editedTop) other else text, !editedTop, { bottom = it }) { editedTop = false }
    }
}
