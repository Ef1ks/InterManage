package app.retilo.collector.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** Wiersze „klucz=wartość”: tak odpowiada serwer kolektorów i tak wyglądają pliki kolektora. */
object Pairs {
    fun parse(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (raw in text.split('\n')) {
            val line = raw.trimEnd('\r').removePrefix("\uFEFF")
            val at = line.indexOf('=')
            if (at > 0) result[line.substring(0, at)] = line.substring(at + 1)
        }
        return result
    }

    fun format(values: Map<String, String>): String = buildString {
        for ((key, value) in values) append(key).append('=').append(oneLine(value)).append('\n')
    }
}

fun oneLine(text: String): String = text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

fun isDigits(text: String): Boolean = text.isNotEmpty() && text.all { it in '0'..'9' }

private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
private val SHOWN: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM")

/** Dzień RRRRMMDD; pusty albo zły tekst = brak. */
fun parseDay(text: String): LocalDate? = if (text.length != 8) null else try {
    LocalDate.parse(text, DAY)
} catch (_: DateTimeParseException) {
    null
}

fun dayKey(day: LocalDate?): String = day?.format(DAY) ?: ""

fun parseStamp(text: String): LocalDateTime? = if (text.length != 14) null else try {
    LocalDateTime.parse(text, STAMP)
} catch (_: DateTimeParseException) {
    null
}

fun stamp(at: LocalDateTime?): String = at?.format(STAMP) ?: ""

fun showDay(day: LocalDate?): String = day?.format(SHOWN) ?: "–"

fun showShortDay(day: LocalDate?): String = day?.format(SHORT) ?: "–"

fun dayName(day: LocalDate): String = when (day.dayOfWeek) {
    DayOfWeek.MONDAY -> "Pn"
    DayOfWeek.TUESDAY -> "Wt"
    DayOfWeek.WEDNESDAY -> "Śr"
    DayOfWeek.THURSDAY -> "Cz"
    DayOfWeek.FRIDAY -> "Pt"
    DayOfWeek.SATURDAY -> "So"
    else -> "Nd"
}

/** „Nd 07.12.2026”. */
fun showNamedDay(day: LocalDate?): String = if (day == null) "–" else dayName(day) + " " + showDay(day)

// ---- liczby ----

val HUNDRED: BigDecimal = BigDecimal(100)

/** Zaokrąglenie jak na starym kolektorze (połówka do parzystej), żeby oba pokazywały tę samą kwotę i ilość. */
fun BigDecimal.rounded(places: Int): BigDecimal = setScale(places, RoundingMode.HALF_EVEN)

fun BigDecimal.over(other: BigDecimal): BigDecimal = divide(other, MathContext.DECIMAL128)

fun BigDecimal.isPositive(): Boolean = signum() > 0

/** Liczba z pliku albo z pola (kropka lub przecinek); pusta albo zła = brak. */
fun decimalOrNull(text: String): BigDecimal? = text.trim().replace(',', '.').toBigDecimalOrNull()

/** Zapis liczby do pliku i na serwer: kropka, najwyżej trzy miejsca, bez zer na końcu. */
fun plainNumber(value: BigDecimal): String {
    val short = value.rounded(3).stripTrailingZeros()
    return if (short.signum() == 0) "0" else short.toPlainString()
}

fun showNumber(value: BigDecimal): String = plainNumber(value).replace('.', ',')

/** Kwota do pliku i na serwer: „4.99”. */
fun plainMoney(value: BigDecimal): String = value.rounded(2).toPlainString()

/** „7,50 zł”. */
fun showMoney(value: BigDecimal): String = plainMoney(value).replace('.', ',') + " zł"

/** Kwota z kartoteki; pusta = kreska. */
fun showMoney(value: String): String = decimalOrNull(value)?.let(::showMoney) ?: "–"

fun showQuantity(value: String): String = if (value.isEmpty()) "–" else value.replace('.', ',')

/** Przelicznik opakowania: 1/4 → „0,25”, 1/6 → „1/6”, 6/1 → „6”. */
fun showRatio(numerator: Int, denominator: Int): String {
    val value = BigDecimal(numerator).over(BigDecimal(denominator))
    return if (value.rounded(3).compareTo(value) == 0) showNumber(value) else "$numerator/$denominator"
}

/**
 * Tekst pola liczbowego po wpisaniu: tylko cyfry i jeden przecinek z najwyżej [places] miejscami. Kropka z klawiatury
 * urządzenia zamienia się w przecinek; null = zmiany nie przyjmujemy.
 */
fun typedNumber(text: String, places: Int, digits: Int = 5): String? {
    val clean = text.trim().replace('.', ',')
    if (clean.isEmpty()) return ""
    if (clean.any { it !in '0'..'9' && it != ',' } || clean.count { it == ',' } > 1) return null
    val at = clean.indexOf(',')
    if (at >= 0 && (places == 0 || clean.length - at - 1 > places)) return null
    return if ((if (at < 0) clean.length else at) > digits) null else clean
}
