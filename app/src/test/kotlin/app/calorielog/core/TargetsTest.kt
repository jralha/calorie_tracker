package app.calorielog.core

import app.calorielog.core.Cell.Empty
import app.calorielog.core.Cell.Num
import app.calorielog.core.Cell.Text
import org.junit.Assert.assertEquals
import org.junit.Test

class TargetsTest {
    @Test
    fun findsTargetsByLabel() {
        val values = listOf(
            listOf(Text("weight (kg)"), Num(80.0)),
            emptyList(),
            listOf(Text("kcal target"), Num(2000.0)),
            listOf(Text(" Protein Target (g) "), Num(150.0)),
        )
        assertEquals(Targets(2000.0, 150.0), Targets.parse(values))
    }

    @Test
    fun aLabelWithoutANumberGivesNoTarget() {
        val values = listOf(listOf(Text("kcal target"), Text("n/a")), listOf(Text("protein target (g)"), Empty))
        assertEquals(Targets(null, null), Targets.parse(values))
    }

    @Test
    fun missingLabelsGiveNoTargets() {
        assertEquals(Targets(null, null), Targets.parse(emptyList()))
        assertEquals(Targets(null, null), Targets.parse(listOf(listOf(Text("something else"), Num(1.0)))))
    }
}
