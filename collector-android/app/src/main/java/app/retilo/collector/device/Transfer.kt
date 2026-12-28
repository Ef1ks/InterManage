package app.retilo.collector.device

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Przepisuje najwyżej [size] bajtów, liczy ich skrót i podaje postęp w procentach. */
internal fun copy(input: InputStream, output: OutputStream, digest: MessageDigest, size: Long, progress: (Int) -> Unit) {
    val buffer = ByteArray(32 * 1024)
    var written = 0L
    while (written < size) {
        val count = input.read(buffer)
        if (count < 0) break
        output.write(buffer, 0, count)
        digest.update(buffer, 0, count)
        written += count
        progress((written * 100 / size).toInt())
    }
}

internal fun hex(digest: MessageDigest): String = digest.digest().joinToString("") { "%02x".format(it) }
