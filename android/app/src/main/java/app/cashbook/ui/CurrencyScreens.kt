package app.cashbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.cashbook.data.CashDao
import app.cashbook.data.CurrencyRate
import app.cashbook.data.Money
import app.cashbook.data.PairRate
import kotlinx.coroutines.launch

/**
 * Окно плашки «Баланс»: счета, из которых сложен остаток валюты (если их несколько), кружки валют с курсом к главной под ними (тап — курсы этой валюты ко всем
 * остальным), «+» — валюта из списка ISO, конвертер по центру. ⚙ — [onSettings].
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CurrencyScreen(dao: CashDao, onBack: () -> Unit, onSettings: () -> Unit) {
    val currencies by remember { dao.currencies() }.collectAsState(initial = null)
    val rates by remember { dao.rates() }.collectAsState(initial = null)
    val balances by remember { dao.balances() }.collectAsState(initial = emptyList())
    val accounts = balances.inUserOrder()
    var editing by remember { mutableStateOf<Long?>(null) } // валюта в окне курсов
    var adding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val list = currencies?.inOrder()
    val main = list?.main()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Валюты") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                actions = {
                    IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Добавить валюту") }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Настройки валют") }
                },
            )
        },
    ) { padding ->
        val r = rates
        if (list == null || main == null || r == null) return@Scaffold
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            val groups = balanceGroups(accounts, list.map { it.code }).filter { it.accounts.size > 1 }
            if (groups.isNotEmpty()) {
                Section {
                    for (g in groups) key(g.code) {
                        BalanceRow("Всего ${g.code}", g.total, g.code, list.find { it.code == g.code }?.precision ?: 2, total = true)
                        for (a in g.accounts) key(a.accountId) { BalanceRow(a.name, a.balance, g.code, a.precision) }
                    }
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                for (c in list) key(c.id) {
                    val label = if (c.id == main.id) {
                        "главная"
                    } else {
                        pairRatio(r, main.code, c.code, main.code)?.let { "${ratioText(it)} ${symbol(main.code)}" } ?: "нет курса"
                    }
                    Bubble(symbol(c.code), c.code, label, "Курсы ${c.code}") { editing = c.id }
                }
            }
            if (list.size > 1) {
                Converter(list.map { it.code }, main.code, r, list.associate { it.code to it.precision })
            }
        }
    }

    val r = rates
    editing?.let { id ->
        val c = list?.find { it.id == id }
        if (c == null || main == null || r == null) return@let
        val others = list.filter { it.id != id }
        val form = remember(id) { RatesForm(others.map { rateField(c, it, r, main.code) }) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Курсы ${symbol(c.code)} ${c.code}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (others.isEmpty()) Text("Других валют нет — добавьте «+»")
                    RateRows(form, r, main.code)
                }
            },
            confirmButton = {
                TextButton(enabled = form.valid, onClick = {
                    val changes = form.changes()
                    editing = null
                    scope.launch { dao.saveRates(changes) }
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Отмена") } },
        )
    }
    if (adding) {
        IsoPickerDialog(list.orEmpty().map { it.code }.toSet(), onDismiss = { adding = false }) { iso ->
            adding = false
            scope.launch { dao.addCurrency(iso.code, iso.name, iso.precision) }
        }
    }
}

/** ⚙ окна «Валюты»: главная валюта, порядок (↑↓) и курсы всех пар. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CurrencySettingsScreen(dao: CashDao, onBack: () -> Unit) {
    val currencies by remember { dao.currencies() }.collectAsState(initial = null)
    val rates by remember { dao.rates() }.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Настройки валют") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
            )
        },
    ) { padding ->
        val list = currencies?.inOrder() ?: return@Scaffold
        val main = list.main() ?: return@Scaffold
        val r = rates ?: return@Scaffold
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Главная валюта", style = MaterialTheme.typography.titleSmall)
            Hint("Под кружками — курс к ней; у пары без своего курса он считается через главную")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in list) {
                    FilterChip(
                        selected = c.id == main.id,
                        onClick = { scope.launch { dao.setMainCurrency(c.id) } },
                        label = { Text("${symbol(c.code)} ${c.code}") },
                    )
                }
            }

            Text("Порядок", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
            Hint("Так валюты идут на плашке «Баланс» и в окне «Валюты»")
            for ((i, c) in list.withIndex()) key(c.id) {
                fun move(to: Int) {
                    val ids = list.map { it.id }.toMutableList()
                    ids.add(to, ids.removeAt(i))
                    scope.launch { dao.setCurrencyOrder(ids) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(symbol(c.code), style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(40.dp))
                    Text("${c.code} · ${c.name}", modifier = Modifier.weight(1f))
                    IconButton(enabled = i > 0, onClick = { move(i - 1) }) { Icon(Icons.Filled.KeyboardArrowUp, "Выше: ${c.code}") }
                    IconButton(enabled = i < list.lastIndex, onClick = { move(i + 1) }) { Icon(Icons.Filled.KeyboardArrowDown, "Ниже: ${c.code}") }
                }
            }

            if (list.size > 1) {
                Text("Курсы", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                Hint("Курс пары работает в обе стороны. Пусто — курс через главную валюту")
                val pairs = list.flatMapIndexed { i, a -> list.drop(i + 1).map { b -> a to b } }
                // Пересобирается после сохранения (новые rates) и при смене состава валют.
                val form = remember(list.map { it.id }.toSet(), r) { RatesForm(pairs.map { (a, b) -> rateField(a, b, r, main.code) }) }
                RateRows(form, r, main.code)
                Button(
                    enabled = form.valid && form.changes().isNotEmpty(),
                    onClick = { scope.launch { dao.saveRates(form.changes()) } },
                    modifier = Modifier.align(Alignment.End),
                ) { Text("Сохранить курсы") }
            }
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Строка «название — сумма»: итог валюты ([total] — жирным) или счёт в нём. С копейками и при «Без копеек»: по списку сверяют сумму. */
@Composable
private fun BalanceRow(name: String, amount: Long, code: String, precision: Int, total: Boolean = false) {
    val style = if (total) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (total) 12.dp else 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(name, style = style, modifier = Modifier.weight(1f))
        Text(
            "${fmt(amount, precision, exact = true)} ${symbol(code)}", style = style, maxLines = 1,
            color = if (amount < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Кружок валюты: знак, под ним код и подпись [label]. */
@Composable
private fun Bubble(sign: String, code: String, label: String, clickLabel: String, onClick: () -> Unit) {
    Column(
        Modifier.width(80.dp).clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(softGradient(AccountColor)), contentAlignment = Alignment.Center) {
            Text(
                sign, color = onCircle(AccountColor), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, softWrap = false, modifier = Modifier.clearAndSetSemantics {},
            )
        }
        Text(code, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        if (label.isNotEmpty()) {
            Text(label, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Поля курсов пар: правка — [texts]; [changes] — только изменённые пары (пусто — курс убран). */
private class RatesForm(val fields: List<RateField>) {
    val texts = fields.map { it.text }.toMutableStateList()
    val valid get() = texts.all { parseRate(it) != null }
    fun changes(): List<CurrencyRate> = fields.indices.filter { texts[it].trim() != fields[it].text }
        .map { i -> CurrencyRate(fields[i].from.id, fields[i].to.id, parseRate(texts[i]) ?: 0L) }
}

/** Строки «1 € = [ … ] $»; пустое поле подсказывает курс через главную [main] или «нет курса». */
@Composable
private fun RateRows(form: RatesForm, rates: List<PairRate>, main: String) {
    for ((i, f) in form.fields.withIndex()) key(f.from.id, f.to.id) {
        // Подсказка — без своего курса пары: он сам и подменил бы «через главную».
        val others = rates.filterNot { setOf(it.fromCode, it.toCode) == setOf(f.from.code, f.to.code) }
        val hint = pairRatio(others, main, f.from.code, f.to.code)?.let { "≈ ${ratioText(it)}" } ?: "нет курса"
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("1 ${symbol(f.from.code)} =", style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(72.dp))
            OutlinedTextField(
                value = form.texts[i],
                onValueChange = { form.texts[i] = it },
                placeholder = { Text(hint) },
                singleLine = true,
                isError = parseRate(form.texts[i]) == null,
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
 * Конвертер окна «Валюты», по центру: две строки «сумма + валюта»; ввод в одну — пересчёт во второй
 * по курсам [rates] (пара, иначе через главную [main]). ⇅ — поменять валюты местами.
 */
@Composable
private fun Converter(codes: List<String>, main: String, rates: List<PairRate>, precisions: Map<String, Int>) {
    // Как у Google: сверху первая неглавная валюта («1 $ = … ₴»), снизу главная.
    var top by remember { mutableStateOf(codes.first { it != main }) }
    var bottom by remember { mutableStateOf(main) }
    var text by remember { mutableStateOf("1") }
    var editedTop by remember { mutableStateOf(true) } // в какую строку вводили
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
        Text("Конвертер", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 4.dp))
        line(top, if (editedTop) text else other, editedTop, { top = it }) { editedTop = true }
        IconButton(onClick = { val t = top; top = bottom; bottom = t }) { Icon(SwapVert, "Поменять валюты местами") }
        line(bottom, if (editedTop) other else text, !editedTop, { bottom = it }) { editedTop = false }
    }
}
