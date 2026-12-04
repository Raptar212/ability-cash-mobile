package app.cashbook.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Вкладки нижней панели. */
enum class Tab(val title: String) { HOME("Главная"), HISTORY("История"), ANALYTICS("Аналитика"), SETTINGS("Настройки") }

// Material «bar_chart» (Apache 2.0) — в базовом наборе иконок его нет.
private val BarChart = ImageVector.Builder("bar_chart", 24.dp, 24.dp, 24f, 24f).apply {
    addPath(PathParser().parsePathString("M5 9.2h3V19H5zM10.6 5h2.8v14h-2.8zm5.6 8H19v6h-2.8z").toNodes(), fill = SolidColor(Color.Black))
}.build()

/** Нижняя панель: иконка и подпись; [selected] — открытая вкладка. */
@Composable
fun BottomBar(selected: Tab, onSelect: (Tab) -> Unit) {
    NavigationBar {
        for (tab in Tab.entries) {
            val icon = when (tab) {
                Tab.HOME -> Icons.Filled.Home
                Tab.HISTORY -> Icons.AutoMirrored.Filled.List
                Tab.ANALYTICS -> BarChart
                Tab.SETTINGS -> Icons.Filled.Settings
            }
            NavigationBarItem(
                selected = tab == selected,
                onClick = { onSelect(tab) },
                icon = { Icon(icon, null) },
                label = { Text(tab.title) },
            )
        }
    }
}
