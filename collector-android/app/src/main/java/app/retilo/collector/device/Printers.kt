package app.retilo.collector.device

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.retilo.collector.core.Journal
import app.retilo.collector.core.LabelFont
import app.retilo.collector.core.LabelZpl
import app.retilo.collector.core.Pairs
import app.retilo.collector.core.PriceFont
import app.retilo.collector.core.PriceLabel
import app.retilo.collector.core.Sticker
import app.retilo.collector.core.StickerZpl
import app.retilo.collector.core.isDigits
import app.retilo.collector.core.oneLine
import app.retilo.collector.core.writeSafely
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.Timer
import java.util.TimerTask
import kotlin.concurrent.schedule
import kotlin.math.roundToInt

data class Printer(
    val mac: String,
    val name: String,
    val model: String = "",
    val pin: String = "",
    /** Nie ma jej na liście sklepu w retilo. */
    val unlisted: Boolean = false,
)

/** Co drukarka powiedziała o sobie po połączeniu. */
class PrinterReport(val facts: List<Pair<String, String>>, val warnings: List<String>)

/**
 * Drukarki Bluetooth sklepu: cenówki i naklejki. Połączenie zostaje między wydrukami, bo łączenie trwa najdłużej z
 * całego wydruku; po [KEEP_LINK] bez pracy drukarka jest wolna dla innego kolektora. Wszystkie wywołania blokują, więc
 * idą z wątku w tle.
 */
class Printers(private val context: Context) {
    /** Ustawienia odczytane z drukarki, ważne do wyłączenia programu. */
    private class Setup {
        var dpi = 203
        var shift = 0
        var top = 0
        var read = false
        var changed = false
        var fontChecked = false
        var font = PriceFont.PRINTER
    }

    var list by mutableStateOf(emptyList<Printer>())
        private set
    var version = ""
        private set

    private var file: File? = null
    private val setups = HashMap<String, Setup>()
    private var kept: BluetoothLink? = null
    private var keptMac = ""
    private var primed = false
    private val timer = Timer("drukarka-rozlacz", true)
    private var idle: TimerTask? = null

    // ---- lista sklepu ----

    fun load(from: File) {
        file = from
        apply(if (from.exists()) Pairs.parse(from.readText()) else emptyMap())
    }

    fun update(answer: Map<String, String>) {
        val own = answer.filterKeys { it == "printers" || it == "count" || it.startsWith("printer.") }
        if (own["printers"].isNullOrEmpty()) throw HttpFailure(0, "Niezrozumiała lista drukarek")
        file?.writeSafely(Pairs.format(own))
        apply(own)
    }

    private fun apply(values: Map<String, String>) {
        list = (1..(values["count"]?.toIntOrNull() ?: 0)).mapNotNull { i ->
            val mac = values["printer.$i.mac"].orEmpty()
            if (mac.length != 12) null else Printer(
                mac, values["printer.$i.name"].orEmpty(), values["printer.$i.model"].orEmpty(),
                values["printer.$i.pin"].orEmpty(),
            )
        }
        version = values["printers"].orEmpty()
    }

    fun find(mac: String): Printer? = list.firstOrNull { it.mac == mac }

    fun of(chosen: ChosenPrinter?): Printer? = chosen?.let {
        find(it.mac) ?: Printer(it.mac, it.name.ifEmpty { "Drukarka spoza listy" }, unlisted = true)
    }

    /** Adres z zeskanowanego kodu (wydruk konfiguracji, naklejka); null, gdy to nie adres. */
    fun scanned(code: String): Printer? {
        val plain = code.replace(":", "").replace("-", "").uppercase()
        val found = Regex("(?<![0-9A-F])[0-9A-F]{12}(?![0-9A-F])").findAll(plain).map { it.value }
            // Same cyfry (EAN, numer seryjny) to nie adres, chyba że taka drukarka jest na liście.
            .filter { it != "000000000000" && (!isDigits(it) || find(it) != null) }.toList()
        val mac = found.firstOrNull { find(it) != null } ?: found.firstOrNull() ?: return null
        return find(mac) ?: Printer(mac, "Drukarka spoza listy", unlisted = true)
    }

    // ---- wydruk ----

    fun print(printer: Printer, label: PriceLabel) = withLink(printer) { link ->
        val setup = setup(printer)
        if (!setup.read) {
            readSetup(link, setup)
            keepAwake(link)
        }
        if (setup.changed) saveOffsets(link, printer, setup)
        ready(link, "Pokrywa drukarki jest otwarta.", "W drukarce nie ma etykiet.")
        if (!setup.fontChecked) prepareFont(link, printer, setup)
        if (!primed) {
            // Bez tego pierwsza cenówka po włączeniu drukarki wychodziła odwrócona.
            link.send("^XA^POI^MMT^XZ")
            primed = true
        }
        link.send(LabelZpl.build(label, setup.dpi, setup.font))
        Journal.write("Cenówka ${label.ean} na ${showMac(printer.mac)}, ${setup.dpi} dpi")
    }

    fun print(printer: Printer, sticker: Sticker) = withLink(printer) { link ->
        ready(link, "Pokrywa drukarki naklejek jest otwarta.", "W drukarce naklejek nie ma etykiet.")
        link.send(StickerZpl.encode(StickerZpl.build(sticker)))
        Journal.write("Naklejka ${sticker.code} na ${showMac(printer.mac)}")
    }

    /** Pokrywa i papier przed każdym wydrukiem. Drukarka, która nie odpowiada na pytania o stan, drukuje bez tego. */
    private fun ready(link: BluetoothLink, open: String, empty: String) {
        val state = link.variables(listOf("head.latch", "media.status")) ?: if (reused) throw DeadLink() else return
        if (state[0] == "open") throw PrinterProblem(open)
        if (state[1] == "out") throw PrinterProblem(empty)
    }

    // ---- ustawienia drukarki ----

    fun check(printer: Printer): PrinterReport = fresh(printer) { link ->
        val state = link.variables(
            listOf("device.friendly_name", "power.percent_full", "media.status", "head.latch", "ezpl.media_type"),
        ) ?: return@fresh PrinterReport(
            emptyList(), listOf("Drukarka nie odpowiada na pytania o stan. Może to nie jest drukarka Zebra."),
        )
        readSetup(link, setup(printer))
        val (name, battery, media, head, type) = state
        val awake = keepAwake(link)
        Journal.write("Drukarka ${showMac(printer.mac)}: $name, bateria $battery, papier $media, pokrywa $head, $type")
        PrinterReport(
            buildList {
                if (name.isNotEmpty()) add("Nazwa" to name)
                if (battery.isNotEmpty()) add("Bateria" to "$battery%")
                if (media == "ok") add("Etykiety" to MEDIA_TYPES.getOrDefault(type, "są"))
                if (awake.isNotEmpty()) add("Samo wyłączenie" to awake)
            },
            buildList {
                if (head == "open") add("Pokrywa drukarki jest otwarta.")
                if (media == "out") add("W drukarce nie ma etykiet.")
            },
        )
    }

    /** Przesunięcie wydruku w mm (w prawo, w górę) trzyma drukarka, więc działa też z innych kolektorów. */
    fun offsets(printer: Printer): Pair<Float, Float> {
        val setup = setup(printer)
        if (!setup.read) withLink(printer) { readSetup(it, setup) }
        return setup.shift / dots(setup) to setup.top / dots(setup)
    }

    fun move(printer: Printer, right: Float, up: Float) {
        val setup = setup(printer)
        val limit = (MAX_OFFSET_MM * dots(setup)).roundToInt()
        setup.shift = (right * dots(setup)).roundToInt().coerceIn(-limit, limit)
        setup.top = (up * dots(setup)).roundToInt().coerceIn(-limit, limit)
        setup.changed = true
    }

    /** Mierzy etykiety: czarny znacznik na spodzie rolki albo przerwa między etykietami. */
    fun calibrate(printer: Printer, blackMark: Boolean): String = fresh(printer) { link ->
        if (link.variable("head.latch") == "open") throw PrinterProblem("Pokrywa drukarki jest otwarta.")
        val dpi = link.variable("head.resolution.in_dpi").toIntOrNull() ?: 203
        link.send("! U1 setvar \"media.type\" \"label\"\r\n")
        link.send("! U1 setvar \"media.sense_mode\" \"${if (blackMark) "bar" else "gap"}\"\r\n")
        link.send("! U1 setvar \"media.printmode\" \"tear off\"\r\n")
        // Najwyżej 80 mm szukania, żeby przy złym czujniku nie przewinęła pół rolki.
        link.send("^XA${if (blackMark) "^MNM" else "^MNY"}^MMT^ML${(80 * dpi / 25.4).toInt()}^JUS^XZ")
        link.variable("device.friendly_name")
        link.send("~JC")
        Thread.sleep(8_000)
        val length = link.variable("zpl.label_length").toIntOrNull()
        Journal.write("Kalibracja ${showMac(printer.mac)} (${if (blackMark) "znacznik" else "przerwa"}): $length")
        if (length == null) "Drukarka nie podała zmierzonej długości. Wydrukuj próbną etykietę."
        else "Zmierzona długość etykiety: ${"%.0f".format(length * 25.4 / dpi)} mm."
    }

    /** Czcionka ceny od nowa i etykieta próbna z czterema sposobami druku ceny. */
    fun priceTest(printer: Printer, today: LocalDate): String = fresh(printer) { link ->
        val setup = setup(printer)
        val before = link.query(LabelFont.ALL_FILES, "free")
        link.send(LabelFont.DELETE_OWN)
        link.variable("device.friendly_name")
        link.send(LabelFont.download(LabelFont.OWN_FILE, asset("IMCENA.TTF")))
        link.variable("device.friendly_name")
        if (!LabelFont.hasEmea(before)) link.send(LabelFont.download(LabelFont.EMEA_FILE, asset("IMP000.TTF")))
        useFonts(setup, link.query(LabelFont.ALL_FILES, "free", FONT_WAIT))
        readSetup(link, setup)
        link.send(LabelZpl.priceTest(setup.dpi, setup.font, today))
        link.variable("device.friendly_name")
        Journal.write("Test ceny na ${showMac(printer.mac)}: ${setup.font}")
        "Na dwóch ostatnich etykietach sprawdź cenę i polskie litery."
    }

    fun testLabel(printer: Printer, today: LocalDate) = print(printer, PriceLabel.sample(today))

    fun testSticker(printer: Printer, today: LocalDate) = print(printer, Sticker.sample(today))

    private fun setup(printer: Printer) = synchronized(setups) { setups.getOrPut(printer.mac) { Setup() } }

    private fun dots(setup: Setup) = setup.dpi / 25.4f

    private fun readSetup(link: BluetoothLink, setup: Setup) {
        if (setup.changed) return
        val values = link.variables(listOf("head.resolution.in_dpi", "zpl.left_position", "zpl.label_top")) ?: return
        setup.dpi = values[0].toIntOrNull()?.takeIf { it > 0 } ?: 203
        setup.shift = values[1].toIntOrNull() ?: return
        setup.top = values[2].toIntOrNull() ?: return
        setup.read = true
        if (setup.shift == 0 && setup.top == 0) {
            // Drukarka bez ustawienia dostaje położenie sprawdzone w sklepie.
            setup.shift = -(DEFAULT_OFFSET_MM * dots(setup)).roundToInt()
            setup.top = (DEFAULT_OFFSET_MM * dots(setup)).roundToInt()
            setup.changed = true
        }
    }

    private fun saveOffsets(link: BluetoothLink, printer: Printer, setup: Setup) {
        link.send("^XA^LS${setup.shift}^LT${setup.top}^JUS^XZ")
        link.variable("device.friendly_name")
        setup.changed = false
        Journal.write("Drukarka ${showMac(printer.mac)}: przesunięcie ${setup.shift}, ${setup.top}")
    }

    /** Fabrycznie drukarka wyłącza się po minucie, a w pracy z kolektorem to za krótko. */
    private fun keepAwake(link: BluetoothLink): String {
        val seconds = link.variable("power.inactivity_timeout").toIntOrNull() ?: return ""
        if (seconds in 1 until AWAKE_SECONDS) {
            link.send("! U1 setvar \"power.inactivity_timeout\" \"$AWAKE_SECONDS\"\r\n")
            Journal.write("Drukarka: samo wyłączenie po $seconds s zmienione na $AWAKE_SECONDS s")
        }
        return if (seconds == 0) "nigdy" else "po ${maxOf(seconds, AWAKE_SECONDS) / 60} min bez pracy"
    }

    /** Ładniejsza czcionka ceny w pamięci drukarki: raz na uruchomienie sprawdzona, a gdy jej brak, wysłana. */
    private fun prepareFont(link: BluetoothLink, printer: Printer, setup: Setup) {
        var files = link.query(LabelFont.ALL_FILES, "free")
        if (!LabelFont.hasEmea(files)) {
            Journal.write("Wysyłam czcionkę ceny na ${showMac(printer.mac)}")
            link.send(LabelFont.download(LabelFont.EMEA_FILE, asset("IMP000.TTF")))
            files = link.query(LabelFont.ALL_FILES, "free", FONT_WAIT)
        }
        if (!LabelFont.hasEmea(files) && !LabelFont.hasOwn(files)) {
            link.send(LabelFont.download(LabelFont.OWN_FILE, asset("IMCENA.TTF")))
            files = link.query(LabelFont.ALL_FILES, "free", FONT_WAIT)
        }
        useFonts(setup, files)
        Journal.write("Czcionka ceny na ${showMac(printer.mac)}: ${setup.font}. Pliki: ${oneLine(files).take(500)}")
    }

    private fun useFonts(setup: Setup, files: String) {
        setup.font = when {
            LabelFont.hasEmea(files) -> PriceFont.EMEA
            LabelFont.hasOwn(files) -> PriceFont.OWN
            else -> PriceFont.PRINTER
        }
        setup.fontChecked = true
    }

    private fun asset(name: String) = context.assets.open(name).use { it.readBytes() }

    // ---- połączenie ----

    /** Trzymane połączenie nie żyje (drukarka wyłączona i włączona): łączymy się raz od nowa. */
    private class DeadLink : IOException("połączenie nie odpowiada")

    private var reused = false

    @Synchronized
    private fun <T> withLink(printer: Printer, job: (BluetoothLink) -> T): T {
        idle?.cancel()
        while (true) {
            val link = kept?.takeIf { keptMac == printer.mac }
            reused = link != null
            val used = link ?: run {
                release()
                BluetoothLink.connect(context, printer.mac, printer.pin).also {
                    kept = it
                    keptMac = printer.mac
                    primed = false
                }
            }
            try {
                val result = job(used)
                scheduleRelease()
                return result
            } catch (problem: PrinterProblem) {
                // Otwarta pokrywa, brak etykiet: połączenie jest dobre, zostaje na kolejną próbę.
                scheduleRelease()
                throw problem
            } catch (error: IOException) {
                drop()
                Journal.write("Drukarka ${showMac(printer.mac)}: ${error.message}")
                if (!reused) throw PrinterProblem("Połączenie z drukarką zostało przerwane.")
            }
        }
    }

    /** Osobne połączenie dla sprawdzania, kalibracji i testu. */
    @Synchronized
    private fun <T> fresh(printer: Printer, job: (BluetoothLink) -> T): T {
        release()
        try {
            return BluetoothLink.connect(context, printer.mac, printer.pin).use(job)
        } catch (error: IOException) {
            Journal.write("Drukarka ${showMac(printer.mac)}: ${error.message}")
            throw PrinterProblem("Połączenie z drukarką zostało przerwane.")
        }
    }

    private fun scheduleRelease() {
        idle = timer.schedule(KEEP_LINK) { release() }
    }

    /** Odpowiedź drukarki przed rozłączeniem: bez niej rozłączenie ucinało ostatnią etykietę. */
    @Synchronized
    fun release() {
        try {
            kept?.variable("device.friendly_name")
        } catch (_: IOException) {
            // Połączenie już nie żyje.
        }
        drop()
    }

    private fun drop() {
        kept?.close()
        kept = null
        keptMac = ""
    }

    companion object {
        const val MAX_OFFSET_MM = 10f
        const val OFFSET_STEP_MM = 0.5f
        private const val DEFAULT_OFFSET_MM = 3f
        private const val AWAKE_SECONDS = 3600
        private const val KEEP_LINK = 45_000L
        private const val FONT_WAIT = 30_000L
        private val MEDIA_TYPES = mapOf(
            "web" to "z przerwą", "mark" to "z czarnym znacznikiem", "continuous" to "papier ciągły",
        )
    }
}
