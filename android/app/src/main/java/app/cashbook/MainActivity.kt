package app.cashbook

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.FileProvider
import app.cashbook.data.AppDatabase
import app.cashbook.data.AutoBackup
import app.cashbook.data.Backup
import app.cashbook.data.Operation
import app.cashbook.reminder.Reminder
import app.cashbook.ui.AccountEditScreen
import app.cashbook.ui.AppTheme
import app.cashbook.ui.BottomBar
import app.cashbook.ui.Tab
import app.cashbook.ui.AppSettingsScreen
import app.cashbook.ui.ReceiptScreen
import app.cashbook.ui.ReminderScreen
import app.cashbook.data.CategoryKind
import app.cashbook.ui.ArchivedAccountsScreen
import app.cashbook.ui.CashbookTheme
import app.cashbook.ui.CategoriesScreen
import app.cashbook.ui.CategoryEditScreen
import app.cashbook.ui.ChartsScreen
import app.cashbook.ui.CoinKeeperCsv
import app.cashbook.ui.EditOperationScreen
import app.cashbook.ui.DayStatsSheet
import app.cashbook.ui.HomeScreen
import app.cashbook.ui.Kopecks
import app.cashbook.ui.LimitView
import app.cashbook.ui.NO_ACCOUNTS
import app.cashbook.ui.OperationScreen
import app.cashbook.ui.RepeatOperationScreen
import app.cashbook.ui.usesAccount
import app.cashbook.ui.OperationsScreen
import app.cashbook.ui.OpsFilter
import app.cashbook.ui.Node
import app.cashbook.ui.NodeKind
import app.cashbook.ui.QuickExpenseScreen
import app.cashbook.ui.TransferTargetScreen
import app.cashbook.ui.SettingsItem
import app.cashbook.ui.SettingsScreen
import app.cashbook.ui.UpdatesScreen
import app.cashbook.update.InstallStatusReceiver
import app.cashbook.update.Outcome
import app.cashbook.update.SelfUpdate
import app.cashbook.update.Updates
import app.cashbook.ui.CURRENCY_TAB
import app.cashbook.ui.CurrencyScreen
import app.cashbook.widget.BalanceWidget
import app.cashbook.ui.decodeDrop
import app.cashbook.ui.encodeDrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.ui.unit.dp

/** Что вернёт «Отменить» в снекбаре: убрать только что добавленную операцию или вернуть удалённую. */
private sealed interface Undo {
    val text: String
    class Added(val ids: List<Long>, override val text: String) : Undo
    class Deleted(val op: Operation, override val text: String) : Undo
}

/** «31.12.2026 14:05» — когда данные заменили (время файла [previous]). */
private fun replacedAt(previous: File): String =
    Instant.ofEpochMilli(previous.lastModified()).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))

/** Ключ сохранённого состояния экрана «Аналитика» в `SaveableStateHolder`. */
private const val CHARTS_KEY = "charts"

/** Ключ [MainActivity.draft] в сохранённом состоянии. */
private const val DRAFT_KEY = "draft"

class MainActivity : ComponentActivity() {
    /** Открыт главный экран без диалогов — только отсюда обновление ставится молча (несохранённое не пропадёт). */
    @Volatile private var onHome = false

    /** Растёт при возврате в приложение: подпись «Автокопия» перечитывается после фоновой копии, главная берёт новый день. */
    private val resumes = mutableStateOf(0)

    /** В форме операции или чека есть незаписанное: виджет к нему возвращает, а не начинает новый ввод. */
    internal var draft = false

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(DRAFT_KEY, draft) // после выгрузки из памяти onNewIntent приходит раньше, чем соберётся форма
    }

    /** «+» или «Чек» на виджете, когда приложение уже открыто; ярлык и напоминание просто показывают экран. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.hasExtra(BalanceWidget.EXTRA_ADD_ACCOUNT) && !intent.hasExtra(BalanceWidget.EXTRA_RECEIPT)) return
        if (draft) {
            Toast.makeText(this, "Сначала запишите или закройте этот ввод", Toast.LENGTH_LONG).show()
        } else {
            // Терять нечего — чистый запуск: ввод не ложится поверх открытого раздела.
            startActivity(
                Intent(this, MainActivity::class.java).putExtras(intent)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        resumes.value++
        SelfUpdate.onScreen = true
        SelfUpdate.ownActivity = false // вернулись из своего выбора файла
        InstallStatusReceiver.showConfirm(this) // окно «Обновить?», пришедшее, пока были в фоне
    }

    override fun onPause() {
        SelfUpdate.onScreen = false
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        AutoBackup.runIfDue(this) // не чаще раза в сутки, в фоне
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        SelfUpdate.commitIfIdle(this, onHome)
    }

    override fun onDestroy() {
        if (isFinishing) SelfUpdate.commitIfIdle(this, onHome)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // До первого кадра — как в системе; дальше стиль баров задаёт выбранная тема (LaunchedEffect ниже).
        val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        super.onCreate(savedInstanceState)
        draft = savedInstanceState?.getBoolean(DRAFT_KEY) ?: false
        Kopecks.load(this)
        LimitView.load(this)
        Reminder.schedule(this) // будильник мог пропасть (принудительная остановка) — ставим заново
        setContent {
            // Тема из настроек; значки статус-бара — по ней, а не по системе.
            var theme by remember { mutableStateOf(AppTheme.load(this)) }
            val dark = theme.isDark()
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            CashbookTheme(dark) {
                // Навигация состоянием (переживает поворот): форма счёта (0 — новый) или ввод операции.
                var editing by rememberSaveable { mutableStateOf<Long?>(null) }
                var drop by rememberSaveable { mutableStateOf<String?>(null) }
                // Лента операций: месяц «2026-11» (null — лента закрыта) и правка операции по id.
                // Месяц и прокрутка здесь, а не в ленте: возврат из правки — на то же место.
                var listMonth by rememberSaveable { mutableStateOf<String?>(null) }
                var editOp by rememberSaveable { mutableStateOf<Long?>(null) }
                // «Чек»: покупка по нескольким статьям; сразу открыт при запуске кнопкой «Чек» на виджете.
                var receipt by rememberSaveable {
                    mutableStateOf(savedInstanceState == null && intent.getBooleanExtra(BalanceWidget.EXTRA_RECEIPT, false))
                }
                var repeatOp by rememberSaveable { mutableStateOf<Long?>(null) } // «Повторить сегодня»: образец
                // Поиск в общей ленте: null — закрыт, "" — открыт и пуст. Здесь, чтобы пережить правку операции.
                var search by rememberSaveable { mutableStateOf<String?>(null) }
                // Лента одного счёта / одной статьи расхода (тап по кружку); оба null — все операции.
                var listAccount by rememberSaveable { mutableStateOf<Long?>(null) }
                var listCategory by rememberSaveable { mutableStateOf<Long?>(null) }
                // Окно «Статистика за день» (epochDay): здесь, а не в HomeScreen — после правки операции оно снова открыто.
                var dayStats by rememberSaveable { mutableStateOf<Long?>(null) }
                var dayStatsTab by rememberSaveable { mutableStateOf(0) }
                var charts by rememberSaveable { mutableStateOf(false) }
                // Состояние аналитики (период, статья, открытое окно) переживает уход на правку операции;
                // уход с вкладки его сбрасывает — как было, когда экран просто выходил из композиции.
                val chartsState = rememberSaveableStateHolder()
                // Введённое в форме операции переживает ✎ — форму статьи поверх неё; форму закрыли — забывается.
                val formState = rememberSaveableStateHolder()
                val formKey = drop?.let { "drop:$it" } ?: repeatOp?.let { "repeat:$it" } ?: editOp?.let { "edit:$it" }
                DisposableEffect(formKey) { onDispose { formKey?.let(formState::removeState) } }
                // Окно «Валюты и калькулятор» с плашки «Баланс»: "main" — само окно, "settings" — его ⚙.
                var currencyScreen by rememberSaveable { mutableStateOf<String?>(null) }
                var categoriesKind by rememberSaveable { mutableStateOf<CategoryKind?>(null) } // экран «Статьи»
                var editCategory by rememberSaveable { mutableStateOf<Long?>(null) } // форма статьи (✎ в её ленте)
                var archive by rememberSaveable { mutableStateOf(false) }
                var updatesScreen by rememberSaveable { mutableStateOf(false) }
                // Настройки — вкладка; пункты открываются поверх, «Назад» возвращает в настройки.
                var settings by rememberSaveable { mutableStateOf(false) }
                var section by rememberSaveable { mutableStateOf<String?>(null) } // раздел настроек
                var updateOutcome by remember { mutableStateOf<Outcome?>(null) } // диалог проверки/установки
                var checking by remember { mutableStateOf(false) }
                // «+» на виджете: id счёта — выбор статьи для нового расхода (только при запуске с виджета).
                var quickAdd by rememberSaveable {
                    mutableStateOf(
                        intent.getLongExtra(BalanceWidget.EXTRA_ADD_ACCOUNT, 0L).takeIf { it > 0 && savedInstanceState == null },
                    )
                }
                var transferFrom by rememberSaveable { mutableStateOf<Long?>(null) } // «→» в ленте счёта: выбор получателя
                val listState = rememberLazyListState()
                var confirmImport by rememberSaveable { mutableStateOf(false) }
                var importName by rememberSaveable { mutableStateOf("import.db") }
                val importFile = File(cacheDir, importName) // проверенная копия, о которой спрашиваем
                // Вопрос о замене — про возврат прежних данных: когда их заменили; null — про файл импорта.
                var revertFrom by rememberSaveable { mutableStateOf<String?>(null) }
                var preparing by remember { mutableStateOf(false) } // копия готовится — вторая не начинается
                var restoring by rememberSaveable { mutableStateOf(false) }
                // dao берётся заново после восстановления: прежний экземпляр Room мог быть закрыт reset().
                val dao = remember(restoring) { AppDatabase.get(this@MainActivity).dao() }
                val scope = rememberCoroutineScope()
                // «Расход 120 ₴ · Отменить» после записи новой операции: id и текст.
                val snackbar = remember { SnackbarHostState() }
                var undo by remember { mutableStateOf<Undo?>(null) }
                var autoTick by remember { mutableStateOf(0) } // подпись «Автокопия» перечитать
                var autoDialog by remember { mutableStateOf(false) }
                var shareDialog by remember { mutableStateOf(false) }
                var pulse by remember { mutableStateOf<Set<Node>>(emptySet()) } // кружки только что записанной операции
                LaunchedEffect(undo, dao) { // dao — новый после восстановления копии
                    val action = undo ?: return@LaunchedEffect
                    val result = snackbar.showSnackbar(action.text, actionLabel = "Отменить", duration = SnackbarDuration.Short)
                    if (result == SnackbarResult.ActionPerformed) {
                        when (action) {
                            is Undo.Added -> {
                                pulse = emptySet()
                                dao.deleteOperations(action.ids)
                            }
                            // Тот же id, позиция и createdAt — операция встаёт на прежнее место ленты.
                            is Undo.Deleted -> try {
                                dao.insertOperation(action.op)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Toast.makeText(this@MainActivity, "Не удалось вернуть операцию: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    undo = null
                }

                DisposableEffect(Unit) {
                    val stop = AutoBackup.observe(this@MainActivity) { autoTick++ }
                    onDispose { stop() }
                }
                LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { Backup.recover(this@MainActivity) } } } // замену мог оборвать убитый процесс; сбой — повторит следующий запуск

                /** Форма ушла под форму статьи (✎) — её незаписанное никуда не делось. */
                fun formDraft(dirty: Boolean) {
                    if (editCategory == null) draft = dirty
                }

                fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

                /** Новая операция (или весь чек) записана: «Отменить», пульс кружков, лента наверх. */
                fun saved(nodes: Set<Node>, ids: List<Long>, text: String) {
                    undo = Undo.Added(ids, text)
                    pulse = nodes
                    listState.requestScrollToItem(0) // новая операция — наверху ленты, иначе кажется, что не добавилась
                }

                /** Копия в папку автокопии прямо сейчас; результат — тостом, подпись в «Данных» обновляется. */
                fun autoNow() = scope.launch {
                    val error = withContext(Dispatchers.IO) { AutoBackup.run(this@MainActivity, force = true) }
                    autoTick++
                    toast(error?.let { "Автокопия: $it" } ?: "Копия базы сохранена")
                }

                /** Работа с файлами — вне главного потока; ошибка — сообщение, не крэш. */
                fun io(block: suspend () -> String?) = scope.launch {
                    val message = try {
                        withContext(Dispatchers.IO) { block() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        "Ошибка: ${e.message}"
                    }
                    message?.let(::toast)
                }

                val exporter = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/octet-stream"),
                ) { uri ->
                    if (uri != null) io {
                        Backup.export(this, AppDatabase.get(this)) {
                            contentResolver.openOutputStream(uri) ?: error("Не открыть файл для записи")
                        }
                        "Копия базы сохранена"
                    }
                }
                /** Копия базы — в системное меню «Поделиться»: почта, мессенджеры, облако. */
                fun share() = io {
                    val file = Backup.shareCopy(this, "cashbook-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))}.db")
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(this, "$packageName.share", file))
                        .putExtra(Intent.EXTRA_SUBJECT, file.name)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    withContext(Dispatchers.Main) {
                        SelfUpdate.ownActivity = true // отправка — не уход из приложения: обновление не ставится поверх
                        startActivity(Intent.createChooser(send, "Поделиться копией"))
                    }
                    null
                }
                val csvExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
                    if (uri != null) io {
                        val ops = dao.allOperations()
                        val csv = CoinKeeperCsv.write(ops, dao.allAccounts().first(), dao.currencies().first(), dao.allCategories().first())
                        val out = contentResolver.openOutputStream(uri) ?: error("Не открыть файл для записи")
                        out.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                        "CSV сохранён: операций ${ops.size}"
                    }
                }
                val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                    if (uri != null) {
                        try {
                            contentResolver.takePersistableUriPermission(
                                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                            )
                            AutoBackup.enable(this, uri)
                            autoNow()
                        } catch (e: SecurityException) {
                            toast("Папка не дала постоянного доступа: ${e.message}")
                        }
                    }
                }
                /**
                 * Копия для замены базы: скопировать [source], проверить, спросить. Общий путь импорта и возврата прежних
                 * данных ([revertAt] — когда их заменили). По одной за раз и каждая в своём файле: спросили про одну —
                 * заменится именно она, даже если прежний экран (поворот) ещё дописывает свою.
                 */
                fun prepare(revertAt: String?, source: () -> InputStream) {
                    if (preparing || confirmImport || restoring) return toast("Подождите: другая копия ещё не обработана")
                    preparing = true
                    io {
                        val file = File(cacheDir, "import-${System.nanoTime()}.db")
                        try {
                            cacheDir.listFiles { f -> f.name.startsWith("import") }?.forEach { it.delete() } // остатки оборванных попыток
                            source().use { Backup.receive(it, file) }
                            val problem = Backup.check(file, Backup.identityHash(AppDatabase.get(this)))
                            if (problem == null) {
                                importName = file.name
                                revertFrom = revertAt
                                confirmImport = true
                            } else {
                                Backup.discard(file)
                            }
                            problem
                        } catch (e: Exception) {
                            Backup.discard(file) // копия данных не остаётся в кэше
                            throw e
                        } finally {
                            preparing = false
                        }
                    }
                }

                val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) prepare(null) { contentResolver.openInputStream(uri) ?: error("Не открыть файл") }
                }

                val accountId = editing
                val operation = drop
                val opId = editOp
                val month = listMonth
                // Экран «Обновления» несохранённого ввода не держит — с него «Обновить» ставит сразу.
                val home = !restoring && quickAdd == null && transferFrom == null && categoriesKind == null && !archive &&
                    currencyScreen == null && section != "app" && // там — неприменённые изменения
                    accountId == null && editCategory == null && operation == null && opId == null && repeatOp == null && !receipt && !charts && month == null
                // Остальные настройки тоже без несохранённого ввода — флаг settings
                // сюда не входит: иначе «Обновить» на экране «Обновления» (открыт из настроек) не ставил бы сразу.
                SideEffect { onHome = home && !confirmImport && updateOutcome == null }

                fun checkUpdates(manual: Boolean) = scope.launch {
                    if (manual) checking = true
                    try {
                        Updates.check(this@MainActivity, manual) { onHome }?.let { updateOutcome = it }
                    } finally {
                        checking = false
                    }
                }
                LaunchedEffect(Unit) { checkUpdates(manual = false) } // не чаще раза в день — решает Updates

                // Нижняя панель — на корне вкладки и на лентах с главной (за день, счёта, статьи — подсвечена «Главная»);
                // формы и разделы настроек — без неё.
                val overlay = restoring || quickAdd != null || transferFrom != null || categoriesKind != null || archive ||
                    updatesScreen || currencyScreen != null || accountId != null || editCategory != null ||
                    operation != null || repeatOp != null || opId != null || receipt
                val allOps = listAccount == null && listCategory == null
                val tab = when {
                    overlay -> null
                    charts -> Tab.ANALYTICS
                    month != null -> if (allOps) Tab.HISTORY else Tab.HOME
                    settings -> if (section == null) Tab.SETTINGS else null
                    else -> Tab.HOME
                }

                fun go(to: Tab) {
                    charts = to == Tab.ANALYTICS
                    if (to != Tab.ANALYTICS) chartsState.removeState(CHARTS_KEY)
                    settings = to == Tab.SETTINGS
                    section = null
                    search = null
                    listAccount = null
                    listCategory = null
                    listMonth = if (to == Tab.HISTORY) YearMonth.now().toString() else null
                    if (to == Tab.HISTORY) listState.requestScrollToItem(0)
                }

                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).then(if (tab != null) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
                        when {
                            restoring -> {
                                // Экраны с базой ушли из композиции — их запросы остановлены; меняем файл.
                                // Флаг не сбрасываем до пересоздания: старые экраны со старым dao не
                                // всплывают. В новой Activity restore() найдёт, что файла уже нет, и
                                // вернёт false — тогда показываем главный экран.
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Восстанавливаю копию…") }
                                LaunchedEffect(Unit) {
                                    // null — файла импорта нет (восстановление уже прошло): просто вернуться.
                                    val outcome: String? = try {
                                        val done = withContext(Dispatchers.IO) { Backup.restore(this@MainActivity, importFile) }
                                        if (done) "Данные восстановлены из копии" else null
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        // move — последний шаг: при любой ошибке рабочая база не изменена.
                                        withContext(Dispatchers.IO) { Backup.discard(importFile) }
                                        "Не удалось восстановить: ${e.message}. Данные на телефоне не изменены"
                                    }
                                    if (outcome != null) {
                                        toast(outcome)
                                        recreate() // база могла быть закрыта — экраны откроют её заново
                                    } else {
                                        restoring = false
                                    }
                                }
                            }
                            quickAdd != null -> {
                                BackHandler { quickAdd = null }
                                QuickExpenseScreen(
                                    dao,
                                    quickAdd!!,
                                    onPick = { account, category ->
                                        drop = encodeDrop(Node(NodeKind.ACCOUNT, account), Node(NodeKind.EXPENSE, category))
                                        quickAdd = null
                                    },
                                    onBack = { quickAdd = null },
                                )
                            }
                            transferFrom != null -> {
                                val fromId = transferFrom!!
                                BackHandler { transferFrom = null }
                                TransferTargetScreen(
                                    dao,
                                    fromId,
                                    onPick = { to ->
                                        drop = encodeDrop(Node(NodeKind.ACCOUNT, fromId), Node(NodeKind.ACCOUNT, to))
                                        transferFrom = null
                                    },
                                    onBack = { transferFrom = null },
                                )
                            }
                            categoriesKind != null -> {
                                BackHandler { categoriesKind = null }
                                CategoriesScreen(dao, categoriesKind!!, onBack = { categoriesKind = null })
                            }
                            archive -> {
                                BackHandler { archive = false }
                                ArchivedAccountsScreen(dao, onBack = { archive = false })
                            }
                            updatesScreen -> {
                                BackHandler { updatesScreen = false }
                                UpdatesScreen(checking, onCheck = { checkUpdates(manual = true) }, onBack = { updatesScreen = false })
                            }
                            currencyScreen == "settings" -> {
                                AppSettingsScreen(
                                    dao,
                                    today = remember(resumes.value) { LocalDate.now().toEpochDay() },
                                    onTheme = { theme = it },
                                    onBack = { currencyScreen = "main" },
                                    startTab = CURRENCY_TAB,
                                )
                            }
                            currencyScreen != null -> {
                                BackHandler { currencyScreen = null }
                                CurrencyScreen(dao, onBack = { currencyScreen = null }, onSettings = { currencyScreen = "settings" })
                            }
                            accountId != null -> {
                                BackHandler { editing = null }
                                AccountEditScreen(dao, accountId, onDone = { editing = null })
                            }
                            editCategory != null -> {
                                BackHandler { editCategory = null }
                                CategoryEditScreen(
                                    dao,
                                    editCategory!!,
                                    onDone = { editCategory = null },
                                    // Удалена — её лента пуста и не нужна, форма операции на ней тоже: назад на главный.
                                    onDeleted = {
                                        draft = false
                                        editCategory = null
                                        drop = null
                                        editOp = null
                                        repeatOp = null
                                        listCategory = null
                                        listAccount = null // путь «лента счёта → + → форма → ✎»: не оставить чужой фильтр
                                        search = null
                                        listMonth = null
                                    },
                                )
                            }
                            operation != null -> {
                                BackHandler { drop = null }
                                val (from, to) = decodeDrop(operation)
                                formState.SaveableStateProvider(formKey!!) {
                                    OperationScreen(
                                        dao, from, to, onDone = { drop = null }, onSaved = { id, text -> saved(setOf(from, to), listOf(id), text) },
                                        onEditCategory = { editCategory = it }, onDraft = ::formDraft,
                                    )
                                }
                            }
                            repeatOp != null -> {
                                BackHandler { repeatOp = null }
                                formState.SaveableStateProvider(formKey!!) {
                                    RepeatOperationScreen(
                                        dao, repeatOp!!, onDone = { repeatOp = null }, onSaved = { id, text, from, to -> saved(setOf(from, to), listOf(id), text) },
                                        onEditCategory = { editCategory = it }, onDraft = ::formDraft,
                                    )
                                }
                            }
                            opId != null -> {
                                BackHandler { editOp = null }
                                formState.SaveableStateProvider(formKey!!) {
                                    EditOperationScreen(
                                        dao,
                                        opId,
                                        onDone = { editOp = null },
                                        onRepeat = { op ->
                                            scope.launch {
                                                // Новый ввод — только по активным счетам.
                                                val archived = dao.archivedAccounts().first().map { it.id }.toSet()
                                                if (usesAccount(op, archived)) {
                                                    toast("Счёт операции в архиве — повторить нельзя")
                                                } else {
                                                    editOp = null
                                                    repeatOp = op.id
                                                }
                                            }
                                        },
                                        onDeleted = { op, text -> undo = Undo.Deleted(op, "Удалено: $text") },
                                        onEditCategory = { editCategory = it },
                                        onDraft = ::formDraft,
                                    )
                                }
                            }
                            receipt -> ReceiptScreen(
                                dao, onDone = { receipt = false }, onSaved = { ids, nodes, text -> saved(nodes, ids, text) }, onDraft = ::formDraft,
                            )
                            charts -> {
                                BackHandler {
                                    charts = false
                                    chartsState.removeState(CHARTS_KEY)
                                }
                                chartsState.SaveableStateProvider(CHARTS_KEY) { ChartsScreen(dao, onOpen = { editOp = it }) }
                            }
                            month != null -> {
                                fun close() {
                                    search = null
                                    listMonth = null
                                    listAccount = null
                                    listCategory = null
                                }
                                BackHandler { if (search != null) search = null else close() }
                                val acc = listAccount
                                val cat = listCategory
                                OperationsScreen(
                                    dao,
                                    YearMonth.parse(month),
                                    listState,
                                    onMonth = { listMonth = it.toString() },
                                    onOpen = { editOp = it },
                                    onBack = if (allOps) null else ({ close() }),
                                    filter = when {
                                        acc != null -> OpsFilter.Account(acc)
                                        cat != null -> OpsFilter.Category(cat)
                                        else -> OpsFilter.All
                                    },
                                    // «+» на счёте — выбор статьи расхода, как с виджета.
                                    onAdd = when {
                                        acc != null -> { { quickAdd = acc } }
                                        // На статье — операция со счётом последней такой (нет — первый счёт); доход — на счёт.
                                        cat != null -> { {
                                            scope.launch {
                                                val income = dao.allCategories().first().firstOrNull { it.id == cat }?.kind == CategoryKind.INCOME
                                                val account = dao.lastAccount(!income) ?: dao.balances().first().firstOrNull()?.accountId
                                                if (account == null) {
                                                    toast(NO_ACCOUNTS)
                                                } else {
                                                    drop = if (income) {
                                                        encodeDrop(Node(NodeKind.INCOME, cat), Node(NodeKind.ACCOUNT, account))
                                                    } else {
                                                        encodeDrop(Node(NodeKind.ACCOUNT, account), Node(NodeKind.EXPENSE, cat))
                                                    }
                                                }
                                            }
                                        } }
                                        else -> null
                                    },
                                    // ✎ на счёте — форма счёта, на статье — форма статьи.
                                    onEdit = acc?.let { { editing = it } } ?: cat?.let { { editCategory = it } },
                                    onTransfer = acc?.let { { transferFrom = it } },
                                    search = search,
                                    onSearch = { search = it },
                                )
                            }
                            settings -> {
                                // Раздел открыт поверх списка разделов: «Назад» — в список, оттуда — на главный.
                                BackHandler { if (section != null) section = null else settings = false }
                                val back = { section = null }
                                when (section) {
                                    "app" -> AppSettingsScreen(
                                        dao,
                                        today = remember(resumes.value) { LocalDate.now().toEpochDay() },
                                        onTheme = { theme = it },
                                        onBack = back,
                                    )
                                    "reminder" -> ReminderScreen(onBack = back)
                                    "accounting" -> SettingsScreen(
                                        "Учёт",
                                        listOf(
                                            SettingsItem("Статьи") { categoriesKind = CategoryKind.EXPENSE },
                                            SettingsItem("Архив счетов") { archive = true },
                                        ),
                                        onBack = back,
                                    )
                                    "data" -> SettingsScreen(
                                        "Данные",
                                        listOfNotNull(
                                            // Свой выбор файла — не уход из приложения: обновление не ставится поверх него.
                                            SettingsItem("Экспорт копии базы") {
                                                SelfUpdate.ownActivity = true
                                                exporter.launch("cashbook-${LocalDate.now()}.db")
                                            },
                                            SettingsItem("Поделиться копией базы", "Отправить файл почтой, в мессенджер или облако") { shareDialog = true },
                                            SettingsItem("Импорт копии базы") {
                                                SelfUpdate.ownActivity = true
                                                importer.launch(arrayOf("*/*"))
                                            },
                                            Backup.previous(this@MainActivity)?.let { previous ->
                                                SettingsItem("Вернуть прежние данные", "Какими были до замены ${replacedAt(previous)}") {
                                                    prepare(replacedAt(previous)) { previous.inputStream() }
                                                }
                                            },
                                            SettingsItem("Автокопия", (autoTick + resumes.value).let {
                                                listOfNotNull(AutoBackup.status(this@MainActivity), AutoBackup.path(this@MainActivity)?.let { p -> "Папка: $p" }).joinToString("\n")
                                            }) {
                                                autoDialog = true // и первый выбор папки — с предупреждением
                                            },
                                            SettingsItem(
                                                "Папка приложения",
                                                "$dataDir\nБаза: ${getDatabasePath(AppDatabase.NAME).relativeTo(dataDir)}. Другим приложениям папка закрыта; нажмите, чтобы скопировать путь",
                                            ) {
                                                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Cashbook", dataDir.path))
                                                if (Build.VERSION.SDK_INT < 33) toast("Путь скопирован") // новее — система сообщает сама
                                            },
                                            if (CoinKeeperCsv.ENABLED) SettingsItem("Экспорт CSV (CoinKeeper)") {
                                                SelfUpdate.ownActivity = true
                                                csvExporter.launch("coinkeeper-${LocalDate.now()}.csv")
                                            } else null,
                                        ),
                                        onBack = back,
                                    )
                                    else -> SettingsScreen(
                                        "Настройки",
                                        listOf(
                                            SettingsItem("Настройка приложения", "Вид, счета, валюты, лимиты и виджет") { section = "app" },
                                            SettingsItem("Учёт", "Статьи и архив счетов") { section = "accounting" },
                                            SettingsItem(
                                                "Напоминание",
                                                Reminder.time(this@MainActivity).takeIf { Reminder.enabled(this@MainActivity) && Reminder.permitted(this@MainActivity) }
                                                    ?.let { "Каждый день в %02d:%02d".format(it.hour, it.minute) } ?: "Выключено",
                                            ) { section = "reminder" },
                                            SettingsItem("Данные", if (CoinKeeperCsv.ENABLED) "Копия базы, экспорт CSV" else "Копия базы") { section = "data" },
                                            SettingsItem("Обновления", "Версия ${Updates.current(this@MainActivity)}") { updatesScreen = true },
                                        ),
                                        onBack = null,
                                    )
                                }
                            }
                            else -> {
                                HomeScreen(
                                    dao,
                                    today = remember(resumes.value) { LocalDate.now().toEpochDay() },
                                    onAccount = {
                                        listAccount = it
                                        listMonth = YearMonth.now().toString()
                                        listState.requestScrollToItem(0)
                                    },
                                    onCategoryFeed = {
                                        listCategory = it
                                        listMonth = YearMonth.now().toString()
                                        listState.requestScrollToItem(0)
                                    },
                                    onNewAccount = { editing = 0L },
                                    onReceipt = { receipt = true },
                                    onDrop = { from, to -> drop = encodeDrop(from, to) },
                                    onToday = { day ->
                                        dayStats = day
                                        dayStatsTab = 0
                                    },
                                    onCurrencies = { currencyScreen = "main" },
                                    backupError = remember(autoTick, resumes.value) { AutoBackup.error(this@MainActivity) },
                                    onBackupError = {
                                        go(Tab.SETTINGS)
                                        section = "data"
                                    },
                                    pulse = pulse,
                                    onPulsed = { pulse = emptySet() },
                                )
                                dayStats?.let { day ->
                                    DayStatsSheet(
                                        dao, day, dayStatsTab, onTab = { dayStatsTab = it },
                                        onOpen = { editOp = it }, onDismiss = { dayStats = null },
                                    )
                                }
                            }
                        }
                    }
                    if (tab != null) BottomBar(tab, ::go)
                }

                // Над нижней панелью, если она есть (80 dp — высота NavigationBar).
                Box(
                    Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = if (tab != null) 80.dp else 0.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    SnackbarHost(snackbar)
                }

                when (val o = updateOutcome) {
                    null -> Unit
                    is Outcome.Available -> AlertDialog(
                        onDismissRequest = { updateOutcome = null },
                        title = { Text("Доступна версия ${o.release.version}") },
                        text = {
                            Text(
                                "Установлена ${o.current}. «Обновить» скачает новую версию и установит её; приложение " +
                                    "закроется на несколько секунд. Данные сохранятся.",
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                updateOutcome = null
                                if (SelfUpdate.canInstall(this@MainActivity)) toast("Загружаю обновление…")
                                scope.launch { Updates.install(this@MainActivity, o.release) { onHome }?.let { updateOutcome = it } }
                            }) { Text("Обновить") }
                        },
                        dismissButton = { TextButton(onClick = { updateOutcome = null }) { Text("Позже") } },
                    )
                    is Outcome.NeedPermission -> AlertDialog(
                        onDismissRequest = { updateOutcome = null },
                        title = { Text("Нужно разрешение") },
                        text = {
                            Text(
                                "Чтобы приложение само ставило свои обновления, включите для него «Установку " +
                                    "неизвестных приложений» (один раз). Потом снова «Настройки» → «Обновления» → «Проверить сейчас».",
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                updateOutcome = null
                                SelfUpdate.askPermission(this@MainActivity)
                            }) { Text("Открыть настройки") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                updateOutcome = null
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(o.release.url)))
                            }) { Text("Через браузер") }
                        },
                    )
                    is Outcome.Message -> AlertDialog(
                        onDismissRequest = { updateOutcome = null },
                        title = { Text(o.title) },
                        text = { Text(o.text) },
                        confirmButton = { TextButton(onClick = { updateOutcome = null }) { Text("OK") } },
                    )
                }

                if (autoDialog) {
                    val enabled = AutoBackup.folder(this) != null
                    AlertDialog(
                        onDismissRequest = { autoDialog = false },
                        title = { Text("Автокопия") },
                        text = {
                            Text(
                                "Раз в сутки при выходе из приложения копия базы пишется в выбранную папку; хранятся 7 последних. " +
                                    "Копия не зашифрована: выбирайте личную папку — в общую папку или облако данные уйдут вместе с ней.",
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                autoDialog = false
                                if (enabled) {
                                    autoNow()
                                } else {
                                    SelfUpdate.ownActivity = true
                                    folderPicker.launch(null)
                                }
                            }) { Text(if (enabled) "Сделать сейчас" else "Выбрать папку") }
                        },
                        dismissButton = {
                            if (enabled) {
                                Row {
                                    TextButton(onClick = {
                                        autoDialog = false
                                        SelfUpdate.ownActivity = true
                                        folderPicker.launch(null)
                                    }) { Text("Сменить папку") }
                                    TextButton(onClick = {
                                        autoDialog = false
                                        AutoBackup.disable(this@MainActivity)
                                        autoTick++
                                    }) { Text("Выключить") }
                                }
                            } else {
                                TextButton(onClick = { autoDialog = false }) { Text("Отмена") }
                            }
                        },
                    )
                }

                if (shareDialog) {
                    AlertDialog(
                        onDismissRequest = { shareDialog = false },
                        title = { Text("Поделиться копией базы?") },
                        text = {
                            Text(
                                "В файле все ваши счета и операции, он не зашифрован: получатель сможет их увидеть. " +
                                    "Открыть файл можно в Cashbook: «Настройки» → «Данные» → «Импорт копии базы».",
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                shareDialog = false
                                share()
                            }) { Text("Поделиться") }
                        },
                        dismissButton = { TextButton(onClick = { shareDialog = false }) { Text("Отмена") } },
                    )
                }

                if (confirmImport) {
                    AlertDialog(
                        onDismissRequest = {
                            confirmImport = false
                            Backup.discard(importFile)
                        },
                        title = { Text(if (revertFrom != null) "Вернуть прежние данные?" else "Заменить данные?") },
                        text = {
                            Text(
                                (
                                    revertFrom?.let { "Все счета и операции станут такими, какими были до замены $it. Записанное после неё уйдёт. " }
                                        ?: "Все счета и операции на телефоне заменятся данными из файла. "
                                    ) + "Текущие данные сохранятся: их вернёт пункт «Вернуть прежние данные».",
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmImport = false
                                editing = null
                                drop = null
                                undo = null // «Отменить» не должно вставлять в чужую, восстановленную базу
                                restoring = true
                            }) { Text(if (revertFrom != null) "Вернуть" else "Заменить") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                confirmImport = false
                                Backup.discard(importFile) // копия финансовых данных не лежит в кэше
                            }) { Text("Отмена") }
                        },
                    )
                }
            }
        }
    }
}
