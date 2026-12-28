package app.retilo.collector.core

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/** Artykuł promocji: cena, przecena (0 = cena wpisana) i koniec promocji tego artykułu. */
data class PromoLine(
    override val itm8: String,
    val ean: String,
    val name: String,
    val brand: String,
    val regular: String,
    val price: BigDecimal = BigDecimal.ZERO,
    val discount: Int = 0,
    val dateTo: LocalDate? = null,
    val sentKey: String = "",
) : ListLine {
    private val key get() = plainMoney(price) + "|" + dayKey(dateTo)

    val regularPrice: BigDecimal? get() = regular.toBigDecimalOrNull()?.takeIf(BigDecimal::isPositive)

    override val unsent get() = sentKey != key
    override val hidden get() = false

    override fun save() = listOf(
        itm8, ean, oneLine(name), oneLine(brand), regular, plainMoney(price), discount.toString(), dayKey(dateTo), sentKey,
    ).joinToString("\t")

    override fun change() =
        listOf(itm8, ean, oneLine(name), oneLine(brand), plainMoney(price), dayKey(dateTo)).joinToString("\t")

    override fun sent() = copy(sentKey = key)

    companion object {
        val DISCOUNTS = listOf(30, 50, 70)

        fun parse(text: String): PromoLine? {
            val f = text.split('\t')
            if (f.size < 9) return null
            return PromoLine(
                f[0], f[1], f[2], f[3], f[4], f[5].toBigDecimalOrNull() ?: return null, f[6].toIntOrNull() ?: 0,
                parseDay(f[7]), f[8],
            )
        }

        /** Cena po przecenie od zwykłej, do grosza (od pół grosza w górę, jak na stronie). */
        fun discounted(regular: BigDecimal, percent: Int): BigDecimal =
            (regular * BigDecimal(100 - percent)).movePointLeft(2).setScale(2, RoundingMode.HALF_UP)

        /** O ile procent cena jest niższa od zwykłej; null, gdy nie jest niższa albo zwykłej nie ma. */
        fun percentOff(price: BigDecimal, regular: BigDecimal?): Int? =
            if (regular == null || price >= regular) null
            else ((BigDecimal.ONE - price.over(regular)) * HUNDRED).rounded(0).toInt()

        /** Skrót „Koniec mies.”: gdy zostało mniej niż 3 dni, koniec następnego miesiąca. */
        fun monthEnd(from: LocalDate): LocalDate {
            val end = from.with(TemporalAdjusters.lastDayOfMonth())
            return if (end.toEpochDay() - from.toEpochDay() < 3) {
                from.plusMonths(1).with(TemporalAdjusters.lastDayOfMonth())
            } else {
                end
            }
        }
    }
}

/** Promocje: artykuł raz, z ceną i końcem; do tego początek operacji i koniec dla nowych artykułów. */
class PromoStore(folder: File) : ListStore<PromoLine>(folder, "promocje") {
    private var start: LocalDate? = null

    /** Koniec dla nowych artykułów; null = jeszcze nie wybrany. */
    var defaultEnd: LocalDate? = null
        private set

    override val keepEmpty get() = start != null || defaultEnd != null

    /** Początek operacji; dzień miniony liczy się jak dziś. */
    fun startOn(today: LocalDate): LocalDate = start?.takeIf { it > today } ?: today

    @Synchronized
    fun chooseStart(day: LocalDate, today: LocalDate) {
        start = day.takeIf { it > today }
        // Koniec wcześniejszy niż nowy początek wybiera się od nowa.
        if (defaultEnd?.let { it < startOn(today) } == true) defaultEnd = null
        save()
    }

    @Synchronized
    fun chooseEnd(day: LocalDate) {
        defaultEnd = day
        save()
    }

    @Synchronized
    fun find(itm8: String): PromoLine? = lines.firstOrNull { it.itm8 == itm8 }

    /** Nowy artykuł albo poprawka tego samego (to, co już wysłano, zostaje zapamiętane). */
    @Synchronized
    fun put(changed: PromoLine, now: LocalDateTime) {
        begin(now)
        val at = lines.indexOfFirst { it.itm8 == changed.itm8 }
        val line = if (at < 0) changed.copy(sentKey = "") else changed.copy(sentKey = lines.removeAt(at).sentKey)
        lines.add(0, line)
        if (defaultEnd == null) defaultEnd = changed.dateTo
        save()
    }

    @Synchronized
    fun remove(itm8: String) {
        if (lines.removeAll { it.itm8 == itm8 }) save()
    }

    @Synchronized
    fun putBack(line: PromoLine, position: Int) {
        if (lines.none { it.itm8 == line.itm8 }) lines.add(position.coerceIn(0, lines.size), line)
        save()
    }

    /** Cała lista jeszcze raz do wysłania, np. gdy ustawianie w Mercalys się nie udało. */
    @Synchronized
    fun markAllUnsent(): Int {
        val rest = lines.map { it.copy(sentKey = "") }
        lines.clear()
        lines.addAll(rest)
        save()
        return rest.size
    }

    /** Wysyłka zmian; [macro]: komputer sklepu od razu ustawi je w Mercalys. */
    fun prepareSend(macro: Boolean, now: LocalDateTime): Boolean {
        val from = startOn(now.toLocalDate()).takeIf { it > now.toLocalDate() }
        return close(mapOf("start" to dayKey(from), "macro" to if (macro) "1" else "0"), now)
    }

    override fun post(id: String, startedAt: String, header: Map<String, String>, body: String, post: Post): SendResult {
        val macro = header["macro"].orEmpty()
        val answer = post(
            "/api/collector/promotions",
            mapOf(
                "id" to id, "started" to startedAt, "start" to header["start"].orEmpty(), "macro" to macro,
                "lines" to body,
            ),
        )
        val outcome = answer["macro"].orEmpty()
        return when {
            macro != "1" -> SendResult("Wstaw je w retilo: Kolektory, Promocje z kolektorów.")
            outcome == "ok" -> SendResult("Komputer sklepu ustawi je w Mercalys, potem zrobi cenówki.")
            else -> SendResult(
                "Ustawianie nie ruszyło: $outcome Promocje są w retilo: Kolektory, Promocje z kolektorów.", true,
            )
        }
    }

    override fun parseLine(text: String) = PromoLine.parse(text)

    override fun cleared(now: LocalDateTime) {
        start = null
        defaultEnd = null
    }

    override fun readHeader(values: Map<String, String>) {
        start = parseDay(values["start"].orEmpty())
        defaultEnd = parseDay(values["end"].orEmpty())
    }

    override fun header() = mapOf("start" to dayKey(start), "end" to dayKey(defaultEnd))
}
