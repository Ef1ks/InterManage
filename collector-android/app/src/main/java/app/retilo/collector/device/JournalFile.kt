package app.retilo.collector.device

import app.retilo.collector.core.oneLine
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Dziennik programu (do 64 KB), wysyłany do retilo z Ustawień. */
class JournalFile(private val file: File) {
    @Synchronized
    fun write(text: String) {
        try {
            if (file.length() > LIMIT) file.writeText(file.readText().takeLast(LIMIT / 2).substringAfter('\n'))
            file.appendText(LocalDateTime.now().format(TIME) + " " + oneLine(text) + "\n")
        } catch (_: IOException) {
            // Pełna pamięć: dziennik nie może zatrzymać pracy.
        }
    }

    @Synchronized
    fun read(): String = if (file.exists()) file.readText() else ""

    private companion object {
        const val LIMIT = 64 * 1024
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
