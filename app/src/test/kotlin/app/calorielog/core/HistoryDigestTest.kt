package app.calorielog.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryDigestTest {
    private val dec1 = LocalDate.of(2026, 12, 1)
    private val dec2 = LocalDate.of(2026, 12, 2)

    @Test
    fun keepsTheLatestValuesForARepeatedFood() {
        val rows = listOf(
            LogRow(dec1, "Beirute  Picanha", 635.0, 41.0),
            LogRow(dec2, "beirute picanha ", 952.5, 41.0),
        )
        assertEquals("2026-12-02 | beirute picanha | 952.5 | 41", HistoryDigest.build(rows))
    }

    @Test
    fun laterRowWinsWithinTheSameDay() {
        val rows = listOf(LogRow(dec2, "60g whey", 240.0, 40.0), LogRow(dec2, "60g whey", 224.0, 48.0))
        assertEquals("2026-12-02 | 60g whey | 224 | 48", HistoryDigest.build(rows))
    }

    @Test
    fun ordersNewestFirst() {
        val rows = listOf(
            LogRow(dec1, "esfiha de carne", 200.0, 7.5),
            LogRow(dec2, "60g whey", 240.0, 40.0),
            LogRow(dec2, "1 banana", 100.0, 1.3),
        )
        assertEquals(
            "2026-12-02 | 1 banana | 100 | 1.3\n2026-12-02 | 60g whey | 240 | 40\n2026-12-01 | esfiha de carne | 200 | 7.5",
            HistoryDigest.build(rows),
        )
    }

    @Test
    fun capsAtMaxEntries() {
        val rows = (1..5).map { LogRow(LocalDate.of(2026, 11, it), "food $it", it * 100.0, it.toDouble()) }
        assertEquals(
            "2026-11-05 | food 5 | 500 | 5\n2026-11-04 | food 4 | 400 | 4\n2026-11-03 | food 3 | 300 | 3",
            HistoryDigest.build(rows, maxEntries = 3),
        )
    }

    @Test
    fun emptyLogGivesEmptyString() {
        assertEquals("", HistoryDigest.build(emptyList()))
    }
}
