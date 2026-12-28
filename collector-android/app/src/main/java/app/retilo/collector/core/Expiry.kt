package app.retilo.collector.core

import java.io.File
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

/** Otwarta partia artykułu na półce. */
data class ExpiryBatch(
    val id: String,
    val itm8: String,
    val expiry: LocalDate,
    val quantity: BigDecimal,
    val discounted: Boolean,
    /** B = dostawa z bazy, C = kolektor, W = przeglądarka. */
    val source: String,
    val confirmed: Boolean,
)

/** Pozycja obchodu: partia w oknie alertu, po kolei na trasie. */
data class RoundItem(
    val batchId: String,
    val itm8: String,
    val ean: String,
    val name: String,
    val brand: String,
    val expiry: LocalDate,
    val quantity: BigDecimal,
    /** H leży na półce, M do sprawdzenia, L prawdopodobnie zeszło. */
    val risk: String,
    val discounted: Boolean,
    val sold: String,
    val shelfId: String,
    val done: Boolean = false,
)

/** Regał albo paleta z mapy sklepu (kod R + 6 cyfr naklejony na regale). */
class MapRack(val id: String, val code: String, val name: String, val aisle: String, val kind: String) {
    val shelfWord get() = if (kind == "SPLIT_PALLET") "Część" else "Półka"
}

/** Półka albo część palety (kod P + 6 cyfr). */
class MapShelf(val id: String, val code: String, val rackId: String, val position: Int)

data class ShelfProduct(val itm8: String, val ean: String, val name: String)

/** Obchód wysłany z przeglądarki na ten kolektor. */
data class Round(val id: String, val name: String, val items: List<RoundItem>) {
    val open get() = items.filterNot { it.done }
}

enum class RoundAction(val key: String) {
    DEPLETED("DEPLETED"), DISCOUNTED("DISCOUNTED"), WRITTEN_OFF("WRITTEN_OFF")
}

/**
 * Daty ważności bez sieci. Kolektor ma u siebie reguły, partie, mapę półek i obchody, a akcje z sali dopisuje do
 * kolejki, która idzie przy najbliższym połączeniu. Każda akcja ma swój identyfikator, więc powtórzona wysyłka niczego
 * nie dubluje.
 */
class Expiry(private val folder: File) {
    private val dataFile = File(folder, "daty.txt")
    private val versionFile = File(folder, "daty-wersja.txt")
    private val actionsFile = File(folder, "akcje.txt")
    private val finishedFile = File(folder, "obchody-koniec.txt")

    var enabled = false
        private set
    private val askByCode = HashMap<String, Boolean>()
    private val askByItm8 = HashMap<String, Boolean>()
    private val batches = HashMap<String, MutableList<ExpiryBatch>>()
    private val loadedRounds = ArrayList<Round>()
    private val racks = HashMap<String, MapRack>()
    private val shelves = HashMap<String, MapShelf>()
    private val products = HashMap<String, MutableList<ShelfProduct>>()

    /** Akcje właśnie wysyłane: nie da się ich już cofnąć na kolektorze. */
    private var inFlight: Set<String> = emptySet()

    val rounds: List<Round> @Synchronized get() = loadedRounds.toList()

    val waitingActions: Int @Synchronized get() = actionsFile.linesOrEmpty().size + finishedFile.linesOrEmpty().size

    interface Server {
        fun shelfEnabled(): Boolean
        fun sendActions(lines: String)
        fun finishRound(id: String)

        /** Dane i ich wersja. */
        fun data(): Pair<String, String>
        fun round(id: String): String
    }

    /**
     * Wysyła akcje z sali i pobiera świeże dane; true, gdy coś się zmieniło. [shelf]: „1” albo „0” ze stanu serwera,
     * pusty = trzeba zapytać osobno. [version]: wersja danych na serwerze; ta sama co u nas = nie ma czego pobierać.
     */
    fun sync(server: Server, shelf: String, version: String): Boolean {
        val now = if (shelf.isEmpty()) server.shelfEnabled() else shelf == "1"
        if (!now) {
            if (!enabled) return false
            synchronized(this) {
                dataFile.writeSafely("E\t0\n")
                versionFile.delete()
                load()
            }
            return true
        }
        var changed = !enabled
        // Najpierw wyniki z sali, potem świeże dane, w których są już policzone.
        val actions = synchronized(this) { actionsFile.linesOrEmpty().also { inFlight = it.toHashSet() } }
        if (actions.isNotEmpty()) {
            try {
                server.sendActions(actions.joinToString("\n", postfix = "\n"))
                synchronized(this) {
                    // Akcje dopisane w trakcie wysyłki zostają.
                    rewrite(actionsFile, actionsFile.linesOrEmpty().filterNot { it in inFlight })
                }
            } finally {
                synchronized(this) { inFlight = emptySet() }
            }
            changed = true
        }
        for (id in synchronized(this) { finishedFile.linesOrEmpty() }) {
            server.finishRound(id)
            synchronized(this) {
                roundFile(id).delete()
                rewrite(finishedFile, finishedFile.linesOrEmpty() - id)
            }
            changed = true
        }
        val stored = versionFile.linesOrEmpty().firstOrNull().orEmpty()
        if (!changed && version.isNotEmpty() && version == stored) return false
        val (data, received) = server.data()
        val lines = data.lines().filter(String::isNotBlank)
        // Obchód pobiera się raz: na kolektorze zmienia się już tylko od akcji z sali.
        val waiting = lines.map { it.split('\t') }.filter { it[0] == "O" && it.size >= 2 }.map { it[1] }
        for (id in waiting) if (!roundFile(id).exists()) roundFile(id).writeSafely(server.round(id))
        synchronized(this) {
            // Obchód anulowany w przeglądarce znika z kolektora.
            folder.listFiles { file -> file.name.startsWith(ROUND) && file.name.endsWith(".txt") }
                ?.filter { it.name.removePrefix(ROUND).removeSuffix(".txt") !in waiting }?.forEach { it.delete() }
            dataFile.writeSafely((listOf("E\t1") + lines).joinToString("\n", postfix = "\n"))
            versionFile.writeSafely(received)
            load()
        }
        return true
    }

    @Synchronized
    fun load() {
        enabled = false
        askByCode.clear()
        askByItm8.clear()
        batches.clear()
        loadedRounds.clear()
        racks.clear()
        shelves.clear()
        products.clear()
        val finished = finishedFile.linesOrEmpty()
        for (line in dataFile.linesOrEmpty()) {
            val f = line.split('\t')
            when {
                f[0] == "E" -> enabled = f.getOrNull(1) == "1"
                f[0] == "R" && f.size >= 5 ->
                    if (f[1] == "I") askByItm8[key(f[2])] = f[4] == "1" else askByCode[f[2]] = f[4] == "1"
                f[0] == "B" && f.size >= 8 -> {
                    val day = parseDay(f[3])
                    val quantity = decimalOrNull(f[4])
                    if (day != null && quantity != null) {
                        add(ExpiryBatch(f[1], key(f[2]), day, quantity, f[5] == "D", f[6], f[7] == "1"))
                    }
                }
                f[0] == "K" && f.size >= 8 -> racks[f[1]] = MapRack(f[1], f[2], f[3], f[4], f[5])
                f[0] == "S" && f.size >= 5 -> shelves[f[1]] = MapShelf(f[1], f[2], f[3], f[4].toIntOrNull() ?: 1)
                f[0] == "P" && f.size >= 5 -> on(f[1]).add(ShelfProduct(key(f[2]), f[3], f[4]))
                f[0] == "O" && f.size >= 3 && f[1] !in finished -> loadedRounds.add(Round(f[1], f[2], readRound(f[1])))
            }
        }
        // Akcje jeszcze niewysłane: zamknięte partie znikają z obchodu, nowe stają się partiami na półce.
        for (action in actionsFile.linesOrEmpty()) replay(action.split('\t'))
    }

    private fun readRound(id: String): List<RoundItem> = roundFile(id).linesOrEmpty().mapNotNull { line ->
        val f = line.split('\t')
        if (f[0] != "L" || f.size < 15) return@mapNotNull null
        RoundItem(
            batchId = f[2], itm8 = key(f[3]), ean = f[4], name = f[5], brand = f[6],
            expiry = parseDay(f[8]) ?: return@mapNotNull null, quantity = decimalOrNull(f[9]) ?: return@mapNotNull null,
            risk = f[11], discounted = f[13] == "D", sold = f[14], shelfId = f.getOrElse(15) { "" },
        )
    }

    private fun add(batch: ExpiryBatch) {
        batches.getOrPut(batch.itm8) { ArrayList() }.add(batch)
    }

    private fun on(shelfId: String) = products.getOrPut(shelfId) { ArrayList() }

    /** Skutek niewysłanej akcji na danych w pamięci. */
    private fun replay(f: List<String>) {
        if (f.size < 9) return
        val action = f[1]
        val itm8 = key(f[3])
        when (action) {
            "SHELF_CLEAR" -> on(f[2]).clear()
            "SHELF_REMOVE" -> on(f[2]).removeAll { it.itm8 == itm8 }
            "SHELF_ADD" -> if (on(f[2]).none { it.itm8 == itm8 }) {
                on(f[2]).add(ShelfProduct(itm8, f.getOrElse(9) { "" }, f.getOrElse(10) { itm8 }))
            }
            "NEW" -> {
                val day = parseDay(f[4])
                val quantity = decimalOrNull(f[5])
                if (day != null && quantity != null) add(ExpiryBatch("", itm8, day, quantity, false, "C", true))
            }
            else -> {
                if (action != "CONFIRM") {
                    loadedRounds.replaceAll { round ->
                        round.copy(items = round.items.map { if (it.batchId == f[2]) it.copy(done = true) else it })
                    }
                }
                for (list in batches.values) {
                    val at = list.indexOfFirst { it.id == f[2] }
                    if (at < 0) continue
                    val batch = list[at]
                    when (action) {
                        "DEPLETED", "WRITTEN_OFF" -> list.removeAt(at)
                        "DISCOUNTED" -> list[at] = batch.copy(discounted = true)
                        "ADJUST" -> list[at] = batch.copy(quantity = decimalOrNull(f[5]) ?: batch.quantity)
                        "CONFIRM" -> list[at] = batch.copy(
                            confirmed = true, expiry = parseDay(f[4]) ?: batch.expiry,
                            quantity = decimalOrNull(f[5]) ?: batch.quantity,
                        )
                    }
                }
            }
        }
    }

    // ---- mapa ----

    fun rack(id: String?): MapRack? = synchronized(this) { racks[id] }

    fun shelf(id: String?): MapShelf? = synchronized(this) { shelves[id] }

    @Synchronized
    fun rackByCode(code: String): MapRack? = racks.values.firstOrNull { it.code.isNotEmpty() && it.code == code }

    @Synchronized
    fun shelfByCode(code: String): MapShelf? = shelves.values.firstOrNull { it.code.isNotEmpty() && it.code == code }

    /** Półki regału od najniższej. */
    @Synchronized
    fun shelvesOf(rackId: String): List<MapShelf> = shelves.values.filter { it.rackId == rackId }.sortedBy { it.position }

    /** „Regał A1 · półka 2”, bez alejki. */
    fun place(shelf: MapShelf?): String {
        if (shelf == null) return "Bez miejsca na mapie"
        val rack = rack(shelf.rackId) ?: return "Półka ${shelf.position}"
        return if (rack.kind == "PALLET") rack.name else "${rack.name} · ${rack.shelfWord.lowercase()} ${shelf.position}"
    }

    fun aisle(shelf: MapShelf?): String = rack(shelf?.rackId)?.aisle.orEmpty()

    @Synchronized
    fun productsOn(shelfId: String): List<ShelfProduct> = products[shelfId].orEmpty().toList()

    // ---- praca na sali ----

    /** Otwarte partie artykułu, od najkrótszej daty. */
    @Synchronized
    fun openOf(itm8: String): List<ExpiryBatch> = batches[key(itm8)].orEmpty().sortedBy { it.expiry }

    /** Czy pytać o stare sztuki: reguła artykułu albo najbardziej szczegółowej nomenklatury. */
    @Synchronized
    fun askLegacy(itm8: String, subfamily: String): Boolean {
        askByItm8[key(itm8)]?.let { return it }
        val code = subfamily.replace(" ", "")
        return listOf(6, 4, 2).firstNotNullOfOrNull { if (code.length >= it) askByCode[code.take(it)] else null } ?: false
    }

    /** Nowa partia wyłożona na półkę; [legacy]: stare sztuki bez śledzonej daty, null = nie pytano. */
    fun layOut(itm8: String, expiry: LocalDate, quantity: BigDecimal, legacy: BigDecimal?, now: LocalDateTime) =
        record("NEW", "", itm8, dayKey(expiry), plainNumber(quantity), legacy?.let(::plainNumber).orEmpty(), "", now)

    fun confirm(batch: ExpiryBatch, expiry: LocalDate, quantity: BigDecimal, now: LocalDateTime) =
        record("CONFIRM", batch.id, batch.itm8, dayKey(expiry), plainNumber(quantity), "", "", now)

    fun act(round: Round, item: RoundItem, action: RoundAction, now: LocalDateTime) =
        record(action.key, item.batchId, item.itm8, "", "", "", round.id, now)

    /** Policzona ilość na półce; 0 znaczy, że towaru już nie ma. */
    fun adjust(round: Round, item: RoundItem, quantity: BigDecimal, now: LocalDateTime): String =
        if (quantity.signum() == 0) act(round, item, RoundAction.DEPLETED, now)
        else record("ADJUST", item.batchId, item.itm8, "", plainNumber(quantity), "", round.id, now)

    fun putOnShelf(shelf: MapShelf, product: ShelfProduct, now: LocalDateTime) = recordShelf("SHELF_ADD", shelf, product, now)

    fun takeOffShelf(shelf: MapShelf, product: ShelfProduct, now: LocalDateTime) =
        recordShelf("SHELF_REMOVE", shelf, product, now)

    fun clearShelf(shelf: MapShelf, now: LocalDateTime) = recordShelf("SHELF_CLEAR", shelf, null, now)

    // Dwa ostatnie pola (EAN, nazwa) są tylko dla kolektora, serwer je pomija.
    private fun recordShelf(action: String, shelf: MapShelf, product: ShelfProduct?, now: LocalDateTime) = record(
        action, shelf.id, product?.itm8.orEmpty(), "", "", "", "", now, listOf(product?.ean.orEmpty(), product?.name.orEmpty()),
    )

    @Synchronized
    private fun record(
        action: String, target: String, itm8: String, day: String, quantity: String, legacy: String, round: String,
        now: LocalDateTime, more: List<String> = emptyList(),
    ): String {
        val fields = listOf(UUID.randomUUID().toString(), action, target, itm8, day, quantity, legacy, round, stamp(now)) +
            more.map(::oneLine)
        folder.mkdirs()
        actionsFile.appendText(fields.joinToString("\t") + "\n")
        replay(fields)
        return fields[0]
    }

    /** Cofa akcję, dopóki nie poszła na serwer; false = już poszła. */
    @Synchronized
    fun undo(id: String): Boolean {
        val lines = actionsFile.linesOrEmpty()
        val line = lines.firstOrNull { it.startsWith("$id\t") } ?: return false
        if (line in inFlight) return false
        rewrite(actionsFile, lines - line)
        load()
        return true
    }

    /** Obchód skończony: znika z kolektora, serwer dowie się przy połączeniu. */
    @Synchronized
    fun finish(round: Round) {
        rewrite(finishedFile, (finishedFile.linesOrEmpty() + round.id).distinct())
        loadedRounds.removeAll { it.id == round.id }
    }

    @Synchronized
    fun resume(round: Round) {
        rewrite(finishedFile, finishedFile.linesOrEmpty() - round.id)
        load()
    }

    private fun roundFile(id: String) = File(folder, "$ROUND$id.txt")

    private fun rewrite(file: File, lines: List<String>) {
        if (lines.isEmpty()) file.delete() else file.writeSafely(lines.joinToString("\n", postfix = "\n"))
    }

    companion object {
        private const val ROUND = "obchod-"

        /** ITM8 bez zer wiodących: kartoteka i serwer piszą je różnie. */
        fun key(itm8: String): String = itm8.trim().trimStart('0').ifEmpty { "0" }

        /** Kod z naklejki: R i 6 cyfr (regał) albo P i 6 cyfr (półka); null = to nie jest kod miejsca. */
        fun placeCode(code: String): String? {
            val text = code.trim().uppercase()
            return text.takeIf { it.length == 7 && (it[0] == 'R' || it[0] == 'P') && isDigits(it.substring(1)) }
        }

        /** Data wpisana cyframi: DDMM (najbliższa od dziś), DDMMRR albo DDMMRRRR. Null = zła data. */
        fun typedDay(text: String, today: LocalDate): LocalDate? {
            val digits = text.filter { it in '0'..'9' }
            if (digits.length != 4 && digits.length != 6 && digits.length != 8) return null
            val day = digits.substring(0, 2).toInt()
            val month = digits.substring(2, 4).toInt()
            return try {
                val date = when (digits.length) {
                    4 -> LocalDate.of(today.year, month, day).let { if (it < today) it.plusYears(1) else it }
                    6 -> LocalDate.of(2000 + digits.substring(4).toInt(), month, day)
                    else -> LocalDate.of(digits.substring(4).toInt(), month, day)
                }
                date.takeIf { it >= today.minusYears(1) && it <= today.plusYears(3) }
            } catch (_: DateTimeException) {
                null
            }
        }
    }
}
