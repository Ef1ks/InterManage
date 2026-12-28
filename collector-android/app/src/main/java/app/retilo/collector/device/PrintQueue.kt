package app.retilo.collector.device

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.retilo.collector.core.Journal
import app.retilo.collector.core.PriceLabel
import app.retilo.collector.core.Sticker
import java.util.concurrent.Executors

/** Co się dzieje z ostatnim wydrukiem. */
data class PrintState(val title: String, val text: String, val busy: Boolean = false, val failed: Boolean = false, val warning: Boolean = false)

/**
 * Wydruki po kolei w tle: następny skan nie czeka na drukarkę. Błąd (brak etykiet, drukarka daleko) zatrzymuje
 * wszystko, co czekało, i mówi, ile etykiet nie wyszło, żeby nikt nie liczył, że się wydrukowały.
 */
class PrintQueue(private val hub: Hub) {
    private class Job(val printer: Printer, val title: String, val text: String, val warning: Boolean, val run: () -> Unit)

    private val worker = Executors.newSingleThreadExecutor()
    private val waiting = ArrayDeque<Job>()
    private var running = false

    var state by mutableStateOf<PrintState?>(null)
        private set

    fun print(printer: Printer, label: PriceLabel, text: String) =
        add(Job(printer, label.name, text, false) { hub.printers.print(printer, label) })

    fun print(printer: Printer, sticker: Sticker, text: String, warning: Boolean = false) =
        add(Job(printer, sticker.name, text, warning) { hub.printers.print(printer, sticker) })

    @Synchronized
    fun clear() {
        if (!running) state = null
    }

    @Synchronized
    fun fail(title: String, text: String) {
        hub.feedback.error()
        state = PrintState(title, text, failed = true)
    }

    @Synchronized
    private fun add(job: Job) {
        if (waiting.size >= LIMIT) {
            fail("Kolejka pełna", "Poczekaj, aż wydrukują się poprzednie etykiety.")
            return
        }
        waiting.addLast(job)
        if (running) {
            state = PrintState("W kolejce (${waiting.size}): ${job.title}", job.text, busy = true, warning = job.warning)
            return
        }
        running = true
        worker.execute(::work)
    }

    private fun work() {
        while (true) {
            val job = synchronized(this) {
                val next = waiting.removeFirstOrNull()
                if (next == null) running = false
                next
            } ?: return
            show(PrintState("Drukuję: ${job.title}", job.text, busy = true, warning = job.warning))
            try {
                job.run()
                hub.feedback.ok()
                show(PrintState("Wydrukowano: ${job.title}", job.text, warning = job.warning))
            } catch (error: Exception) {
                if (error !is PrinterProblem) Journal.write("Wydruk na ${showMac(job.printer.mac)}", error)
                val message = if (error is PrinterProblem) error.message.orEmpty() else "Nie udało się wydrukować."
                synchronized(this) {
                    val lost = waiting.size
                    waiting.clear()
                    fail(
                        "Nie wydrukowano: ${job.title}",
                        message + if (lost > 0) " Z kolejki też nic nie wyszło, zeskanuj jeszcze raz: $lost." else "",
                    )
                }
            }
        }
    }

    private fun show(next: PrintState) {
        state = next
    }

    private companion object {
        const val LIMIT = 30
    }
}
