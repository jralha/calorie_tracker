package app.calorielog.settings

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class InMemorySettings(initial: Settings = Settings()) : SettingsStore {
    private val state = MutableStateFlow(initial)
    override val settings: StateFlow<Settings> = state

    override fun update(change: (Settings) -> Settings) {
        state.value = change(state.value)
    }
}

class InMemoryKeyVault(var key: String? = null) : KeyVault {
    override fun apiKey(): String? = key

    override fun setApiKey(value: String?) {
        key = value
    }
}

/** A clock a test can move. */
class MutableClock(var now: Instant, private val zone: ZoneId = ZoneId.of("America/Sao_Paulo")) : Clock() {
    override fun getZone(): ZoneId = zone

    override fun withZone(zone: ZoneId): Clock = MutableClock(now, zone)

    override fun instant(): Instant = now
}
