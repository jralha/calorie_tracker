package app.calorielog.chat

import app.calorielog.core.HistoryDigest

/**
 * The conversation with one message or card deleted by the owner. This never touches the sheet.
 *
 * The same entries are the history sent to the agent, which has to stay one the API accepts: a
 * reply goes together with the answers to its calls, and an owner message that was replied to
 * keeps an empty place between the agent's turns. A card being written cannot be deleted.
 */
fun Conversation.without(entryId: String): Conversation {
    val index = entries.indexOfFirst { it.id == entryId }
    if (index < 0) return this
    val remaining = entries.toMutableList()
    val notes = mutableListOf<String>()

    when (val target = entries[index]) {
        is UserEntry -> {
            if (target.deleted) return this
            remaining[index] = target.copy(text = "", images = emptyList(), unsent = false, deleted = true)
        }
        is ModelEntry -> {
            remaining.removeAt(index)
            if (remaining.getOrNull(index) is ToolResultEntry) remaining.removeAt(index)
            remaining.markReplyDeletedBefore(index)
        }
        is ProposalEntry -> {
            if (target.state == ProposalState.LOGGING) return this
            remaining.removeAt(index)
            remaining.markReplyDeletedBefore(index)
            note(target)?.let { notes += it }
        }
        is ToolResultEntry -> return this
    }

    // A deleted message only needs its place while something the agent said still follows it.
    var i = 0
    while (i < remaining.size) {
        val entry = remaining[i]
        val repliedTo = remaining.drop(i + 1).takeWhile { it !is UserEntry }.any { it is ModelEntry }
        if (entry is UserEntry && entry.deleted && !repliedTo) {
            // Notes it was carrying go out with the next message instead.
            if (entry.unseenByAgent()) notes += entry.notes
            remaining.removeAt(i)
        } else {
            i++
        }
    }
    return copy(entries = remaining, pendingNotes = pendingNotes + notes)
}

private fun UserEntry.unseenByAgent(): Boolean = !replyDeleted

private fun MutableList<Entry>.markReplyDeletedBefore(index: Int) {
    val owner = subList(0, index).indexOfLast { it is UserEntry }
    if (owner >= 0) this[owner] = (this[owner] as UserEntry).copy(replyDeleted = true)
}

/** What the agent should know about a card that disappeared without being logged. */
private fun note(card: ProposalEntry): String? {
    val outcome = when {
        card.state == ProposalState.DRAFT -> "It was not logged."
        card.state == ProposalState.FAILED && !card.unresolved -> "It was not logged."
        card.state == ProposalState.FAILED -> "It may or may not be in the sheet."
        else -> return null
    }
    val listed = card.rows.joinToString("; ") { "${it.date} ${it.description.trim()} (${HistoryDigest.number(it.kcal)} kcal)" }
    return "The owner deleted a proposal: $listed. $outcome"
}
