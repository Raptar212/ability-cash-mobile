package app.cashbook.update

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Подняли версию — обновите и сводку изменений. */
@RunWith(RobolectricTestRunner::class)
class WhatsNewTest {
    @Test fun describesCurrentVersion() {
        assertEquals(Updates.current(ApplicationProvider.getApplicationContext()).substringBefore('-'), WhatsNew.VERSION)
    }
}
