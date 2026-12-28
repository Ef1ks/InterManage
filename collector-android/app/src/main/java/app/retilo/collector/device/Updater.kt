package app.retilo.collector.device

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.retilo.collector.BuildConfig
import app.retilo.collector.core.Journal
import java.io.File
import java.security.MessageDigest

/**
 * Nowa wersja programu z serwera. Pobiera się sama, a instaluje po dotknięciu, żeby nie zamknąć programu w połowie
 * pracy. Android sprawdza, że podpisał ją ten sam klucz.
 */
class Updater(private val context: Context, private val http: Http) {
    private val file = File(context.cacheDir, "nowa-wersja.apk")

    /** Pobrana wersja, gotowa do instalacji. */
    var ready by mutableStateOf("")
        private set
    var problem by mutableStateOf("")
        private set

    fun wanted(version: String) = version.isNotEmpty() && version != ready && newer(version, BuildConfig.VERSION_NAME)

    fun download(progress: (Int) -> Unit) {
        val description = http.get("/api/collector/program")
        val version = description["version"].orEmpty()
        val name = description["files"].orEmpty().substringBefore(',')
        val size = description["$name.size"]?.toLongOrNull() ?: throw HttpFailure(0, "Nie ma nowej wersji")
        val digest = MessageDigest.getInstance("SHA-256")
        http.open("/api/collector/program/$name?version=$version", null) { connection ->
            file.outputStream().use { output -> copy(connection.inputStream, output, digest, size, progress) }
        }
        if (file.length() != size || hex(digest) != description["$name.sha256"]) {
            file.delete()
            throw HttpFailure(0, "Nowa wersja pobrała się z błędem, spróbuję jeszcze raz")
        }
        ready = version
    }

    /** Android wymaga raz zgody na instalowanie z tej aplikacji; bez niej otwiera się ekran z tym przełącznikiem. */
    fun install() {
        problem = ""
        if (!context.packageManager.canRequestPackageInstalls()) {
            problem = "Włącz „Zezwól z tego źródła”, wróć i dotknij jeszcze raz."
            context.startActivity(
                Intent(ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            installer.openSession(installer.createSession(params)).use { session ->
                session.openWrite("kolektor", 0, file.length()).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val result = PendingIntent.getBroadcast(
                    context, 0, Intent(context, InstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
                )
                session.commit(result.intentSender)
            }
        } catch (error: Exception) {
            Journal.write("Instalacja nowej wersji", error)
            problem = "Nie udało się zainstalować nowej wersji."
        }
    }

    fun failed(message: String) {
        problem = message
    }

    companion object {
        /** 1.10.0 jest nowsza niż 1.9.0. */
        fun newer(version: String, than: String): Boolean {
            val a = version.split('.').map { it.toIntOrNull() ?: return false }
            val b = than.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }
    }
}

/** Android pyta o zgodę na instalację albo podaje, czemu się nie udała. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val ask: Intent = intent.getParcelableExtra(Intent.EXTRA_INTENT) ?: return
            context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            Journal.write("Instalacja nowej wersji: $status $message")
            if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                Hub.of(context).updater.failed("Android nie zainstalował nowej wersji.")
            }
        }
    }
}
