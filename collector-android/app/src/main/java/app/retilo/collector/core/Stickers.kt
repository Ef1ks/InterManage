package app.retilo.collector.core

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Kod do wyboru na naklejce: multikod przeceny (cena z kasy) albo inny kod artykułu (własna nazwa i cena). */
class StickerCode(
    val code: String,
    /** Kod jak w kartotece, do porównania ze skanem. */
    val source: String,
    /** Multikod przeceny: cena po przecenie z kasy, nie wpisuje się jej. */
    val markdown: Boolean,
    val price: BigDecimal,
    val percent: Int = 0,
    val name: String = "",
    /** Część artykułu (puszka z czteropaka 0,25). */
    val share: BigDecimal = BigDecimal.ONE,
) {
    /** Dwie pierwsze cyfry, po nich sklep rozpoznaje przecenę (np. „50”). */
    val prefix get() = code.take(2)
}

/** Artykuł do naklejki: jego ceny, kody do wyboru i ostatni zakup. */
class StickerArticle(
    val name: String,
    val brand: String,
    /** Cena na kasie dziś (w promocji promocyjna), od niej liczy się „taniej o”. */
    val price: BigDecimal,
    /** Główny EAN z poprawioną cyfrą kontrolną kodów wagi. */
    val ean: String,
    val codes: List<StickerCode>,
    /** Kod, który zeskanowano; null = główny EAN. */
    val scanned: StickerCode?,
    val unit: String,
    val netContent: String,
    private val purchase: PurchaseInfo?,
    private val supplier: String,
) {
    /** Cena na kasie wybranego kodu; null = główny EAN. */
    fun oldPrice(code: StickerCode?): BigDecimal = if (code == null || code.markdown) price else code.price

    fun nameOf(code: StickerCode?): String = if (code == null || code.markdown) name else code.name

    fun share(code: StickerCode?): BigDecimal = if (code == null || code.markdown) BigDecimal.ONE else code.share

    /** Zakup jest za sztukę artykułu; kod z multikodów (puszka z czteropaka) dostaje swoją część. */
    fun purchasePrice(code: StickerCode?): BigDecimal? = purchase?.let { (it.price * share(code)).rounded(2) }

    fun purchaseNote(code: StickerCode?): String = when {
        purchase != null -> "Zakup ${showMoney(purchasePrice(code)!!)} netto" +
            (purchase.day?.let { ", " + it.format(SHORT_YEAR) } ?: "") +
            (if (purchase.supplier.isEmpty()) "" else ", " + purchase.supplier)
        supplier.isNotEmpty() -> "Ostatni dostawca: $supplier (bez ceny zakupu)"
        else -> ""
    }

    companion object {
        private val SHORT_YEAR = DateTimeFormatter.ofPattern("dd.MM.yy")

        /** Null, gdy artykuł nie ma ceny. */
        fun of(article: Article, match: Match?, today: LocalDate): StickerArticle? {
            val price = article.priceOn(today).toBigDecimalOrNull()?.takeIf(BigDecimal::isPositive) ?: return null
            val codes = ArrayList<StickerCode>()
            val seen = hashSetOf(article.ean.trimStart('0'))
            // Najpierw multikody przeceny z ceną z kasy, potem reszta kodów artykułu.
            for (code in article.markdownCodes()) {
                val codePrice = code.priceAt(price)
                if (!codePrice.isPositive() || codePrice >= price) continue
                val percent = ((BigDecimal.ONE - code.multiplier) * HUNDRED).rounded(0).toInt()
                codes.add(StickerCode(withCheckDigit(full(code.ean)), code.ean, true, codePrice, percent))
                seen.add(code.ean.trimStart('0'))
            }
            for (code in article.codes) {
                if (!seen.add(code.ean.trimStart('0'))) continue
                codes.add(
                    StickerCode(
                        withCheckDigit(full(code.ean)), code.ean, false, code.priceAt(price),
                        name = code.name.ifEmpty { article.name },
                        share = if (code.multiplier.isPositive()) code.multiplier else BigDecimal.ONE,
                    ),
                )
            }
            for (code in article.otherEans.split(' ')) {
                val digits = code.trim().trimStart('0')
                if (digits.isEmpty() || !seen.add(digits)) continue
                codes.add(StickerCode(withCheckDigit(full(code.trim())), code.trim(), false, price, name = article.name))
            }
            // Zeskanowany kod artykułu jest od razu wybrany; kod wagi i główny EAN to główny EAN.
            var scanned: StickerCode? = null
            if (match != null && match.scaleCode.isEmpty() && match.code.isNotEmpty()) {
                val at = codes.indexOfFirst { it.source.trimStart('0') == match.code.trimStart('0') }
                if (at >= 0) {
                    val known = codes[at]
                    scanned = if (known.markdown) known else StickerCode(
                        withCheckDigit(match.code), known.source, false, known.price, name = known.name,
                        share = BigDecimal(match.numerator).over(BigDecimal(match.denominator)),
                    )
                    codes[at] = scanned
                }
            }
            return StickerArticle(
                article.name, article.brand, price, withCheckDigit(article.ean), codes, scanned, article.unit,
                article.netContent, article.lastPurchase, article.supplier,
            )
        }

        /** Kod z kartoteki bez zer wiodących z powrotem do 13 cyfr; EAN-8 zostaje. */
        private fun full(code: String) = if (code.length in 9..12) code.padStart(13, '0') else code

        /**
         * Kody wagi (21, 24, 25, 27, 28, 29) mają w kartotece zera w miejscu ceny i złą cyfrę kontrolną, a skaner kasy
         * takich nie przyjmie: liczymy ją od nowa.
         */
        fun withCheckDigit(code: String): String {
            if (!isDigits(code) || (code.length != 13 && code.length != 8) || code.take(2) !in SCALE) return code
            val body = code.dropLast(1)
            val sum = body.reversed().mapIndexed { i, digit -> (digit - '0') * if (i % 2 == 0) 3 else 1 }.sum()
            return body + (10 - sum % 10) % 10
        }

        private val SCALE = setOf("21", "24", "25", "27", "28", "29")
    }
}

/** Naklejka z przeceną gotowa do druku. */
data class Sticker(
    val name: String,
    val brand: String,
    val code: String,
    val oldPrice: BigDecimal,
    val newPrice: BigDecimal,
    val kind: String,
    val reason: String,
    val validTo: LocalDate,
    val count: Int = 1,
    /** Bez przeceny: sama cena, bez typu, przyczyny, daty i „taniej o”. */
    val withoutMarkdown: Boolean = false,
    /** Bez ceny: sam kod i nazwa; zawsze też bez przeceny. */
    val withoutPrice: Boolean = false,
    val unit: String = "",
    val netContent: String = "",
    val share: BigDecimal = BigDecimal.ONE,
) {
    /** „Taniej o 30%”, część całkowita. */
    val percent get() = percentOff(oldPrice, newPrice)

    fun unitPrice(price: BigDecimal): String = PriceLabel.unitPriceOf(price, unit, netContent, share).replace('.', ',')

    companion object {
        val KINDS = listOf("PRZECENA", "PROMOCJA", "OBNIŻKA", "WYPRZEDAŻ")
        const val MAX_COUNT = 99

        fun percentOff(old: BigDecimal, new: BigDecimal): Int =
            if (!old.isPositive() || !new.isPositive() || new >= old) 0
            else ((old - new).over(old) * HUNDRED).toInt()

        /** Kwota jak na naklejkach: 12,99zł. */
        fun money(value: BigDecimal) = plainMoney(value).replace('.', ',') + "zł"

        /** Naklejka testowa z polskimi literami. */
        fun sample(today: LocalDate) = Sticker(
            "JOGURT NATURALNY ŻÓŁTY 400G", "PIĄTNICA", "5906660548089", BigDecimal("4.99"), BigDecimal("2.49"),
            KINDS[0], "KRÓTKA DATA", today.plusDays(2), unit = "g", netContent = "400",
        )
    }
}

/** Zapamiętane ustawienia naklejki: z nimi każdy skan drukuje od razu, bez ekranu naklejki. */
data class StickerPreset(
    val percent: Int,
    val kind: String,
    val reason: String,
    /** Ile dni od dnia druku naklejka jest ważna. */
    val validDays: Int,
    val count: Int,
    val withoutMarkdown: Boolean,
    val withoutPrice: Boolean,
    /** Dwie pierwsze cyfry multikodu przeceny: kolejne skany biorą multikod artykułu o tym początku i jego cenę. */
    val codePrefix: String = "",
) {
    sealed interface Outcome {
        class Ready(val sticker: Sticker, val belowPurchase: Boolean) : Outcome
        class Problem(val text: String) : Outcome
    }

    fun apply(article: StickerArticle, today: LocalDate): Outcome {
        val markdown = if (withoutMarkdown || codePrefix.isEmpty()) null else {
            article.codes.firstOrNull { it.markdown && it.prefix == codePrefix } ?: return Outcome.Problem(
                "Artykuł nie ma multikodu przeceny $codePrefix…, a kasa bez niego nie da ceny po przecenie.",
            )
        }
        // Zeskanowany inny kod (puszka z czteropaka) zostaje; multikod przeceny tylko, gdy jest w ustawieniach.
        val code = markdown ?: article.scanned?.takeUnless { it.markdown }
        val old = article.oldPrice(code)
        val new = when {
            withoutMarkdown -> old
            markdown != null -> markdown.price
            else -> endingNine((old * BigDecimal(100 - percent)).movePointLeft(2))
        }
        val text = code?.code ?: article.ean
        if (text.isEmpty()) return Outcome.Problem("Artykuł nie ma kodu EAN.")
        if (!withoutMarkdown && (!new.isPositive() || new >= old)) {
            return Outcome.Problem("Przecena $percent% od ${showMoney(old)} nie daje niższej ceny.")
        }
        val purchase = article.purchasePrice(code)
        return Outcome.Ready(
            Sticker(
                article.nameOf(code), article.brand, text, old, new, kind, reason, today.plusDays(validDays.toLong()), count,
                withoutMarkdown, withoutPrice, article.unit, article.netContent, article.share(code),
            ),
            !withoutMarkdown && purchase != null && new < purchase,
        )
    }

    /** „taniej o 30%, PRZECENA, KRÓTKA DATA, ważne do jutra, 1 szt.”. */
    fun describe(): String {
        val copies = "$count szt."
        if (withoutMarkdown) return (if (withoutPrice) "bez ceny" else "bez przeceny") + ", " + copies
        val valid = when (validDays) {
            0 -> "ważne do dziś"
            1 -> "ważne do jutra"
            else -> "ważne $validDays dni"
        }
        val markdown = if (codePrefix.isEmpty()) "taniej o $percent%" else "multikod $codePrefix…"
        return listOf(markdown, kind, reason, valid, copies).filter(String::isNotEmpty).joinToString(", ")
    }

    fun save(): String = listOf(
        percent, field(kind), field(reason), validDays, count, if (withoutMarkdown) "1" else "0",
        if (withoutPrice) "1" else "0", field(codePrefix),
    ).joinToString("|")

    private fun field(text: String) = oneLine(text).replace('|', ' ')

    companion object {
        /** Ustawienia z wydrukowanej naklejki. */
        fun from(sticker: Sticker, code: StickerCode?, today: LocalDate): StickerPreset {
            val percent = if (sticker.withoutMarkdown || !sticker.oldPrice.isPositive()) 0 else {
                ((sticker.oldPrice - sticker.newPrice).over(sticker.oldPrice) * HUNDRED).rounded(0).toInt().coerceIn(1, 99)
            }
            return StickerPreset(
                percent, sticker.kind, sticker.reason,
                ChronoUnit.DAYS.between(today, sticker.validTo).toInt().coerceAtLeast(0), sticker.count,
                sticker.withoutMarkdown, sticker.withoutPrice,
                if (code != null && code.markdown && !sticker.withoutMarkdown) code.prefix else "",
            )
        }

        fun parse(text: String): StickerPreset? {
            val f = text.split('|')
            if (f.size < 8) return null
            val preset = StickerPreset(
                f[0].toIntOrNull() ?: return null, f[1], f[2], f[3].toIntOrNull()?.coerceAtLeast(0) ?: return null,
                f[4].toIntOrNull() ?: return null, f[5] == "1", f[6] == "1", f[7],
            )
            val valid = preset.count in 1..Sticker.MAX_COUNT && (preset.withoutMarkdown || preset.percent in 1..99)
            return preset.takeIf { valid }
        }

        /**
         * Cena z procentu w dół do końcówki 9 gr: 5,99 zł −50% = 2,995 → 2,99, 4,20 → 4,19. Zwykłe zaokrąglenie dawało
         * 3,00. Poniżej 9 gr zwraca 0.
         */
        fun endingNine(exact: BigDecimal): BigDecimal {
            val cents = exact.movePointRight(2).setScale(0, RoundingMode.DOWN).toLong()
            val nine = (cents + 1) / 10 * 10 - 1
            return if (nine <= 0) BigDecimal.ZERO else BigDecimal(nine).movePointLeft(2)
        }
    }
}

/**
 * ZPL naklejki 40 mm (203 dpi, papier z przerwą, Windows-1250). Pierwszy blok ustawia drukarkę, więc drukarka naklejek
 * nie może być drukarką cenówek: ta ma czarny znacznik i UTF-8.
 */
object StickerZpl {
    private val DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd")

    fun build(sticker: Sticker): String {
        val price = !sticker.withoutPrice
        val markdown = price && !sticker.withoutMarkdown
        val shown = if (markdown) sticker.newPrice else sticker.oldPrice
        val lines = buildList {
            addAll(listOf("~JSA", "^XA", "^SZ2", "^PW320", "^LH0,0", "^POI", "^MNY", "^MTD", "^MMT,N", "^CI31", "^XZ", "^XA"))
            add("^PQ" + sticker.count.coerceIn(1, Sticker.MAX_COUNT))
            if (markdown) {
                add("^FO12,6^A0,32,32^FD${clean(sticker.kind)}^FS")
                add("^FO220,4^A0,16,16^FDWażne do:^FS")
                add("^FO220,20^A0,16,16^FD${sticker.validTo.format(DATE)}^FS")
                if (sticker.reason.isNotBlank()) add("^FO12,40^A0,20,20^FD${clean(sticker.reason)}^FS")
            }
            add("^FO12,62^A0,20,18^FD${clean(sticker.name)}^FS")
            add("^FO12,82^A0,18,18^FD${clean(sticker.brand)}^FS")
            if (markdown) {
                add("^FO180,100^A0,34,34^FD${Sticker.money(sticker.oldPrice)}^FS")
                add("^FO160,112^GB160,0,2^FS")
            }
            if (price) add("^FO180,138^A0,42,42^FD${Sticker.money(shown)}^FS")
            if (markdown) {
                add("^FO32,106^A0,16,16^FDTANIEJ O^FS")
                add("^FO32,126^A0,52,52^FD${sticker.percent}%^FS")
            }
            if (price) add("^FO170,176^A0,16,16^FD${clean(sticker.unitPrice(shown))}^FS")
            add("^FO20,200^BY2,2,28^BCN,28,N,N,Y,A^FD${clean(sticker.code)}^FS")
            add("^FO12,180^A0,18,20^FD${clean(sticker.code)}^FS")
            add("^XZ")
        }
        return lines.joinToString("") { it + "\r\n" }
    }

    /** Drukarka czyta tekst przez ^CI31; znak spoza Windows-1250 wychodzi jako „?”. */
    fun encode(zpl: String): ByteArray = zpl.toByteArray(charset("windows-1250"))
}

/** Przyczyny przecen zapamiętane na kolektorze, ostatnio użyta pierwsza. */
class StickerReasons(private val file: File) {
    fun all(): List<String> =
        file.linesOrEmpty().map(String::trim).distinct().ifEmpty { listOf("KRÓTKA DATA", "USZKODZONE OPAKOWANIE") }

    fun remember(reason: String) {
        val used = oneLine(reason).trim()
        if (used.isEmpty()) return
        file.writeSafely((listOf(used) + (all() - used)).take(MAX).joinToString("\n"))
    }

    private companion object {
        const val MAX = 30
    }
}
