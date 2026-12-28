package app.retilo.collector.core

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

class InvalidDataFileException : IOException("Plik z danymi jest uszkodzony")

class DeliveryInfo(val day: LocalDate, val quantity: String, val supplier: String)

/** Ostatni zakup z przyjęcia: cena netto sztuki, dzień i dostawca. */
class PurchaseInfo(val price: BigDecimal, val day: LocalDate?, val supplier: String)

/** Kod artykułu z multikodów (puszka z czteropaka, kod przeceny): własna nazwa, cena i kaucja. */
class LabelCode(
    val ean: String,
    val multiplier: BigDecimal,
    /** „wartość;nazwa” kaucji kodu, pusta = bez kaucji. */
    val deposit: String,
    val name: String,
    /** „kg”, „l”, „szt”; pusta = nieznana. */
    val saleUnit: String,
    /** Cena kodu z kasy; null = nieznana. */
    val price: BigDecimal?,
    /** Sam współczynnik ceny; null = nieznany. */
    val factor: BigDecimal?,
) {
    /**
     * Cena kodu przy danej cenie artykułu. Cena z kasy, gdy różni się od iloczynu o mniej niż grosz (23,99 × 0,25 =
     * 5,9975, a kasa ma 5,99, nie 6,00); inaczej (promocja, nowa cena artykułu) iloczyn zaokrąglony do groszy.
     */
    fun priceAt(articlePrice: BigDecimal): BigDecimal {
        val exact = articlePrice * multiplier
        if (price != null && price.isPositive() && (price - exact).abs() < CENT) return price
        return exact.rounded(2)
    }

    private companion object {
        val CENT = BigDecimal("0.01")
    }
}

/** Artykuł z kartoteki; pola w kolejności jak w CollectorCatalogFile na serwerze. */
class Article(row: String) {
    private val fields = row.split('\t')

    init {
        if (fields.size < REQUIRED) throw InvalidDataFileException()
    }

    val itm8 get() = fields[0]
    val ean get() = fields[1]
    val name get() = fields[2]
    val brand get() = fields[3]
    val subfamily get() = fields[4]
    val salePrice get() = fields[5]
    val promoPrice get() = fields[6]
    val promoFrom get() = parseDay(fields[7])
    val promoTo get() = parseDay(fields[8])
    val promoRegular get() = fields[9]
    val stock get() = fields[10]
    val rotation get() = fields[11]
    val caseSize get() = fields[12]
    val unit get() = fields[13]
    val netContent get() = fields[14]
    val cadencierPrice get() = fields[15]
    val active get() = fields[16] != "0"
    val cadencier get() = fields[17] == "1"
    val supplier get() = fields[18]
    val lastDelivery get() = parseDay(fields[19])
    val otherEans get() = fields[20]

    /** Ile sztuk ma wielopak (główny kod to wielopak, inny kod jego sztuka); 0 = nie dotyczy. */
    val multipack get() = fields[21].toIntOrNull() ?: 0

    val deposit get() = optional(22)

    /** Cena zakupu netto z cadencier, tylko artykułu aktywnego w cadencier; pusta = poza cadencier. */
    val cadencierPurchase get() = optional(24)

    /** Sprzedana ilość w 5 dniach do dnia [Catalog.salesTo], od najstarszego; pusta lista = bez sprzedaży. */
    val saleDays: List<String> get() = optional(25).let { if (it.isEmpty()) emptyList() else it.split(';') }

    /** Do 3 ostatnich dostaw od najnowszej. */
    val deliveries: List<DeliveryInfo>
        get() = optional(26).split('|').mapNotNull { entry ->
            val parts = entry.split(';')
            val day = parts.getOrNull(0)?.let(::parseDay)
            if (parts.size >= 3 && day != null) DeliveryInfo(day, parts[1], parts[2]) else null
        }

    /** Jednostka sprzedaży głównego EAN-u: „kg”, „l”, „szt”; pusta = nieznana. */
    val mainSaleUnit get() = optional(27)

    val lastPurchase: PurchaseInfo?
        get() {
            val parts = optional(28).split(';')
            val price = parts[0].toBigDecimalOrNull()
            return if (parts.size < 3 || price == null) null else PurchaseInfo(price, parseDay(parts[1]), parts[2])
        }

    /** Kody z multikodów poza głównym EAN-em. */
    val codes: List<LabelCode> by lazy(LazyThreadSafetyMode.NONE) {
        optional(23).split('|').mapNotNull { entry ->
            val parts = entry.split(';')
            if (parts.size < 5 || parts[0].isEmpty()) return@mapNotNull null
            LabelCode(
                ean = parts[0],
                multiplier = parts[1].toBigDecimalOrNull() ?: return@mapNotNull null,
                deposit = if (parts[2].isEmpty()) "" else parts[2] + ";" + parts[3],
                name = parts[4],
                saleUnit = parts.getOrElse(5) { "" },
                price = parts.getOrNull(6)?.toBigDecimalOrNull(),
                factor = parts.getOrNull(7)?.toBigDecimalOrNull(),
            )
        }
    }

    /** Kod z multikodów dla zeskanowanego kodu; null, gdy to główny EAN albo kod spoza multikodów. */
    fun codeFor(code: String): LabelCode? {
        val digits = code.trimStart('0')
        if (digits.isEmpty() || digits == ean.trimStart('0')) return null
        return codes.firstOrNull { it.ean.trimStart('0') == digits }
    }

    /** Multikody przeceny, od najmniejszej przeceny: kasa po zeskanowaniu bierze od razu cenę po przecenie. */
    fun markdownCodes(): List<LabelCode> = codes.filter(::isMarkdownCode).sortedByDescending { it.multiplier }

    fun isMarkdownCode(code: LabelCode): Boolean {
        if (!code.multiplier.isPositive() || code.multiplier >= BigDecimal.ONE) return false
        if (code.factor != null && code.factor.isPositive()) return code.factor < BigDecimal.ONE
        // Bez współczynnika z serwera: inne dwie pierwsze cyfry i ta sama reszta głównego EAN-u (bez cyfry kontrolnej).
        val main = ean.padStart(13, '0')
        val other = code.ean.padStart(13, '0')
        return main.length == 13 && other.length == 13 && isDigits(main) && isDigits(other) &&
            main.substring(0, 2) != other.substring(0, 2) && main.substring(2, 12) == other.substring(2, 12)
    }

    /** Kaucja sztuki wielopaku: czteropak ma w danych kod kaucji 0, a kaucję ma kod puszki. */
    fun pieceDeposit(): String =
        codes.firstOrNull { it.deposit.isNotEmpty() && it.multiplier < BigDecimal.ONE }?.deposit ?: ""

    val hasPromotion get() = promoPrice.isNotEmpty() && promoTo != null

    fun promotionOn(day: LocalDate): Boolean {
        val to = promoTo ?: return false
        val from = promoFrom
        return promoPrice.isNotEmpty() && (from == null || from <= day) && day <= to
    }

    /** Cena zwykła tego dnia: w trwającej promocji cena zwykła z niej, inaczej z kartoteki. Pusta = bez ceny. */
    fun regularOn(day: LocalDate): String =
        if (promotionOn(day) && promoRegular.isNotEmpty()) promoRegular else salePrice

    /** Cena na kasie tego dnia: w promocji promocyjna. */
    fun priceOn(day: LocalDate): String = if (promotionOn(day)) promoPrice else salePrice

    private fun optional(index: Int) = fields.getOrElse(index) { "" }

    private companion object {
        const val REQUIRED = 22
    }
}

/**
 * Trafienie szukania: artykuł, zeskanowany kod i przelicznik na główny kod (puszka z czteropaka 1/4). [scaleCode] to
 * kod z etykiety wagi (z ceną albo wagą na końcu), pusty = zwykły kod.
 */
data class Match(
    val index: Int,
    val code: String,
    val numerator: Int = 1,
    val denominator: Int = 1,
    val scaleCode: String = "",
)

/**
 * Plik kartoteki sklepu (układ opisuje CollectorCatalogFile na serwerze). Plik jest zmapowany w pamięci, więc szukanie
 * w 170 tysiącach artykułów trwa ułamek sekundy, a podmiana pliku na dysku nie rusza otwartego.
 */
class Catalog(file: File) : Closeable {
    private val source = RandomAccessFile(file, "r")
    private val data: ByteBuffer
    private val header: Map<String, String>
    private val nomenclature = HashMap<String, String>()
    val count: Int
    private val searchSize: Int
    private val eanCount: Int
    private val rowStarts: Int
    private val rows: Int
    private val search: Int
    private val eanKeys: Int
    private val eanRows: Int
    private val eanNumerators: Int
    private val eanDenominators: Int
    private val itm8Keys: Int
    private val itm8Rows: Int

    init {
        try {
            val size = source.length()
            if (size < 32 || size > Int.MAX_VALUE) throw InvalidDataFileException()
            data = source.channel.map(FileChannel.MapMode.READ_ONLY, 0, size).order(ByteOrder.LITTLE_ENDIAN)
            if (text(0, 8) != MAGIC) throw InvalidDataFileException()
            val headerSize = data.getInt(8)
            header = Pairs.parse(text(12, headerSize))
            var at = 12 + headerSize
            count = data.getInt(at)
            val rowsSize = data.getInt(at + 4)
            searchSize = data.getInt(at + 8)
            eanCount = data.getInt(at + 12)
            val namesSize = data.getInt(at + 16)
            if (count < 0 || rowsSize < 0 || searchSize < 0 || eanCount < 0 || namesSize < 0) {
                throw InvalidDataFileException()
            }
            at += 20
            val total = at + 4L * (count + 1L) + rowsSize + searchSize + 20L * eanCount + 12L * count + namesSize
            if (total != size) throw InvalidDataFileException()
            rowStarts = at
            rows = rowStarts + 4 * (count + 1)
            search = rows + rowsSize
            eanKeys = search + searchSize
            eanRows = eanKeys + 8 * eanCount
            eanNumerators = eanRows + 4 * eanCount
            eanDenominators = eanNumerators + 4 * eanCount
            itm8Keys = eanDenominators + 4 * eanCount
            itm8Rows = itm8Keys + 8 * count
            for (line in text(itm8Rows + 4 * count, namesSize).split('\n')) {
                val tab = line.indexOf('\t')
                if (tab > 0) nomenclature[line.substring(0, tab)] = line.substring(tab + 1)
            }
        } catch (error: Exception) {
            source.close()
            throw if (error is IOException) error else InvalidDataFileException()
        }
    }

    val version get() = header["version"].orEmpty()
    val storeNumber get() = header["store"].orEmpty()

    /** Data raportu kartoteki (stany i ceny są z tej chwili). */
    val reportAt: LocalDateTime? get() = parseStamp(header["report"].orEmpty() + "00")

    /** Ostatni dzień sprzedaży w pliku. */
    val salesTo: LocalDate? get() = parseDay(header["salesTo"].orEmpty())

    fun nomenclatureName(code: String): String = nomenclature[code].orEmpty()

    fun read(index: Int): Article {
        val start = data.getInt(rowStarts + 4 * index)
        val end = data.getInt(rowStarts + 4 * index + 4)
        return Article(text(rows + start, end - start))
    }

    /**
     * Artykuły pasujące do zeskanowanego albo wpisanego tekstu: kod z cyfr (EAN, ITM8, kod z etykiety wagi), a bez
     * trafienia i dla innego tekstu nazwa z marką (każde słowo jako fragment).
     */
    fun find(text: String): List<Match> {
        val query = text.trim()
        if (isDigits(query) && query.length <= 18) {
            var found = byEan(query.toLong(), query.toLong(), query)
            // ITM8 nie jest kodem na listę: pozycja dostaje główny EAN.
            if (found.isEmpty() && query.length <= 13) found = byItm8(query.toLong())
            val digits = query.trimStart('0')
            if (found.isEmpty() && startsLikeScale(digits) && digits.length in 7..13) {
                // Kod z etykiety wagi, także wpisany bez końca: pierwsze 7 cyfr to artykuł, reszta to cena albo waga.
                val article = digits.substring(0, 7).toLong() * 1_000_000
                found = byEan(article, article + 999_999, "")
            }
            if (startsLikeScale(digits) && digits.length in 12..13 && scaleValue(digits) > 0) {
                found = found.map { it.copy(scaleCode = digits) }
            }
            if (found.isNotEmpty()) return found
        }
        return byName(query)
    }

    /** Artykuł o tym ITM8 (bez zer wiodących) albo null. */
    fun byNumber(itm8: String): Article? =
        itm8.trim().toLongOrNull()?.let(::byItm8)?.firstOrNull()?.let { read(it.index) }

    private fun byEan(from: Long, to: Long, code: String): List<Match> =
        between(eanKeys, eanRows, eanCount, from, to) { position, index ->
            if (code.isEmpty()) Match(index, "") else Match(
                index, code,
                maxOf(1, data.getInt(eanNumerators + 4 * position)),
                maxOf(1, data.getInt(eanDenominators + 4 * position)),
            )
        }

    private fun byItm8(number: Long): List<Match> =
        between(itm8Keys, itm8Rows, count, number, number) { _, index -> Match(index, "") }

    private inline fun between(
        keys: Int, indexes: Int, size: Int, from: Long, to: Long, make: (Int, Int) -> Match,
    ): List<Match> {
        var low = 0
        var high = size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (data.getLong(keys + 8 * middle) < from) low = middle + 1 else high = middle
        }
        val found = LinkedHashMap<Int, Match>()
        while (low < size && found.size < RESULT_LIMIT && data.getLong(keys + 8 * low) <= to) {
            val index = data.getInt(indexes + 4 * low)
            if (index !in found) found[index] = make(low, index)
            low++
        }
        return found.values.toList()
    }

    /** Szuka w tekstach nazw po kolei; linia = artykuł. */
    private fun byName(query: String): List<Match> {
        val words = plain(query).split(' ').filter(String::isNotEmpty).map { it.toByteArray(Charsets.US_ASCII) }
        if (words.isEmpty()) return emptyList()
        val found = ArrayList<Match>()
        val buffer = ByteArray(CHUNK)
        val reader = data.duplicate()
        reader.position(search)
        var left = searchSize
        var kept = 0
        var line = 0
        while (left > 0) {
            val wanted = minOf(buffer.size - kept, left)
            if (wanted == 0) throw InvalidDataFileException()
            reader.get(buffer, kept, wanted)
            left -= wanted
            val filled = kept + wanted
            var start = 0
            for (i in kept until filled) {
                if (buffer[i] != LINE_END) continue
                if (words.all { contains(buffer, start, i, it) }) {
                    found.add(Match(line, ""))
                    if (found.size >= RESULT_LIMIT) return found
                }
                line++
                start = i + 1
            }
            kept = filled - start
            System.arraycopy(buffer, start, buffer, 0, kept)
        }
        return found
    }

    private fun contains(buffer: ByteArray, start: Int, end: Int, word: ByteArray): Boolean {
        val head = word[0]
        for (i in start..end - word.size) {
            if (buffer[i] != head) continue
            var k = 1
            while (k < word.size && buffer[i + k] == word[k]) k++
            if (k == word.size) return true
        }
        return false
    }

    private fun text(at: Int, length: Int): String {
        if (length < 0 || at < 0 || at.toLong() + length > data.limit()) throw InvalidDataFileException()
        val bytes = ByteArray(length)
        val reader = data.duplicate()
        reader.position(at)
        reader.get(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    override fun close() = source.close()

    companion object {
        const val RESULT_LIMIT = 200
        private const val MAGIC = "IMKATAL2"
        private const val CHUNK = 65536
        private const val LINE_END: Byte = 10
        private const val POLISH = "ĄĆĘŁŃÓŚŹŻ"
        private const val ASCII = "ACELNOSZZ"

        private fun startsLikeScale(digits: String) = digits.length > 1 && digits[0] == '2' && digits[1] >= '1'

        private fun scaleValue(code: String) = code.substring(7, 12).toInt()

        /** Koniec kodu to cena w groszach: tylko 24 i tylko, gdy przełącznik nie mówi, że to waga. */
        private fun scalePrice(code: String, weightIn24: Boolean) = code[1] == '4' && !weightIn24

        /** Ilość z etykiety wagi w kg; null, gdy to etykieta z ceną, a artykuł nie ma ceny. */
        fun scaleQuantity(code: String, article: Article, weightIn24: Boolean, today: LocalDate): BigDecimal? {
            val value = BigDecimal(scaleValue(code))
            if (!scalePrice(code, weightIn24)) return value.movePointLeft(3)
            val kilogram = article.priceOn(today).toBigDecimalOrNull() ?: return null
            return if (kilogram.isPositive()) value.movePointLeft(2).over(kilogram).rounded(3) else null
        }

        /** Co mówi etykieta: „Etykieta 49,20 zł = 1,23 kg” albo „Etykieta 5 kg”. */
        fun scaleNote(code: String, article: Article, weightIn24: Boolean, today: LocalDate): String {
            val quantity = scaleQuantity(code, article, weightIn24, today)
            val weight = if (quantity == null) "brak ceny kg" else showNumber(quantity) + " kg"
            return if (scalePrice(code, weightIn24)) {
                "Etykieta " + showMoney(BigDecimal(scaleValue(code)).movePointLeft(2)) + " = " + weight
            } else {
                "Etykieta $weight"
            }
        }

        /** Jak CollectorCatalogFile.searchText na serwerze: wielkie litery bez polskich znaków. */
        fun plain(text: String): String = buildString {
            for (letter in text.uppercase(Locale.ROOT)) {
                val at = POLISH.indexOf(letter)
                append(if (at >= 0) ASCII[at] else if (letter < ' ' || letter > '~') '?' else letter)
            }
        }
    }
}
