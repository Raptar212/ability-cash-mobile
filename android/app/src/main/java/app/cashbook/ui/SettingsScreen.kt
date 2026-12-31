package app.cashbook.ui

import android.Manifest
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import app.cashbook.data.AccountBalance
import app.cashbook.reminder.Reminder
import java.time.LocalTime

/**
 * Порядок счетов — в настройках телефона (SharedPreferences `accounts`, «3,1,7»), не в базе:
 * после импорта копии базы сбрасывается на «по имени» (решение владельца).
 */
object AccountOrder {
    private fun prefs(context: Context) = context.getSharedPreferences("accounts", Context.MODE_PRIVATE)

    fun load(context: Context): List<Long> =
        prefs(context).getString("order", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    fun save(context: Context, ids: List<Long>) {
        prefs(context).edit().putString("order", ids.joinToString(",")).apply()
    }

    /** [items] в порядке [order]; не упомянутые (новые) — в конце, в прежнем порядке (по имени). */
    fun <T> sort(items: List<T>, order: List<Long>, id: (T) -> Long): List<T> {
        val pos = order.withIndex().associate { (i, v) -> v to i }
        return items.sortedBy { pos[id(it)] ?: Int.MAX_VALUE } // сортировка устойчивая
    }
}

/** Счета в порядке пользователя: порядок читается при входе экрана в композицию. */
@Composable
fun List<AccountBalance>.inUserOrder(): List<AccountBalance> {
    val context = LocalContext.current
    val order = remember { AccountOrder.load(context) }
    return AccountOrder.sort(this, order) { it.accountId }
}

/** Пункт настроек: название, подпись (что внутри раздела) и действие. */
class SettingsItem(val title: String, val subtitle: String? = null, val onClick: () -> Unit)

/** Экран-список пунктов: сами настройки (вкладка, [onBack] null — без стрелки) и их разделы. */
@Composable
fun SettingsScreen(title: String, items: List<SettingsItem>, onBack: (() -> Unit)?) {
    SettingsScaffold(title, onBack) {
        LazyColumn(Modifier.fillMaxSize()) {
            // Пункты — одной плашкой, без линий между ними.
            itemsIndexed(items) { i, item ->
                ListItem(
                    headlineContent = { Text(item.title) },
                    supportingContent = item.subtitle?.let { { Text(it) } },
                    colors = plaqueListColors(),
                    modifier = Modifier.plaqueItem(first = i == 0, last = i == items.lastIndex).clickable(onClick = item.onClick),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScaffold(title: String, onBack: (() -> Unit)?, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { onBack?.let { IconButton(onClick = it) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } } },
                title = { Text(title) },
            )
        },
    ) { padding -> Column(Modifier.padding(padding)) { content() } }
}

/** Настройки → «Напоминание»: раз в день «Запишите свои траты за сегодня» в выбранное время. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    // Разрешение отозвали в настройках телефона — показываем «выключено», а не обещаем напоминание.
    var enabled by remember { mutableStateOf(Reminder.enabled(context) && Reminder.permitted(context)) }
    var time by remember { mutableStateOf(Reminder.time(context)) }
    var picking by remember { mutableStateOf(false) }
    fun save(on: Boolean, at: LocalTime) {
        enabled = on
        time = at
        Reminder.save(context, on, at)
    }
    // Android 13+: без разрешения уведомление не покажется — включаем только после «Разрешить».
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            save(true, time)
        } else {
            Toast.makeText(context, "Разрешите уведомления для Cashbook в настройках телефона", Toast.LENGTH_LONG).show()
        }
    }

    SettingsScaffold("Напоминание", onBack) {
        Section {
            ListItem(
                headlineContent = { Text("Напоминать каждый день") },
                supportingContent = { Text("«Запишите свои траты за сегодня»") },
                trailingContent = { Switch(checked = enabled, onCheckedChange = null) },
                colors = plaqueListColors(),
                modifier = Modifier.toggleable(value = enabled, role = Role.Switch) { on ->
                    if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Reminder.permitted(context)) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        save(on, time)
                    }
                },
            )
            ListItem(
                headlineContent = { Text("Время") },
                supportingContent = { Text("%02d:%02d".format(time.hour, time.minute)) },
                colors = plaqueListColors(),
                modifier = Modifier.clickable(enabled = enabled, onClickLabel = "Изменить время") { picking = true },
            )
        }
    }

    if (picking) {
        val state = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    picking = false
                    save(enabled, LocalTime.of(state.hour, state.minute))
                }) { Text("Готово") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Отмена") } },
            text = { TimePicker(state) },
        )
    }
}

/** Порядок списка стрелками ↑ ↓; [onOrder] — новый порядок целиком. Стоит в колонке вызывающего. */
@Composable
internal fun <T> OrderRows(items: List<T>, id: (T) -> Long, title: (T) -> String, onOrder: (List<Long>) -> Unit) {
    for ((i, item) in items.withIndex()) key(id(item)) {
        fun move(to: Int) {
            val ids = items.map(id).toMutableList()
            ids.add(to, ids.removeAt(i))
            onOrder(ids)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title(item), modifier = Modifier.weight(1f))
            IconButton(enabled = i > 0, onClick = { move(i - 1) }) { Icon(Icons.Filled.KeyboardArrowUp, "«${title(item)}» выше") }
            IconButton(enabled = i < items.lastIndex, onClick = { move(i + 1) }) { Icon(Icons.Filled.KeyboardArrowDown, "«${title(item)}» ниже") }
        }
    }
}
