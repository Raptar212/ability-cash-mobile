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
        assertEquals(Updates.current(ApplicationProvider.getApplicationContext()).substringBefore('-'), WhatsNew.RELEASES.first().first)
    }

    @Test fun lastTenFromNewToOld() {
        val versions = WhatsNew.RELEASES.map { it.first }
        assertEquals(10, versions.size)
        val byParts = compareBy<List<Int>>({ it[0] }, { it[1] }, { it[2] })
        assertEquals(versions, versions.distinct().sortedWith { a, b -> byParts.compare(parts(b), parts(a)) })
    }

    private fun parts(version: String) = version.split('.').map { it.toInt() }
}
