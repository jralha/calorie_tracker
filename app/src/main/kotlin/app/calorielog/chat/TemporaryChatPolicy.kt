package app.calorielog.chat

import java.time.Duration
import java.time.Instant

/** Decides whether the start screen offers "Continue last chat". */
object TemporaryChatPolicy {
    val WINDOW: Duration = Duration.ofMinutes(60)

    fun canContinue(conversation: Conversation?, now: Instant): Boolean {
        if (conversation == null) return false
        val entries = conversation.entries
        if (entries.none { it is UserEntry && !it.deleted }) return false
        if (Duration.between(conversation.updatedAt, now) > WINDOW) return false
        return !isFinished(entries)
    }

    /** Finished: the latest live card was logged and the owner has said nothing since. */
    private fun isFinished(entries: List<Entry>): Boolean {
        val lastCard = entries.indexOfLast { it is ProposalEntry && it.state != ProposalState.SUPERSEDED }
        if (lastCard < 0) return false
        val logged = (entries[lastCard] as ProposalEntry).state == ProposalState.LOGGED
        val saidSomethingSince = entries.drop(lastCard + 1).any { it is UserEntry }
        return logged && !saidSomethingSince
    }
}
