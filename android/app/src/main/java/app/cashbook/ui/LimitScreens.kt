package app.cashbook.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.cashbook.data.Currency

/**
 * Показ лимитов на главной (Настройки → Настройка приложения → Лимиты): ободок со значком «!» и цифры под кружком.
 * Хранится в SharedPreferences `app`; поля — состояние Compose, главная перерисовывается сразу.
 */
object LimitView {
    var ring by mutableStateOf(true)
        private set
    var digits by mutableStateOf(true)
        private set

    private fun prefs(context: Context) = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun load(context: Context) {
        ring = prefs(context).getBoolean("limit_ring", true)
        digits = prefs(context).getBoolean("limit_digits", true)
    }

    fun save(context: Context, ring: Boolean = this.ring, digits: Boolean = this.digits) {
        prefs(context).edit().putBoolean("limit_ring", ring).putBoolean("limit_digits", digits).apply()
        this.ring = ring
        this.digits = digits
    }
}

/**
 * Ободок лимита вокруг кружка: от низа по часовой, от 100% — ещё и «!» справа сверху. Рисуется снаружи
 * границ кружка (4dp) и поверх него, поэтому ставится до `clip` и размеров не меняет.
 */
@Composable
fun Modifier.limitRing(use: LimitUse): Modifier {
    val color = limitColor(use.level)
    val track = MaterialTheme.colorScheme.outlineVariant
    val halo = plaqueColor()
    val percent = (use.fraction * 100).toInt()
    return semantics {
        contentDescription = if (use.level == LimitLevel.FULL) "Лимит исчерпан" else "Потрачено $percent% лимита"
    }.drawWithContent {
        drawContent()
        val width = 2.5.dp.toPx()
        val out = 1.5.dp.toPx() + width / 2 // просвет до кружка + половина толщины
        val at = Offset(-out, -out)
        val box = Size(size.width + 2 * out, size.height + 2 * out)
        drawArc(track, 0f, 360f, false, at, box, style = Stroke(width))
        if (use.spent > 0) drawArc(color, 90f, 360f * use.fraction, false, at, box, style = Stroke(width, cap = StrokeCap.Round))
        if (use.level == LimitLevel.FULL) {
            val c = Offset(size.width - 5.dp.toPx(), 5.dp.toPx())
            drawCircle(halo, 10.dp.toPx(), c)
            drawCircle(color, 8.5.dp.toPx(), c)
            drawLine(Color.White, c - Offset(0f, 4.5.dp.toPx()), c + Offset(0f, 0.8.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            drawCircle(Color.White, 1.2.dp.toPx(), c + Offset(0f, 4.2.dp.toPx()))
        }
    }
}

/** Цвет уровня: зелёный, жёлтый, красный (`error` темы в тёмной — бледно-розовый, не годится). */
@Composable
fun limitColor(level: LimitLevel): Color = when (level) {
    LimitLevel.OK -> incomeColor()
    LimitLevel.NEAR -> AccountColor
    LimitLevel.FULL -> if (darkScheme()) Color(0xFFEF5350) else Color(0xFFD32F2F)
}

/** Строка [limitStatus]; лимит исчерпан — красным. */
@Composable
fun LimitStatus(use: LimitUse, modifier: Modifier = Modifier) = Text(
    limitStatus(use), modifier, style = MaterialTheme.typography.bodyMedium,
    color = if (use.level == LimitLevel.FULL) limitColor(use.level) else MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Сумма лимита и её валюта (выбор валюты — когда сумма введена). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LimitFields(text: String, onText: (String) -> Unit, currencyId: Long, onCurrency: (Long) -> Unit, currencies: List<Currency>) {
    val currency = currencies.firstOrNull { it.id == currencyId }
    val error = limitError(text, currency?.precision ?: 2)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = onText,
            label = { Text("Лимит в месяц") },
            placeholder = { Text("Без лимита") },
            suffix = { Text(symbol(currency?.code.orEmpty())) },
            isError = error != null,
            supportingText = error?.let { e -> { Text(e) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        if (text.isNotBlank() && currencies.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in currencies.inOrder()) {
                    FilterChip(selected = c.id == currencyId, onClick = { onCurrency(c.id) }, label = { Text(c.code) })
                }
            }
        }
    }
}
