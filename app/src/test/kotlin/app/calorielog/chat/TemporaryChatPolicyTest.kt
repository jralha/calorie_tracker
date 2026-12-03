package app.calorielog.chat

import app.calorielog.core.LogRow
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemporaryChatPolicyTest {
    private val now: Instant = Instant.parse("2026-12-02T15:00:00Z")
    private val row = LogRow(LocalDate.of(2026, 12, 2), "prato 600g", 900.0, 58.0)

    private fun chat(minutesAgo: Long, vararg entries: Entry) = Conversation(
        ConversationStore.TEMPORARY_ID, ConversationKind.TEMPORARY, null, entries.toList(),
        updatedAt = now.minus(Duration.ofMinutes(minutesAgo)),
    )

    private fun user(id: String) = UserEntry(id, now, "text")
    private fun proposal(id: String, state: ProposalState) = ProposalEntry(id, now, listOf(row), state)

    @Test
    fun nullOrEmptyCannotContinue() {
        assertFalse(TemporaryChatPolicy.canContinue(null, now))
        assertFalse(TemporaryChatPolicy.canContinue(chat(5), now))
    }

    @Test
    fun unfinishedWithinAnHourCanContinue() {
        assertTrue(TemporaryChatPolicy.canContinue(chat(59, user("u1")), now))
        assertTrue(TemporaryChatPolicy.canContinue(chat(20, user("u1"), proposal("p1", ProposalState.DRAFT)), now))
        assertTrue(TemporaryChatPolicy.canContinue(chat(20, user("u1"), proposal("p1", ProposalState.FAILED)), now))
    }

    @Test
    fun olderThanAnHourCannot() {
        assertFalse(TemporaryChatPolicy.canContinue(chat(61, user("u1")), now))
    }

    @Test
    fun loggedAndNothingSinceCannot() {
        assertFalse(TemporaryChatPolicy.canContinue(chat(5, user("u1"), proposal("p1", ProposalState.LOGGED)), now))
    }

    @Test
    fun loggedThenANewMessageCan() {
        assertTrue(
            TemporaryChatPolicy.canContinue(chat(5, user("u1"), proposal("p1", ProposalState.LOGGED), user("u2")), now),
        )
    }

    @Test
    fun aSupersededCardAfterTheLoggedOneDoesNotReopenIt() {
        val conversation = chat(
            5, user("u1"), proposal("p0", ProposalState.SUPERSEDED), proposal("p1", ProposalState.LOGGED),
        )
        assertFalse(TemporaryChatPolicy.canContinue(conversation, now))
    }
}
