package app.retilo.collector.device

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.retilo.collector.core.Catalog
import app.retilo.collector.core.Expiry
import app.retilo.collector.core.Journal
import app.retilo.collector.core.TransferStore
import app.retilo.collector.core.dayKey
import app.retilo.collector.core.parseStamp
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.InflaterInputStream

/**
 * Wymiana z serwerem w tle. Bez pytania pobiera kartotekę, drukarki, daty ważności i nową wersję. Listy i promocje
 * wysyła tylko te, które pracownik zatwierdził przyciskiem „Wyślij”: bez Wi-Fi czekają i idą, gdy kolektor znów je ma.
 */
class Sync(private val hub: Hub) {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var nextAt = 0L
    private var checkEvery = DEFAULT_CHECK

    /** Co się teraz dzieje; pusty = nic. */
    var status by mutableStateOf("")
        private set

    /** Postęp pobierania; -1 = bez paska. */
    var percent by mutableIntStateOf(-1)
        private set

    /** Czemu ostatnia próba się nie udała; pusty = udała się. */
    var problem by mutableStateOf("")
        private set
    var online by mutableStateOf(false)
        private set
    var lastContact by mutableStateOf<LocalDateTime?>(null)
        private set

    fun start() {
        val network = hub.context.getSystemService(ConnectivityManager::class.java)
        network.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(available: Network) {
                online = true
                nextAt = 0
                wake()
            }

            override fun onLost(lost: Network) {
                online = false
            }
        })
        worker.scheduleWithFixedDelay({ guarded { whenDue() } }, 1, 10, TimeUnit.SECONDS)
        // Gdy program jest w tle, budzi go system; przy wygaszonym ekranie zwykły zegar stoi.
        val job = JobInfo.Builder(JOB, ComponentName(hub.context, SyncJob::class.java))
            .setPeriodic(TimeUnit.MINUTES.toMillis(30)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
        hub.context.getSystemService(JobScheduler::class.java).schedule(job)
    }

    /** Dotknięte „Odśwież” albo „Wyślij”: od razu, także w ciszy nocnej. */
    fun request() = worker.execute { guarded { check() } }

    fun wake() = worker.execute { guarded { whenDue() } }

    /** Z zadania systemowego: [done] po skończeniu. */
    fun background(done: () -> Unit) = worker.execute {
        guarded { whenDue() }
        done()
    }

    /** Poza wątkiem interfejsu; wyjątek z opisem, gdy kod jest zły albo nie ma sieci. */
    fun pair(code: String) {
        val answer = hub.http.post(
            "/api/collector/pair",
            mapOf("code" to code, "device" to android.os.Build.MODEL, "version" to Http.VERSION),
        )
        val key = answer["key"].orEmpty()
        if (key.isEmpty()) throw HttpFailure(0, "Niezrozumiała odpowiedź serwera")
        useClock(answer)
        hub.settings.pair(key, answer["store"].orEmpty(), answer["storeName"].orEmpty(), answer["name"].orEmpty())
        hub.openStore()
        request()
    }

    private fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (error: Throwable) {
            // Wyjątek zatrzymałby wątek na dobre.
            Journal.write("Wymiana z serwerem", error)
        }
    }

    private fun whenDue() {
        if (!hub.settings.paired || !online) return
        val now = SystemClock.elapsedRealtime()
        // Zatwierdzona wysyłka to praca człowieka, więc ponawia się częściej i także w nocy.
        val sending = hub.outgoing
        if (now >= nextAt && (sending || !quiet(hub.now(), hub.settings.night))) check()
    }

    private fun check() {
        if (!hub.settings.paired) return
        val done = attempt()
        val wait = if (!done || hub.outgoing) RETRY else checkEvery
        nextAt = SystemClock.elapsedRealtime() + wait
    }

    private fun attempt(): Boolean {
        try {
            show("Łączę z retilo…")
            val answer = hub.http.get("/api/collector/status")
            useClock(answer)
            hub.settings.described(answer["storeName"].orEmpty(), answer["name"].orEmpty())
            lastContact = hub.now()
            checkEvery = answer["check"]?.toLongOrNull()?.takeIf { it in 1..60 }?.let(TimeUnit.MINUTES::toMillis)
                ?: DEFAULT_CHECK
            sendApproved()
            syncExpiry(answer["shelf"].orEmpty(), answer["shelfv"].orEmpty())
            hub.settings.useNight(answer["night"].orEmpty())
            hub.settings.useInventory(answer["inventory"].orEmpty())
            val stores = answer["tstores"].orEmpty()
            if (stores != hub.settings.transferVersion) {
                hub.settings.useTransferStores(
                    stores,
                    if (stores.isEmpty()) emptyList() else TransferStore.parse(hub.http.get("/api/collector/transfer-stores")),
                )
            }
            val printers = answer["printers"].orEmpty()
            if (printers.isNotEmpty() && printers != hub.printers.version) {
                hub.printers.update(hub.http.get("/api/collector/printers"))
            }
            val latest = answer["catalog"].orEmpty()
            if (latest.isNotEmpty() && latest != hub.catalog?.version) downloadCatalog()
            // Nowa wersja programu na końcu: jej błąd nie może zatrzymać danych.
            if (hub.updater.wanted(answer["program"].orEmpty())) {
                hub.updater.download { show("Pobieram nową wersję programu…", it) }
            }
            finish("")
            return true
        } catch (error: HttpFailure) {
            // Klucz kasuje tylko wyraźna odpowiedź serwera; odmowa zapory sieciowej nie.
            if (error.status == 403 && "sparowany" in error.message.orEmpty()) {
                Journal.write("Kolektor odłączony od sklepu w retilo")
                hub.settings.unpair()
            } else if (error.status != 0) {
                Journal.write("Serwer: ${error.status} ${error.message}")
            }
            finish(error.message.orEmpty())
        } catch (error: IOException) {
            Journal.write("Wymiana z serwerem", error)
            finish("Nie udało się zapisać danych")
        } catch (error: Exception) {
            Journal.write("Wymiana z serwerem", error)
            finish("Błąd programu przy pobieraniu danych")
        }
        return false
    }

    /** Jedna odrzucona wysyłka nie może zatrzymać pozostałych. */
    private fun sendApproved() {
        var failure: HttpFailure? = null
        for (store in hub.stores()) for (file in store.waiting) {
            show("Wysyłam…")
            try {
                store.send(file, hub.http::post, hub.now())
            } catch (error: HttpFailure) {
                if (error.status == 0 || error.status == 403) throw error
                Journal.write("Wysyłka ${file.name}: ${error.status} ${error.message}")
                failure = error
            }
            hub.touch()
        }
        failure?.let { throw it }
    }

    private fun syncExpiry(enabled: String, version: String) {
        try {
            if (hub.expiry.sync(shelfServer, enabled, version)) hub.touch()
        } catch (error: HttpFailure) {
            if ("sparowany" in error.message.orEmpty() || (error.status != 404 && error.status != 403)) throw error
            Journal.write("Daty ważności: ${error.message}")
        }
    }

    private val shelfServer = object : Expiry.Server {
        override fun shelfEnabled() = hub.http.get("/api/collector/shelf/status")["enabled"] == "1"

        override fun sendActions(lines: String) {
            hub.http.post("/api/collector/shelf/actions", mapOf("lines" to lines))
        }

        override fun finishRound(id: String) {
            try {
                hub.http.post("/api/collector/shelf/rounds/$id/finished")
            } catch (error: HttpFailure) {
                // Obchód usunięty w przeglądarce.
                if (error.status != 404) throw error
            }
        }

        override fun data() = hub.http.open("/api/collector/shelf/data", null) {
            it.inputStream.readBytes().toString(Charsets.UTF_8) to it.getHeaderField("X-Shelf-Version").orEmpty()
        }

        override fun round(id: String) = hub.http.text("/api/collector/shelf/rounds/$id")
    }

    /** Najpierw cały plik obok, sprawdzony i otwarty; dopiero wtedy zastępuje poprzedni. */
    private fun downloadCatalog() {
        show("Pobieram artykuły…", 0)
        val temporary = File(hub.catalogFile.path + ".nowy")
        hub.http.open("/api/collector/catalog", null) { connection ->
            val size = connection.getHeaderField("X-Catalog-Size")?.toLongOrNull()
                ?: throw HttpFailure(0, "Niezrozumiała odpowiedź serwera")
            val digest = MessageDigest.getInstance("SHA-256")
            temporary.parentFile?.mkdirs()
            temporary.outputStream().use { output ->
                copy(InflaterInputStream(connection.inputStream), output, digest, size) { show("Pobieram artykuły…", it) }
                output.fd.sync()
            }
            if (temporary.length() != size || hex(digest) != connection.getHeaderField("X-Catalog-Sha256")?.lowercase()) {
                throw HttpFailure(0, "Dane pobrały się z błędem, spróbuję jeszcze raz")
            }
        }
        val version = Catalog(temporary).use { it.version }
        hub.replaceCatalog(temporary)
        hub.http.post("/api/collector/synced", mapOf("version" to version))
    }

    private fun useClock(answer: Map<String, String>) {
        val server = parseStamp(answer["time"].orEmpty()) ?: return
        val offset = Duration.between(LocalDateTime.now(ZONE), server).seconds
        hub.settings.useClockOffset(if (offset in -60..60) 0 else offset)
    }

    private fun show(text: String, progress: Int = -1) {
        if (status != text) status = text
        if (percent != progress) percent = progress
    }

    private fun finish(failure: String) {
        problem = failure
        show("")
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Warsaw")
        private const val JOB = 1
        private val DEFAULT_CHECK = TimeUnit.MINUTES.toMillis(30)
        private val RETRY = TimeUnit.SECONDS.toMillis(30)

        /** Od 22 do 5 bez łączenia, poza nocami podanymi przez serwer (RRRRMMDD-RRRRMMDD, dzień początku nocy). */
        fun quiet(now: LocalDateTime, allowed: String): Boolean {
            if (now.hour in 5..21) return false
            val night = dayKey(if (now.hour >= 22) now.toLocalDate() else now.toLocalDate().minusDays(1))
            if (allowed.length != 17 || allowed[8] != '-') return true
            return night < allowed.take(8) || night > allowed.substring(9)
        }
    }
}

/** Co pół godziny, gdy jest sieć: nocne dane czekają na kolektorze, zanim ktoś go weźmie do ręki. */
class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Hub.of(this).sync.background { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
