package app.calorielog.gemini

import app.calorielog.core.LogRow
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProposalParserTest {
    private val today = LocalDate.of(2026, 12, 2)

    private fun row(
        date: String = "2026-12-02",
        description: String = "kinder bueno white",
        kcal: String = "223",
        protein: String = "3.4",
    ) = """{"date":"$date","description":"$description","kcal":$kcal,"protein_g":$protein}"""

    private fun rows(vararg rows: String) = """{"rows":[${rows.joinToString(",")}]}"""

    private fun invalid(argsJson: String): String {
        val result = ProposalParser.parse(argsJson, today)
        assertTrue("expected Invalid but was $result", result is ParsedProposal.Invalid)
        return (result as ParsedProposal.Invalid).reason
    }

    @Test
    fun parsesAndRounds() {
        val args = rows(row(description = " kinder bueno white ", kcal = "223.4", protein = "3.44"))
        assertEquals(
            ParsedProposal.Ok(listOf(LogRow(today, "kinder bueno white", 223.0, 3.4))),
            ProposalParser.parse(args, today),
        )
    }

    @Test
    fun keepsSeveralRowsInOrder() {
        val args = rows(row(description = "a", kcal = "100", protein = "1"), row(description = "b", kcal = "200.5", protein = "2.25"))
        assertEquals(
            ParsedProposal.Ok(listOf(LogRow(today, "a", 100.0, 1.0), LogRow(today, "b", 201.0, 2.3))),
            ProposalParser.parse(args, today),
        )
    }

    @Test
    fun acceptsAPastDate() {
        val result = ProposalParser.parse(rows(row(date = "2026-11-30")), today)
        assertEquals(LocalDate.of(2026, 11, 30), (result as ParsedProposal.Ok).rows.single().date)
    }

    @Test
    fun acceptsANumberSentAsText() {
        val result = ProposalParser.parse(rows(row(kcal = "\"223\"", protein = "\"3.4\"")), today)
        assertEquals(ParsedProposal.Ok(listOf(LogRow(today, "kinder bueno white", 223.0, 3.4))), result)
    }

    @Test
    fun rejectsNoRows() {
        assertTrue(invalid("""{"rows":[]}""").contains("at least one row"))
        assertTrue(invalid("""{}""").contains("rows"))
    }

    @Test
    fun rejectsElevenRows() {
        val eleven = rows(*Array(11) { row() })
        assertTrue(invalid(eleven).contains("10"))
    }

    @Test
    fun rejectsBlankDescription() {
        val reason = invalid(rows(row(), row(description = "   ")))
        assertTrue(reason, reason.contains("Row 2") && reason.contains("description"))
    }

    @Test
    fun rejectsATooLongDescription() {
        val reason = invalid(rows(row(description = "x".repeat(201))))
        assertTrue(reason, reason.contains("Row 1") && reason.contains("description"))
    }

    @Test
    fun rejectsNegativeKcal() {
        val reason = invalid(rows(row(kcal = "-5")))
        assertTrue(reason, reason.contains("Row 1") && reason.contains("kcal"))
    }

    @Test
    fun rejectsAbsurdNumbers() {
        assertTrue(invalid(rows(row(kcal = "20001"))).contains("kcal"))
        assertTrue(invalid(rows(row(protein = "2001"))).contains("protein_g"))
        assertTrue(invalid(rows(row(protein = "-1"))).contains("protein_g"))
    }

    @Test
    fun rejectsFutureDate() {
        val reason = invalid(rows(row(date = "2026-12-03")))
        assertTrue(reason, reason.contains("Row 1") && reason.contains("2026-12-03") && reason.contains("2026-12-02"))
    }

    @Test
    fun rejectsADateFromBeforeTheLogCouldExist() {
        val reason = invalid(rows(row(date = "1899-12-01")))
        assertTrue(reason, reason.contains("Row 1") && reason.contains("1899-12-01"))
        assertTrue(ProposalParser.parse(rows(row(date = "2000-01-01")), today) is ParsedProposal.Ok)
    }

    @Test
    fun rejectsBadDateFormat() {
        val reason = invalid(rows(row(date = "02/12/2026")))
        assertTrue(reason, reason.contains("Row 1") && reason.contains("date") && reason.contains("YYYY-MM-DD"))
    }

    @Test
    fun rejectsMissingField() {
        val reason = invalid("""{"rows":[{"date":"2026-12-02","description":"x","kcal":100}]}""")
        assertTrue(reason, reason.contains("Row 1") && reason.contains("protein_g"))
    }

    @Test
    fun rejectsTextWhereANumberBelongs() {
        val reason = invalid(rows(row(kcal = "\"abc\"")))
        assertTrue(reason, reason.contains("Row 1") && reason.contains("kcal"))
    }

    @Test
    fun rejectsJsonThatIsNotAnObject() {
        assertTrue(invalid("""[1,2,3]""").isNotBlank())
        assertTrue(invalid("not json").isNotBlank())
        assertTrue(invalid("""{"rows":"none"}""").contains("rows"))
        assertTrue(invalid("""{"rows":[5]}""").contains("Row 1"))
    }

    @Test
    fun everyReasonIsAFullSentence() {
        val reasons = listOf(
            invalid("""{"rows":[]}"""),
            invalid(rows(row(kcal = "-5"))),
            invalid(rows(row(date = "2026-12-03"))),
            invalid("not json"),
        )
        for (reason in reasons) {
            assertTrue(reason, reason.first().isUpperCase() && reason.endsWith("."))
        }
    }
}
