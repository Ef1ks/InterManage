package app.retilo.collector.device

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.retilo.collector.CollectorApp
import app.retilo.collector.core.Catalog
import app.retilo.collector.core.Expiry
import app.retilo.collector.core.Journal
import app.retilo.collector.core.ListStore
import app.retilo.collector.core.PromoStore
import app.retilo.collector.core.ProtocolLists
import app.retilo.collector.core.StickerReasons
import app.retilo.collector.core.replaceTo
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Wszystko, co kolektor ma wspólne dla ekranów. Dane pracy leżą w folderze sklepu: kolektor sparowany z innym sklepem
 * nie wyśle mu cudzych list, a po powrocie do poprzedniego listy są na miejscu.
 */
class Hub(val context: Context) {
    private val journal = JournalFile(File(context.filesDir, "dziennik.txt"))

    init {
        Journal.writer = journal::write
    }

    val settings = Settings(context)
    val feedback = Feedback(context, settings)
    val http = Http(settings)
    val printers = Printers(context)
    val updater = Updater(context, http)
    val sync = Sync(this)

    var catalog by mutableStateOf<Catalog?>(null)
        private set
    lateinit var lists: ProtocolLists
        private set
    lateinit var promos: PromoStore
        private set
    lateinit var expiry: Expiry
        private set
    lateinit var reasons: StickerReasons
        private set
    lateinit var catalogFile: File
        private set

    /**
     * Numer zmiany list, promocji i dat ważności: ekran, który je czyta, odświeża się po [touch].
     */
    var revision by mutableIntStateOf(0)
        private set

    init {
        openStore()
    }

    fun touch() {
        revision++
    }

    /** Zegar serwera: ceny promocyjne i daty liczą się dobrze także przy źle ustawionym zegarze urządzenia. */
    fun now(): LocalDateTime = LocalDateTime.now(Sync.ZONE).plusSeconds(settings.clockOffset)

    fun today(): LocalDate = now().toLocalDate()

    fun openStore() {
        val folder = File(context.filesDir, "sklep-" + settings.store.trimStart('0').ifEmpty { "brak" })
        catalogFile = File(folder, "artykuly.dat")
        lists = ProtocolLists(File(folder, "listy")).also { it.inventoryMode = settings.inventoryMode }
        promos = PromoStore(folder)
        expiry = Expiry(File(folder, "daty"))
        reasons = StickerReasons(File(folder, "przyczyny.txt"))
        attempt("Listy") { lists.load(now()) }
        attempt("Promocje") { promos.load() }
        attempt("Daty ważności") { expiry.load() }
        attempt("Drukarki") { printers.load(File(folder, "drukarki.txt")) }
        catalog = null
        attempt("Artykuły") { if (catalogFile.exists()) catalog = Catalog(catalogFile) }
        clearSent()
        touch()
    }

    /** Uszkodzony plik jednej rzeczy nie może zatrzymać całego programu. */
    private fun attempt(what: String, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            Journal.write(what, error)
        }
    }

    fun switchInventory(on: Boolean) {
        settings.changeInventoryMode(on)
        lists.inventoryMode = on
        Journal.write("Tryb inwentaryzacji: " + if (on) "tak" else "nie")
        touch()
    }

    fun replaceCatalog(downloaded: File) {
        downloaded.replaceTo(catalogFile)
        // Poprzedniej nie zamykamy: ekran może ją jeszcze czytać, a pamięć zwolni system.
        catalog = Catalog(catalogFile)
    }

    fun stores(): List<ListStore<*>> = lists.everything + promos

    /** Zatwierdzone wysyłki czekają na sieć. */
    val outgoing: Boolean get() = stores().any { it.waiting.isNotEmpty() } || expiry.waitingActions > 0

    /** Wysłane i nietknięte listy znikają po dwóch godzinach, do przywrócenia przez tydzień. */
    fun clearSent() {
        for (store in stores()) if (store.clearIfOld(now())) touch()
    }

    /** Wysyła dziennik programu do retilo; poza wątkiem interfejsu. */
    fun sendJournal() {
        val text = journal.read().ifEmpty { throw IOException("Dziennik jest pusty") }
        http.post("/api/collector/log", mapOf("log" to text))
    }

    companion object {
        fun of(context: Context): Hub = (context.applicationContext as CollectorApp).hub
    }
}
