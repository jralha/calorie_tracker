package app.calorielog.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {
    @Test
    fun readsAVersionWithOrWithoutTheTagPrefix() {
        assertEquals(AppVersion(1, 2, 3), AppVersion.parse("1.2.3"))
        assertEquals(AppVersion(1, 2, 3), AppVersion.parse("v1.2.3"))
    }

    @Test
    fun rejectsAnythingThatIsNotThreeNumbers() {
        listOf("", "v", "1.2", "1.2.3.4", "1.2.x", "1.2.3-beta", "latest", "1.-2.3", "99999999999.0.0").forEach {
            assertNull(it, AppVersion.parse(it))
        }
    }

    @Test
    fun comparesNumbersRatherThanText() {
        assertTrue(AppVersion(0, 10, 0) > AppVersion(0, 9, 9))
        assertTrue(AppVersion(1, 0, 0) > AppVersion(0, 99, 99))
        assertTrue(AppVersion(0, 1, 2) > AppVersion(0, 1, 1))
    }

    @Test
    fun printsWithoutThePrefix() {
        assertEquals("1.2.3", AppVersion(1, 2, 3).toString())
    }
}
