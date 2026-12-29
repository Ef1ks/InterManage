package app.retilo.collector.device

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.retilo.collector.core.StickerPreset
import app.retilo.collector.core.TransferStore

/** Drukarka wybrana na tym kolektorze; nazwa zostaje, gdy zniknie z listy sklepu. */
data class ChosenPrinter(val mac: String, val name: String)

/** Ustawienia kolektora. Klucz sklepu leży tylko w prywatnych plikach aplikacji, bez kopii zapasowej. */
class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("kolektor", Context.MODE_PRIVATE)

    var server by mutableStateOf(text("server", DEFAULT_SERVER))
        private set
    var key by mutableStateOf(text("key"))
        private set
    var store by mutableStateOf(text("store"))
        private set
    var storeName by mutableStateOf(text("storeName"))
        private set
    var name by mutableStateOf(text("name"))
        private set
    val paired get() = key.isNotEmpty()

    var labelPrinter by mutableStateOf(printer("printer"))
        private set
    var stickerPrinter by mutableStateOf(printer("stickerPrinter"))
        private set
    var stickerPreset by mutableStateOf(StickerPreset.parse(text("stickerPreset")))
        private set

    /** Każdy skan dodaje 1 sztukę bez pytania o ilość. */
    var onePerScan by mutableStateOf(prefs.getBoolean("onePerScan", false))
        private set
    /** Na ekranie są tylko listy do liczenia, a zwykłe wracają po wyłączeniu. */
    var inventoryMode by mutableStateOf(prefs.getBoolean("inventoryMode", false))
        private set

    /** Sklepy z tym samym NIP-em, na które można zrobić MM, i wersja tej listy na serwerze. */
    var transferVersion = text("transferVersion")
        private set
    var transferStores by mutableStateOf(TransferStore.read(text("transferStores")))
        private set

    /** Trwająca inwentura sklepu: „48 nazwa”; pusta = nikt jeszcze nie wpisał numeru w retilo. */
    var inventory by mutableStateOf(text("inventory"))
        private set
    var volume by mutableIntStateOf(prefs.getInt("volume", 2))
        private set
    var vibrate by mutableStateOf(prefs.getBoolean("vibrate", true))
        private set
    var textSize by mutableIntStateOf(prefs.getInt("textSize", 0))
        private set

    /** Noce, w które kolektor może się łączyć (RRRRMMDD-RRRRMMDD), np. inwentaryzacja. */
    var night: String = text("night")
        private set

    /** O ile sekund zegar serwera różni się od zegara urządzenia. */
    var clockOffset: Long = prefs.getLong("clockOffset", 0)
        private set

    fun useServer(address: String) {
        val clean = address.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
        server = clean
        put("server", clean)
    }

    fun pair(newKey: String, storeNumber: String, storeTitle: String, collector: String) {
        // commit, nie apply: klucz serwer daje tylko raz.
        prefs.edit().putString("key", newKey).putString("store", storeNumber).putString("storeName", storeTitle)
            .putString("name", collector).commit()
        store = storeNumber
        storeName = storeTitle
        name = collector
        key = newKey
    }

    /** Numer sklepu zostaje, żeby po ponownym sparowaniu wróciły listy tego sklepu. */
    fun unpair() {
        prefs.edit().remove("key").commit()
        key = ""
    }

    fun described(storeTitle: String, collector: String) {
        if (storeTitle.isNotEmpty() && storeTitle != storeName) {
            storeName = storeTitle
            put("storeName", storeTitle)
        }
        if (collector.isNotEmpty() && collector != name) {
            name = collector
            put("name", collector)
        }
    }

    fun chooseLabelPrinter(chosen: ChosenPrinter) {
        labelPrinter = chosen
        save("printer", chosen)
    }

    fun chooseStickerPrinter(chosen: ChosenPrinter) {
        stickerPrinter = chosen
        save("stickerPrinter", chosen)
    }

    fun rememberPreset(preset: StickerPreset?) {
        stickerPreset = preset
        put("stickerPreset", preset?.save().orEmpty())
    }

    fun changeOnePerScan(value: Boolean) {
        onePerScan = value
        prefs.edit().putBoolean("onePerScan", value).apply()
    }

    fun changeInventoryMode(value: Boolean) {
        inventoryMode = value
        prefs.edit().putBoolean("inventoryMode", value).apply()
    }

    fun useInventory(label: String) {
        if (label == inventory) return
        inventory = label
        put("inventory", label)
    }

    fun changeVolume(value: Int) {
        volume = value.coerceIn(0, VOLUMES.lastIndex)
        prefs.edit().putInt("volume", volume).apply()
    }

    fun changeVibrate(value: Boolean) {
        vibrate = value
        prefs.edit().putBoolean("vibrate", value).apply()
    }

    fun changeTextSize(value: Int) {
        textSize = value.coerceIn(0, TEXT_SIZES.lastIndex)
        prefs.edit().putInt("textSize", textSize).apply()
    }

    fun useNight(value: String) {
        if (value == night) return
        night = value
        put("night", value)
    }

    /** Sklepy, na które można zrobić MM; pobierane tylko po zmianie wersji z serwera. */
    fun useTransferStores(version: String, stores: List<TransferStore>) {
        transferVersion = version
        transferStores = stores
        put("transferVersion", version)
        put("transferStores", TransferStore.format(stores))
    }

    fun useClockOffset(seconds: Long) {
        if (seconds == clockOffset) return
        clockOffset = seconds
        prefs.edit().putLong("clockOffset", seconds).apply()
    }

    private fun text(key: String, default: String = "") = prefs.getString(key, default) ?: default

    private fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()

    private fun printer(key: String) =
        text(key + "Mac").takeIf(String::isNotEmpty)?.let { ChosenPrinter(it, text(key + "Name")) }

    private fun save(key: String, chosen: ChosenPrinter) {
        prefs.edit().putString(key + "Mac", chosen.mac).putString(key + "Name", chosen.name).apply()
    }

    companion object {
        const val DEFAULT_SERVER = "https://retilo.app"
        val VOLUMES = listOf("Wył.", "Cicho", "Średnio", "Głośno")
        val TEXT_SIZES = listOf("Zwykłe", "Duże", "Największe")
        val TEXT_SCALES = listOf(1f, 1.15f, 1.3f)
    }
}
