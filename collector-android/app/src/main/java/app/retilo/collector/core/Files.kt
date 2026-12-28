package app.retilo.collector.core

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Zapis przez plik tymczasowy: wyjęta bateria w trakcie zostawia poprzedni plik, a nie połowę nowego. */
fun File.writeSafely(text: String) {
    parentFile?.mkdirs()
    val temporary = File(path + ".tmp")
    FileOutputStream(temporary).use { output ->
        output.write(text.toByteArray(Charsets.UTF_8))
        output.fd.sync()
    }
    temporary.replaceTo(this)
}

fun File.replaceTo(target: File) {
    Files.move(toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

fun File.linesOrEmpty(): List<String> =
    if (exists()) readText(Charsets.UTF_8).removePrefix("\uFEFF").lines().filter(String::isNotBlank) else emptyList()

/** Dziennik zdarzeń; w aplikacji pisze do pliku, który da się wysłać do retilo. */
object Journal {
    @Volatile
    var writer: (String) -> Unit = {}

    fun write(text: String) = writer(text)

    fun write(text: String, error: Throwable) = writer(text + ": " + error.stackTraceToString().take(4000))
}
