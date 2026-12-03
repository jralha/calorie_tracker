package app.calorielog.ui.recurring

import androidx.lifecycle.ViewModel
import app.calorielog.chat.ConversationStore
import app.calorielog.chat.ConversationSummary
import java.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The saved conversations, the few places that keep their own. */
class RecurringViewModel(
    private val conversations: ConversationStore,
    private val clock: Clock,
) : ViewModel() {
    private val _items = MutableStateFlow(conversations.listSaved())
    val items: StateFlow<List<ConversationSummary>> = _items

    fun refresh() {
        _items.value = conversations.listSaved()
    }

    /** Returns the new conversation's id, or null for a blank name. */
    fun create(name: String): String? {
        if (name.isBlank()) return null
        val id = conversations.createSaved(name, clock.instant()).id
        refresh()
        return id
    }

    fun rename(id: String, name: String): Boolean {
        if (name.isBlank()) return false
        conversations.rename(id, name)
        refresh()
        return true
    }

    /** Removes the conversation, its photos and its references from the phone. The sheet is untouched. */
    fun delete(id: String) {
        conversations.delete(id)
        refresh()
    }
}
