package app.retilo.collector.core

import java.io.File
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDateTime
import java.util.UUID

/**
 * Co serwer robi z listy od razu przy wysyłce: protokół 1-6 (numery jak ProtocolKind na serwerze), zamówienie albo
 * inwentaryzacja.
 */
object ListOutputs {
    const val ORDER = "order"
    const val INVENTORY = "inventory"

    /** MM: przed wysyłką trzeba wybrać sklep, na który idzie towar. */
    const val TRANSFER = "6"

    val PROTOCOLS = listOf("Likwidacje", "Potrzeby sklepu", "Reklama", "Darowizna", "Reprezentacja", "MM")

    fun label(output: String): String = when (output) {
        ORDER -> "Zamówienie"
        INVENTORY -> "Inwentaryzacja"
        else -> output.toIntOrNull()?.let { PROTOCOLS.getOrNull(it - 1) }?.let { "Protokół „$it”" } ?: "Plik $output"
    }
}

/** Sklep, na który można zrobić MM: numer dla serwera i nazwa dla człowieka. */
data class TransferStore(val number: String, val name: String) {
    val label: String get() = "$number $name".trimEnd()

    companion object {
        /** Odpowiedź /transfer-stores: store.1.number, store.1.name, … */
        fun parse(answer: Map<String, String>): List<TransferStore> = generateSequence(1) { it + 1 }
            .map { answer["store.$it.number"].orEmpty() to answer["store.$it.name"].orEmpty() }
            .takeWhile { (number) -> number.isNotEmpty() }.map { (number, name) -> TransferStore(number, name) }.toList()

        /** Zapis w ustawieniach: sklep w wierszu. */
        fun format(stores: List<TransferStore>): String = stores.joinToString("\n") { "${it.number}\t${it.name}" }

        fun read(text: String): List<TransferStore> = text.lineSequence().filter { '\t' in it }
            .map { TransferStore(it.substringBefore('\t'), it.substringAfter('\t')) }.toList()
    }
}

/** Pozycja listy na kolektorze razem z tym, co z niej już wysłano. */
interface ListLine {
    val itm8: String

    /** Zmieniona od ostatniej wysyłki. */
    val unsent: Boolean

    /** Wysłana, potem usunięta: czeka tylko na wysłanie zmiany, na liście jej nie widać. */
    val hidden: Boolean

    fun save(): String

    /** Linia do wysłania: sama zmiana od ostatniej wysyłki. */
    fun change(): String

    fun sent(): ListLine
}

/**
 * Zeskanowany kod z wpisaną ilością. Na liście ilość jest w jednostce głównego kodu artykułu: 8 puszek z czteropaka
 * (przelicznik 1/4) to 2. [sent] to wpisana ilość, która już poszła.
 */
data class ProtocolLine(
    override val itm8: String,
    val code: String,
    val ean: String,
    val name: String,
    val brand: String,
    val entered: BigDecimal = BigDecimal.ZERO,
    val numerator: Int = 1,
    val denominator: Int = 1,
    val sent: BigDecimal = BigDecimal.ZERO,
    /** Rejon nomenklatury (2 cyfry) do nazwy listy. */
    val region: String = "",
    val cadencier: Boolean = false,
    /**
     * Pozycja listy do liczenia: policzone 0 to też wynik, więc zostaje na liście i idzie na serwer. Niewysłana ma
     * [sent] równe [NOT_SENT], bo 0 znaczyłoby „wysłano 0”.
     */
    val counting: Boolean = false,
) : ListLine {
    val quantity: BigDecimal get() = convert(entered, numerator, denominator)

    val converted: Boolean get() = numerator != denominator

    /** Ten sam artykuł liczony w tej samej jednostce (sztuki i wielopaki osobno). */
    fun sameAs(other: ProtocolLine): Boolean =
        itm8 == other.itm8 && numerator.toLong() * other.denominator == other.numerator.toLong() * denominator

    override val unsent get() = entered.compareTo(sent) != 0
    override val hidden get() = entered.signum() == 0 && !counting

    private fun text(amount: BigDecimal) = listOf(
        itm8, code, ean, oneLine(name), oneLine(brand), plainNumber(amount),
        plainNumber(convert(amount, numerator, denominator)), "$numerator/$denominator",
    ).joinToString("\t")

    override fun save() = text(entered) + "\t" + plainNumber(sent) + "\t" + region + "\t" + (if (cadencier) "1" else "")

    override fun change() = text(if (counting) entered else entered - sent)

    override fun sent() = copy(sent = entered)

    companion object {
        val NOT_SENT: BigDecimal = BigDecimal.ONE.negate()

        fun convert(entered: BigDecimal, numerator: Int, denominator: Int): BigDecimal =
            (entered * BigDecimal(numerator)).over(BigDecimal(denominator)).rounded(3)

        fun parse(text: String): ProtocolLine? {
            val f = text.split('\t')
            if (f.size < 11) return null
            val ratio = f[7].split('/')
            return ProtocolLine(
                itm8 = f[0], code = f[1], ean = f[2], name = f[3], brand = f[4],
                entered = f[5].toBigDecimalOrNull() ?: return null,
                numerator = ratio[0].toIntOrNull() ?: return null,
                denominator = ratio.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null,
                sent = f[8].toBigDecimalOrNull() ?: BigDecimal.ZERO,
                region = f[9], cadencier = f[10] == "1",
            )
        }
    }
}

/** Co odpowiedział serwer na wysyłkę: opis dla pracownika i czy trzeba na coś zwrócić uwagę. */
class SendResult(val note: String, val problem: Boolean = false)

/** Wysyła zamknięty plik na serwer; [fields] to pola formularza bez identyfikatora i linii. */
typealias Post = (path: String, form: Map<String, String>) -> Map<String, String>

/**
 * Lista na kolektorze, zapisywana po każdej zmianie. Wysyłka idzie tylko po „Wyślij” i zabiera same zmiany od
 * poprzedniej. Bez sieci zamknięta wysyłka czeka i idzie, gdy kolektor znów ma Wi-Fi. Każda ma swój identyfikator,
 * więc powtórzona niczego nie dubluje. Wysłana i niezmieniona lista znika sama po [KEEP_SENT], a wyczyszczoną da się
 * przywrócić.
 */
abstract class ListStore<L : ListLine>(protected val folder: File, baseName: String) {
    private val file = File(folder, "$baseName.txt")
    private val backup = File(folder, "$baseName-wyczyszczona.txt")
    private val outbox = File(folder, "$baseName-do-wyslania")
    private val archive = File(folder, "$baseName-wyslane")

    protected val lines = ArrayList<L>()
    private var started = ""

    /** Kiedy lista poszła ostatnio do retilo. */
    var sentAt: LocalDateTime? = null
        private set

    /** Odpowiedź serwera na ostatnią wysyłkę. */
    var lastResult: SendResult? = null
        private set

    // Przywrócona ręcznie nie znika sama, dopóki nie pójdzie znowu: inaczej stara data wysyłki czyściła ją od razu.
    private var restored = false

    // Wysyłka zapisana razem z listą: po przerwaniu w połowie wiadomo, czy plik z outboxu jest już z niej zdjęty.
    private var sending = ""

    protected abstract fun parseLine(text: String): L?
    protected abstract fun post(id: String, startedAt: String, header: Map<String, String>, body: String, post: Post):
        SendResult

    protected open fun readHeader(values: Map<String, String>) {}
    protected open fun header(): Map<String, String> = emptyMap()
    protected open fun cleared(now: LocalDateTime) {}
    protected open val keepEmpty: Boolean get() = false

    /** Widoczne pozycje od ostatnio dodanej. */
    val visible: List<L> @Synchronized get() = lines.filterNot { it.hidden }

    val count: Int @Synchronized get() = lines.count { !it.hidden }

    /** Są zmiany, których retilo jeszcze nie ma. */
    val unsent: Boolean @Synchronized get() = lines.any { it.unsent }

    /** Zatwierdzone wysyłki, które jeszcze nie doszły. */
    val waiting: List<File>
        get() = outbox.listFiles { file -> file.name.endsWith(".txt") }?.sortedBy { it.lastModified() }.orEmpty()

    val canRestore: Boolean @Synchronized get() = lines.isEmpty() && backup.exists()

    @Synchronized
    fun load() {
        readFrom(file)
        // Przerwane „Wyślij”: plik z numerem zapisanym w liście jest już z niej zdjęty, inny nie zdążył.
        outbox.listFiles { file -> file.name.endsWith(".tmp") }?.forEach { left ->
            val id = left.name.removeSuffix(".tmp")
            if (id == sending) left.replaceTo(File(outbox, "$id.txt")) else left.delete()
        }
    }

    /** Zamyka do wysłania same zmiany od poprzedniej wysyłki; false, gdy nie ma czego wysłać. */
    @Synchronized
    protected fun close(extra: Map<String, String>, now: LocalDateTime): Boolean {
        val changed = lines.filter { it.unsent }
        if (changed.isEmpty()) return false
        val id = UUID.randomUUID().toString()
        val text = StringBuilder(Pairs.format(mapOf("started" to started.ifEmpty { stamp(now) }) + extra)).append('\n')
        // Od pierwszej zeskanowanej, a na kolektorze lista jest od ostatniej.
        for (line in changed.asReversed()) text.append(line.change()).append('\n')
        val closed = File(outbox, "$id.tmp")
        outbox.mkdirs()
        closed.writeText(text.toString())
        @Suppress("UNCHECKED_CAST")
        val rest = lines.filterNot { it.hidden }.map { it.sent() as L }
        lines.clear()
        lines.addAll(rest)
        restored = false
        sending = id
        save()
        closed.replaceTo(File(outbox, "$id.txt"))
        return true
    }

    /** Wysyła jedną zamkniętą wysyłkę; potwierdzona trafia do wysłanych. */
    fun send(closed: File, post: Post, now: LocalDateTime) {
        val text = closed.readText()
        val split = text.indexOf("\n\n")
        if (split < 0) {
            Journal.write("Uszkodzona wysyłka ${closed.name}, odkładam")
            archive.mkdirs()
            closed.replaceTo(File(archive, closed.name))
            return
        }
        val header = Pairs.parse(text.substring(0, split))
        val body = text.substring(split + 2)
        val result = post(closed.name.removeSuffix(".txt"), header["started"].orEmpty(), header - "started", body, post)
        archive.mkdirs()
        closed.replaceTo(File(archive, closed.name))
        archive.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEPT_SENT)?.forEach { it.delete() }
        synchronized(this) {
            sentAt = now
            lastResult = result
            save()
        }
    }

    /** Wysłana i niezmieniona lista po [KEEP_SENT] znika, z możliwością przywrócenia. */
    @Synchronized
    fun clearIfOld(now: LocalDateTime): Boolean {
        val sent = sentAt ?: return false
        if (lines.isEmpty() || restored || waiting.isNotEmpty() || unsent || Duration.between(sent, now) < KEEP_SENT) {
            return false
        }
        reset(now)
        return true
    }

    /** Czyści listę; poprzednia zostaje w pliku do przywrócenia. */
    @Synchronized
    fun reset(now: LocalDateTime) {
        if (lines.isEmpty()) return
        backup.writeSafely(content())
        lines.clear()
        sentAt = null
        lastResult = null
        restored = false
        cleared(now)
        save()
    }

    @Synchronized
    fun restore() {
        if (!canRestore) return
        readFrom(backup)
        restored = true
        save()
        backup.delete()
    }

    /** Nowa lista zaczyna się z pierwszą pozycją. */
    protected fun begin(now: LocalDateTime) {
        if (lines.isNotEmpty()) return
        started = stamp(now)
        sentAt = null
        lastResult = null
    }

    protected fun save() {
        if (lines.isEmpty() && !keepEmpty) file.delete() else file.writeSafely(content())
    }

    private fun content(): String {
        val header = linkedMapOf(
            "started" to started, "sent" to stamp(sentAt), "restored" to (if (restored) "1" else ""),
            "sending" to sending, "note" to lastResult?.note.orEmpty(),
            "problem" to (if (lastResult?.problem == true) "1" else ""),
        )
        return Pairs.format(header + header()) + "\n" + lines.joinToString("") { it.save() + "\n" }
    }

    private fun readFrom(source: File) {
        lines.clear()
        started = ""
        sentAt = null
        lastResult = null
        restored = false
        sending = ""
        if (!source.exists()) return
        val text = source.readText()
        val split = text.indexOf("\n\n")
        val header = Pairs.parse(if (split < 0) text else text.substring(0, split))
        started = header["started"].orEmpty()
        sentAt = parseStamp(header["sent"].orEmpty())
        restored = header["restored"] == "1"
        sending = header["sending"].orEmpty()
        lastResult = header["note"]?.takeIf(String::isNotEmpty)?.let { SendResult(it, header["problem"] == "1") }
        readHeader(header)
        if (split < 0) return
        text.substring(split + 2).lineSequence().filter(String::isNotEmpty).mapNotNullTo(lines, ::parseLine)
    }

    companion object {
        val KEEP_SENT: Duration = Duration.ofHours(2)
        private const val KEPT_SENT = 20
    }
}

/** Jedna z list; do retilo idzie z nazwą. [key] to nazwa folderu listy. */
class ProtocolStore(val key: String, folder: File) : ListStore<ProtocolLine>(folder, "lista") {
    /** Własna nazwa; pusta = nazwa sama z rejonów i ilości. */
    var name = ""
        private set

    var number = 1
        private set
    var created: LocalDateTime? = null
        private set

    /** Kiedy lista została usunięta z wyboru list. */
    var removed: LocalDateTime? = null
        private set

    /** Lista z trybu inwentaryzacji: same policzone ilości, także 0. */
    var inventory = false
        private set

    /**
     * Wysłana jako inwentaryzacja albo MM: zamknięta, bo do Mercalys wchodzi raz, a dopisana ilość policzyłaby towar
     * drugi raz. Dalszy towar idzie na nową listę.
     */
    var locked = false
        private set

    /** Zamknięta lista poszła jako MM do innego sklepu, a nie jako inwentaryzacja. */
    var transferred = false
        private set

    override val keepEmpty get() = true

    /** Usunięta i bez niczego do wysłania: nie ma jej wśród list. */
    val gone: Boolean get() = removed != null && count == 0 && waiting.isEmpty()

    val title: String get() = name.ifEmpty { autoName.ifEmpty { "Lista $number" } }

    /** Np. „Rej. 01, 14, 26+ · 37 szt.”: rejony z największą ilością (najwyżej trzy) i ilość razem. */
    val autoName: String
        get() {
            val shown = visible
            if (shown.isEmpty()) return ""
            val regions = shown.filter { it.region.isNotEmpty() }.groupBy { it.region }
                .mapValues { (_, lines) -> lines.sumOf { it.quantity } }.entries
                .sortedWith(compareByDescending<Map.Entry<String, BigDecimal>> { it.value }.thenBy { it.key })
                .map { it.key }
            val total = showNumber(shown.sumOf { it.quantity }) + " szt."
            if (regions.isEmpty()) return total
            return "Rej. " + regions.take(MAX_REGIONS).joinToString(", ") + (if (regions.size > MAX_REGIONS) "+" else "") +
                " · " + total
        }

    /** Żadna pozycja nie poszła jeszcze w tej ilości. */
    val nothingSent: Boolean @Synchronized get() = lines.all { it.sent.signum() <= 0 }

    @Synchronized
    fun start(listNumber: Int, now: LocalDateTime, forInventory: Boolean = false) {
        number = listNumber
        inventory = forInventory
        locked = false
        transferred = false
        created = now
        removed = null
        name = ""
        save()
    }

    @Synchronized
    fun rename(value: String) {
        name = oneLine(value).trim().take(MAX_NAME)
        save()
    }

    /** Pusta lista schodzi z wyboru list. */
    @Synchronized
    fun discard(now: LocalDateTime) {
        if (count == 0 && !unsent) {
            removed = now
            save()
        }
    }

    @Synchronized
    fun enteredOf(wanted: ProtocolLine): BigDecimal = lines.firstOrNull { it.sameAs(wanted) }?.entered ?: BigDecimal.ZERO

    /** Artykuł na tej liście we wszystkich jednostkach (sztuki i wielopaki to osobne pozycje). */
    @Synchronized
    fun ofArticle(itm8: String): List<ProtocolLine> = lines.filter { it.itm8 == itm8 && !it.hidden }

    @Synchronized
    fun known(wanted: ProtocolLine): ProtocolLine? = lines.firstOrNull { it.sameAs(wanted) && !it.hidden }

    /** Dodaje ilość do pozycji (albo nową) i przenosi ją na początek. */
    @Synchronized
    fun add(added: ProtocolLine, now: LocalDateTime) {
        begin(now)
        removed = null
        val at = lines.indexOfFirst { it.sameAs(added) }
        val line = if (at < 0) fresh(added) else lines.removeAt(at).let {
            it.copy(entered = it.entered + added.entered, cadencier = added.cadencier)
        }
        lines.add(0, line)
        save()
    }

    private fun fresh(line: ProtocolLine) = if (inventory) line.copy(counting = true, sent = ProtocolLine.NOT_SENT) else line

    /** Zdejmuje pozycję z listy; już wysłaną zeruje, żeby poszła zmiana. */
    @Synchronized
    fun remove(target: ProtocolLine) {
        if (!inventory) return change(target, BigDecimal.ZERO)
        lines.removeAll { it.sameAs(target) }
        save()
    }

    /** Poprawiona ilość; na zwykłej liście 0 zdejmuje pozycję z listy (wysłana czeka na wysłanie zmiany). */
    @Synchronized
    fun change(target: ProtocolLine, entered: BigDecimal) {
        val at = lines.indexOfFirst { it.sameAs(target) }
        if (at < 0) return
        if (!inventory && entered.signum() == 0 && lines[at].sent.signum() == 0) lines.removeAt(at)
        else lines[at] = lines[at].copy(entered = entered)
        save()
    }

    /** Cofnięcie usunięcia pozycji: wraca z ilością sprzed usunięcia. */
    @Synchronized
    fun putBack(line: ProtocolLine, position: Int) {
        val at = lines.indexOfFirst { it.sameAs(line) }
        if (at >= 0) lines[at] = lines[at].copy(entered = line.entered)
        else lines.add(position.coerceIn(0, lines.size), line)
        save()
    }

    /**
     * Cała lista jeszcze raz do wysłania, w pełnej ilości, także bez zmian. Usunięte po wysyłce wypadają, bo poszłyby
     * z ujemną ilością. Serwer dostaje ją jako nową listę.
     */
    @Synchronized
    fun markAllUnsent(): Int {
        val rest = lines.filterNot { it.hidden }.map { it.copy(sent = if (it.counting) ProtocolLine.NOT_SENT else BigDecimal.ZERO) }
        lines.clear()
        lines.addAll(rest)
        save()
        return rest.size
    }

    /**
     * Wysyłka zmian z nazwą listy z tej chwili. [output]: co serwer ma z niej zrobić, pusty = sama lista. [print]
     * (protokół i inwentaryzacja): liczba kopii wydruku, 0 = bez, pusty = bez wprowadzania w Mercalys. Inwentaryzacja
     * i MM to zawsze cała lista i tylko raz. [store]: sklep, na który idzie MM.
     */
    @Synchronized
    fun prepareSend(output: String, print: String, now: LocalDateTime, store: TransferStore? = null): Boolean {
        if (output == ListOutputs.INVENTORY || output == ListOutputs.TRANSFER) {
            if (locked || markAllUnsent() == 0) return false
            locked = true
            transferred = output == ListOutputs.TRANSFER
        }
        return close(
            buildMap {
                put("name", title)
                if (output.isNotEmpty()) put("output", output)
                if (print.isNotEmpty()) put("print", print)
                if (store != null) {
                    put("target", store.number)
                    put("targetName", store.label)
                }
            },
            now,
        )
    }

    override fun post(id: String, startedAt: String, header: Map<String, String>, body: String, post: Post): SendResult {
        val output = header["output"].orEmpty()
        val print = header["print"].orEmpty()
        val answer = post(
            "/api/collector/lists",
            buildMap {
                put("id", id)
                put("started", startedAt)
                put("name", header["name"].orEmpty())
                if (output.isNotEmpty()) put("output", output)
                if (print.isNotEmpty()) put("print", print)
                header["target"]?.let { put("target", it) }
                put("lines", body)
            },
        )
        if (output.isEmpty()) return SendResult("Lista jest w retilo: Kolektory, Dane z kolektorów.")
        val outcome = answer["output"].orEmpty()
        val macro = answer["macro"].orEmpty()
        if (output == ListOutputs.TRANSFER) {
            return if (outcome == "ok") SendResult(
                "MM na ${header["targetName"].orEmpty()}: komputer sklepu utworzy ją w Mercalys" +
                    (if (print == "0") "." else " i wydrukuje.") + " Drugi sklep już ją widzi.",
            ) else SendResult("MM jeszcze nie ruszyła: ${outcome.trimEnd('.')}.", true)
        }
        val label = ListOutputs.label(output)
        if (outcome != "ok") {
            return SendResult("$label: pliku nie zrobiono, $outcome Zrób go w retilo: Kolektory, Dane z kolektorów.", true)
        }
        // Bez makra plik nie idzie na komputer sklepu: czeka w retilo, aż ktoś go wgra.
        if (output == ListOutputs.INVENTORY && macro.isNotEmpty()) {
            return if (macro == "ok") SendResult("Komputer sklepu wczyta ją do Mercalys" + if (print == "0") "." else " i wydrukuje.")
            else SendResult("Nie wczytano do Mercalys: ${macro.trimEnd('.')}. Lista czeka w retilo: Kolektory, Inwentaryzacje.", true)
        }
        val done = "$label: plik poszedł na komputer sklepu."
        return when (macro) {
            "" -> SendResult(done)
            "ok" -> SendResult("$done Komputer sklepu wprowadzi go w Mercalys" + if (print == "0") "." else " i wydrukuje.")
            else -> SendResult("$done Nie wprowadzi go w Mercalys: $macro", true)
        }
    }

    // Nagłówek z rodzajem listy jest w pliku przed pozycjami.
    override fun parseLine(text: String) = ProtocolLine.parse(text)?.copy(counting = inventory)

    override fun cleared(now: LocalDateTime) {
        removed = now
    }

    override fun readHeader(values: Map<String, String>) {
        name = values["name"].orEmpty()
        number = values["number"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        created = parseStamp(values["created"].orEmpty())
        removed = parseStamp(values["removed"].orEmpty())
        inventory = values["inventory"] == "1"
        locked = values["locked"] == "1"
        transferred = values["transferred"] == "1"
    }

    override fun header() = mapOf(
        "name" to name, "number" to number.toString(), "created" to stamp(created), "removed" to stamp(removed),
        "inventory" to (if (inventory) "1" else ""), "locked" to (if (locked) "1" else ""),
        "transferred" to (if (transferred) "1" else ""),
    )

    companion object {
        const val MAX_NAME = 40
        private const val MAX_REGIONS = 3
        val KEEP_REMOVED: Duration = Duration.ofDays(7)
    }
}
