package app.cashbook.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cashbook.data.CashDao
import app.cashbook.data.Category
import app.cashbook.data.CategoryKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Меню → «Статьи»: дерево статей вида [initialKind]. Тап — форма статьи ([CategoryEditScreen]).
 * Дерево на ПК (AbilityCash) правится отдельно: перенос операций ручной.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoriesScreen(dao: CashDao, initialKind: CategoryKind, onBack: () -> Unit) {
    val all by remember { dao.allCategories() }.collectAsState(initial = null)
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    var editId by rememberSaveable { mutableStateOf<Long?>(null) } // открытая форма статьи
    var adding by remember { mutableStateOf(false) } // новая верхняя статья
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    editId?.let { id ->
        BackHandler { editId = null }
        CategoryEditScreen(dao, id, onDone = { editId = null })
        return
    }

    fun run(block: suspend () -> Unit) = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "Не удалось: ${e.message}"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                title = { Text("Статьи") },
                actions = { IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Новая статья") } },
            )
        },
    ) { padding ->
        val cats = all ?: return@Scaffold
        val tree = cats.filter { it.kind == kind && it.parentId == null }.sortedWith(ByName)
            .flatMap { top -> listOf(top to 0) + descendants(cats, top.id).map { it.first to it.second + 1 } }
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(kind == CategoryKind.EXPENSE, { kind = CategoryKind.EXPENSE }, { Text("Расходы") })
                FilterChip(kind == CategoryKind.INCOME, { kind = CategoryKind.INCOME }, { Text("Доходы") })
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp, 4.dp)) }
            LazyColumn {
                itemsIndexed(tree, key = { _, it -> it.first.id }) { i, (c, depth) ->
                    // Иерархия без заливки: старшая статья — жирнее, подстатьи — с отступом и «›» перед именем
                    // (вложенность глубже — отступ больше). Заливка сплошь шла стеной, когда подстатей нет.
                    ListItem(
                        headlineContent = {
                            if (depth == 0) {
                                Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            } else {
                                Text("› ${c.name}", style = MaterialTheme.typography.bodyLarge)
                            }
                        },
                        // Иконка — у верхней статьи (её кружок на главном); подстатьи без неё.
                        leadingContent = categoryIcon(c.icon)?.takeIf { depth == 0 }?.let { { Icon(it, null) } },
                        colors = plaqueListColors(),
                        modifier = Modifier.plaqueItem(first = i == 0, last = i == tree.lastIndex)
                            .clickable { editId = c.id }.padding(start = (depth * 24).dp),
                    )
                }
            }
        }
    }

    if (adding) {
        NameDialog("Новая статья", "", onDismiss = { adding = false }) { n ->
            adding = false
            run { dao.insertCategory(Category(name = n, parentId = null, kind = kind)) }
        }
    }
}

/**
 * Форма статьи [categoryId], как форма счёта: название, комментарий, иконка (у верхней статьи —
 * её кружок на главном), «Сохранить»; подстатьи и «Добавить подстатью»; «Удалить» с подтверждением.
 * Удаляется только статья без операций (вместе с подстатьями) — иначе пропали бы суммы.
 * Закрывается [onDone]; после удаления — [onDeleted] (по умолчанию тот же [onDone]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryEditScreen(dao: CashDao, categoryId: Long, onDone: () -> Unit, onDeleted: () -> Unit = onDone) {
    val all by remember { dao.allCategories() }.collectAsState(initial = null)
    // Ввод — rememberSaveable: переживает поворот; заполняется из БД один раз.
    var loaded by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var comment by rememberSaveable { mutableStateOf("") }
    var icon by rememberSaveable { mutableStateOf<String?>(null) }
    var limitText by rememberSaveable { mutableStateOf("") }
    var limitCurrency by rememberSaveable { mutableStateOf(0L) }
    val currencies by remember { dao.currencies() }.collectAsState(initial = emptyList())
    var saving by remember { mutableStateOf(false) }
    var pickingIcon by rememberSaveable { mutableStateOf(false) }
    var addingSub by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val c = all?.firstOrNull { it.id == categoryId }

    LaunchedEffect(c != null) {
        if (c != null && !loaded) {
            val known = dao.currencies().first()
            val limit = dao.limits().first().firstOrNull { it.categoryId == c.id }
            val currency = known.firstOrNull { it.id == limit?.currencyId } ?: known.main()!!
            limitCurrency = currency.id
            limitText = limit?.let { limitInput(it.amount, currency.precision) }.orEmpty()
            name = c.name
            comment = c.comment
            icon = c.icon
            loaded = true
        }
    }

    /** Запись в БД; [then] — после успеха. Ошибка — текстом на форме, кнопки снова доступны. */
    fun write(block: suspend () -> Unit, then: () -> Unit = {}) {
        if (saving) return // повторный клик в том же кадре — без дубля
        saving = true
        scope.launch {
            try {
                block()
                error = null
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Не удалось: ${e.message}"
            } finally {
                saving = false
            }
        }
    }

    // Лимит — только у верхней статьи расхода.
    val limited = c != null && c.parentId == null && c.kind == CategoryKind.EXPENSE
    val valid = name.isNotBlank() &&
        (!limited || limitError(limitText, currencies.firstOrNull { it.id == limitCurrency }?.precision ?: 2) == null)

    fun save(c: Category) = write({
        dao.saveCategory(
            c.copy(name = name.trim(), comment = comment.trim(), icon = icon),
            if (limited) limitOf(c.id, limitCurrency, limitText) else null,
        )
    }, onDone)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                title = { Text("Статья") },
                // ✓ в шапке: сохранить, не листая до кнопки внизу.
                actions = {
                    if (c != null && loaded) {
                        IconButton(onClick = { save(c) }, enabled = !saving && valid) { Icon(Icons.Filled.Check, "Сохранить") }
                    }
                },
            )
        },
    ) { padding ->
        if (all == null) return@Scaffold
        if (c == null) { // удалена (здесь или на другом экране) — формы нет
            LaunchedEffect(Unit) { onDeleted() }
            return@Scaffold
        }
        if (!loaded) return@Scaffold
        val subs = descendants(all.orEmpty(), c.id)
        Column(
            Modifier.padding(padding).imePadding().padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (c.kind == CategoryKind.EXPENSE) "Расход" else "Доход",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Название") },
                isError = name.isBlank(),
                supportingText = if (name.isBlank()) { { Text("Название не может быть пустым") } } else null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = comment,
                onValueChange = { comment = it },
                label = { Text("Комментарий") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (limited) LimitFields(limitText, { limitText = it }, limitCurrency, { limitCurrency = it }, currencies)
            if (c.parentId == null) {
                val color = if (c.kind == CategoryKind.EXPENSE) ExpenseColor else IncomeColor
                // Только выбранная иконка (без неё — инициалы, как на главном); выбор — в [IconDialog].
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                        .clickable(role = Role.Button, onClickLabel = "Выбрать иконку") { pickingIcon = true }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
                        val image = categoryIcon(icon)
                        if (image != null) {
                            Icon(image, null, tint = onCircle(color), modifier = Modifier.size(26.dp))
                        } else {
                            val tops = all.orEmpty().filter { it.parentId == null && it.kind == c.kind }
                            val initials = circleInitials(tops.map { if (it.id == c.id) name else it.name })[tops.indexOf(c)]
                            Text(
                                initials, color = onCircle(color), style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.clearAndSetSemantics {}, // TalkBack: рядом «Без иконки»
                            )
                        }
                    }
                    Column {
                        Text("Иконка", style = MaterialTheme.typography.labelLarge)
                        Text(
                            icon?.let { CATEGORY_ICON_NAMES[ICON_ALIASES[it] ?: it] } ?: "Без иконки",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Button(
                onClick = { save(c) },
                enabled = !saving && valid,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Сохранить") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (subs.isNotEmpty()) {
                Text("Подстатьи", style = MaterialTheme.typography.labelLarge)
                Text(
                    subs.joinToString("\n") { (s, depth) -> "  ".repeat(depth) + "› " + s.name },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            OutlinedButton(onClick = { addingSub = true }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text("Добавить подстатью")
            }
            OutlinedButton(onClick = { confirmDelete = true }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text("Удалить")
            }
        }
    }

    if (pickingIcon && c != null) {
        IconDialog(
            selected = icon,
            color = if (c.kind == CategoryKind.EXPENSE) ExpenseColor else IncomeColor,
            onDismiss = { pickingIcon = false },
        ) {
            icon = it
            pickingIcon = false
        }
    }

    if (addingSub && c != null) {
        NameDialog("Подстатья в «${c.name}»", "", onDismiss = { addingSub = false }) { n ->
            addingSub = false
            write({ dao.insertCategory(Category(name = n, parentId = c.id, kind = c.kind)) })
        }
    }

    if (confirmDelete && c != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить «${c.name}»?") },
            text = { Text("Удаляется вместе с подстатьями. Статью с операциями не удалить — суммы пропали бы.") },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    // Успех закрывает форму сам: статья пропадает из allCategories → onDeleted.
                    write({
                        val ids = listOf(c.id) + descendants(dao.allCategories().first(), c.id).map { it.first.id }
                        val used = dao.countOperations(ids)
                        if (used > 0) {
                            throw IllegalStateException("в ней и подстатьях операций — $used")
                        }
                        dao.deleteCategories(ids)
                    })
                }) { Text("Удалить") }
            },
        )
    }
}

/** Окно выбора иконки статьи: тап по иконке — [onPick] с её slug, «Без иконки» — с null. */
@Composable
private fun IconDialog(selected: String?, color: Color, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    val current = ICON_ALIASES[selected] ?: selected // убранный дубликат — подсвечена замена
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Иконка") },
        text = {
            LazyVerticalGrid(
                GridCells.Adaptive(48.dp),
                state = rememberLazyGridState(CATEGORY_ICON_PATHS.keys.indexOf(current).coerceAtLeast(0)), // выбранная — сразу видна
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(CATEGORY_ICON_PATHS.keys.toList()) { slug ->
                    val isSelected = slug == current
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(48.dp)
                                .then(if (isSelected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                .clip(CircleShape).background(color)
                                // Переключатель: TalkBack говорит название, «выбрано» и что это выбор.
                                .selectable(isSelected, role = Role.RadioButton) { onPick(slug) }
                                .semantics { contentDescription = CATEGORY_ICON_NAMES[slug] ?: slug },
                            contentAlignment = Alignment.Center,
                        ) {
                            categoryIcon(slug)?.let { Icon(it, null, tint = onCircle(color), modifier = Modifier.size(26.dp)) }
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = { onPick(null) }) { Text("Без иконки") } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Диалог названия (статья): [onSave] получает название без пробелов по краям, пустое не сохраняется. */
@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable(title) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Название") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim()) }) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Меню → «Архив счетов»: архивные счета, «Вернуть» — снова активный. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivedAccountsScreen(dao: CashDao, onBack: () -> Unit) {
    val archived by remember { dao.archivedAccounts() }.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                title = { Text("Архив счетов") },
            )
        },
    ) { padding ->
        val list = archived ?: return@Scaffold
        if (list.isEmpty()) {
            Text("Архив пуст", Modifier.padding(padding).padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding)) {
            itemsIndexed(list, key = { _, a -> a.id }) { i, a ->
                ListItem(
                    headlineContent = { Text(a.name) },
                    supportingContent = a.comment.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                    trailingContent = {
                        TextButton(onClick = { scope.launch { dao.updateAccount(a.copy(archived = false)) } }) { Text("Вернуть") }
                    },
                    colors = plaqueListColors(),
                    modifier = Modifier.fillMaxWidth().plaqueItem(first = i == 0, last = i == list.lastIndex),
                )
            }
        }
    }
}
