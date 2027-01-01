package app.cashbook

import android.content.Intent
import android.os.Bundle
import app.cashbook.widget.BalanceWidget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Кнопки виджета при открытом приложении: незаписанное остаётся, иначе — чистый запуск. */
@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    private val receipt = Intent().putExtra(BalanceWidget.EXTRA_RECEIPT, true)

    @Test fun widgetKeepsDraftEvenAfterProcessDeath() {
        val first = Robolectric.buildActivity(MainActivity::class.java).create()
        first.get().draft = true
        first.newIntent(receipt)
        assertNull(shadowOf(first.get()).nextStartedActivity)
        val state = Bundle().also { first.saveInstanceState(it) }
        val second = Robolectric.buildActivity(MainActivity::class.java).create(state).newIntent(receipt)
        assertNull(shadowOf(second.get()).nextStartedActivity)
    }

    @Test fun widgetStartsFreshWithoutDraft() {
        val c = Robolectric.buildActivity(MainActivity::class.java).create()
        c.newIntent(Intent()) // ярлык или напоминание
        assertNull(shadowOf(c.get()).nextStartedActivity)
        c.newIntent(receipt)
        val started = shadowOf(c.get()).nextStartedActivity
        assertTrue(started.getBooleanExtra(BalanceWidget.EXTRA_RECEIPT, false))
        assertNotEquals(0, started.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK)
        assertEquals(MainActivity::class.java.name, started.component?.className)
    }
}
