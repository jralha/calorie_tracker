package app.calorielog

import android.app.Application

class CalorieLogApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // A card left mid-write when the app last stopped is checked against the sheet now,
        // whichever conversation it is in, so it ends as logged or failed and never as two copies.
        container.cardWriter.resumeInterrupted()
    }
}
