package app.retilo.collector

import android.app.Application
import app.retilo.collector.core.Journal
import app.retilo.collector.device.Hub

class CollectorApp : Application() {
    lateinit var hub: Hub
        private set

    override fun onCreate() {
        super.onCreate()
        hub = Hub(this)
        // Błąd programu zostaje w dzienniku, który da się wysłać do retilo.
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            Journal.write("Błąd programu", error)
            system?.uncaughtException(thread, error)
        }
        hub.sync.start()
    }
}
