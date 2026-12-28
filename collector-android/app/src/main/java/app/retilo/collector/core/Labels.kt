package app.retilo.collector.core

import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/**
 * Czcionka ceny na cenówce. [EMEA]: Impact, wygląda najlepiej, wysyłany do pamięci drukarki, gdy go nie ma; [OWN]:
 * zapasowa, mała; [PRINTER]: czcionka 0 drukarki, gdy żadnej nie przyjęła.
 */
enum class PriceFont { PRINTER, OWN, EMEA }

/** Pliki czcionek w drukarce i szerokości ich znaków (część wysokości czcionki, z tabel w plikach). */
object LabelFont {
    const val OWN_FILE = "E:IMCENA.TTF"
    const val EMEA_FILE = "E:IMP000.TTF"

    /** Lista plików w pamięci drukarki; odpowiedź kończy się wierszem „… bytes free”. */
    const val ALL_FILES = "^XA^HWE:*.*^XZ"
    const val DELETE_OWN = "^XA^IDE:IMCENA*.*^XZ"

    // Na drukarce znaki wychodzą szerzej niż w pliku czcionki, stąd zapas.
    private val OWN_SPREAD = BigDecimal("1.25")
    private val EMEA_WIDTHS = mapOf(
        '0' to "0.5361", '1' to "0.3809", '2' to "0.5020", '3' to "0.5303", '4' to "0.4995", '5' to "0.5366",
        '6' to "0.5415", '7' to "0.3916", '8' to "0.5347", '9' to "0.5415", '.' to "0.1846",
    ).mapValues { BigDecimal(it.value) }

    /** Dokładnie ta nazwa: przerwana wysyłka mogła zostawić plik z dopisaną końcówką. */
    fun hasOwn(directory: String): Boolean = Regex("IMCENA\\.TTF(?!\\.)").containsMatchIn(directory.uppercase(Locale.ROOT))

    fun hasEmea(directory: String): Boolean = directory.uppercase(Locale.ROOT).contains("IMP000.TTF")

    fun emeaWidth(text: String): BigDecimal = text.sumOf { EMEA_WIDTHS[it] ?: BigDecimal("0.55") }

    fun ownWidth(text: String, fontWidth: Int): Int = text.sumOf {
        when (it) {
            in '0'..'9' -> BigDecimal("0.6958")
            '.' -> BigDecimal("0.3799")
            else -> BigDecimal("0.7")
        } * OWN_SPREAD
    }.multiply(BigDecimal(fontWidth)).rounded(0).toInt()

    /** Wysłanie pliku czcionki do drukarki, szesnastkowo: bajty pliku drukarka wzięłaby za polecenia. */
    fun download(file: String, font: ByteArray): ByteArray {
        val head = "^XA~DU$file,${font.size},".toByteArray(Charsets.US_ASCII)
        val tail = "^XZ".toByteArray(Charsets.US_ASCII)
        val result = ByteArray(head.size + font.size * 2 + tail.size)
        head.copyInto(result)
        var at = head.size
        for (byte in font) {
            val value = byte.toInt() and 0xFF
            result[at++] = HEX[value shr 4].code.toByte()
            result[at++] = HEX[value and 15].code.toByte()
        }
        tail.copyInto(result, at)
        return result
    }

    private const val HEX = "0123456789ABCDEF"
}

/** Dane cenówki w chwili wydruku. */
data class PriceLabel(
    val name: String,
    val brand: String,
    val price: BigDecimal,
    val ean: String,
    /** Jednostka sprzedaży przy cenie: „Szt”, „kg” albo „l”. */
    val saleUnit: String = "Szt",
    /** „CENA ZA kg 151.96zł”. */
    val unitPrice: String = "",
    /** Kaucja doliczana na kasie, nie wchodzi w cenę; 0 = bez. */
    val deposit: BigDecimal = BigDecimal.ZERO,
    val printedOn: LocalDate,
) {
    /** Kaucja do 1 zł jest za sztukę (puszka, butelka, też w czteropaku), wyższa za skrzynkę. */
    val depositPerPiece get() = deposit.isPositive() && deposit <= BigDecimal.ONE

    companion object {
        /**
         * Cenówka z ceną zwykłą, także w promocji: na małych cenówkach promocji nie drukujemy. Null = bez ceny.
         * Zeskanowany kod z multikodów (puszka z czteropaka) daje swoją nazwę, cenę, kaucję i kod kreskowy.
         */
        fun of(article: Article, match: Match?, today: LocalDate): PriceLabel? {
            val articlePrice = article.regularOn(today).toBigDecimalOrNull()?.takeIf(BigDecimal::isPositive) ?: return null
            val scale = !match?.scaleCode.isNullOrEmpty()
            val code = if (match == null || scale) null else article.codeFor(match.code)
            var deposit = code?.deposit ?: article.deposit
            // Wielopak bez własnej kaucji (czteropak ma w danych kod 0): kaucja kodu sztuki.
            if (code == null && article.multipack > 1 && !depositValue(deposit).isPositive()) {
                deposit = article.pieceDeposit()
            }
            val price = code?.priceAt(articlePrice) ?: articlePrice
            val share = if (code == null || match == null) BigDecimal.ONE else {
                BigDecimal(match.numerator).over(BigDecimal(match.denominator))
            }
            // Kod z etykiety wagi i nieznana jednostka: z kartoteki (A.Wa = kg).
            val sold = (if (scale) "" else code?.saleUnit ?: article.mainSaleUnit).trim().lowercase(Locale.ROOT)
            val byWeight = article.unit.trim().equals("a.wa", ignoreCase = true)
            val soldByMeasure = sold == "kg" || sold == "l"
            return PriceLabel(
                name = code?.name?.ifEmpty { null } ?: article.name,
                brand = article.brand,
                price = price,
                ean = if (code == null || match == null) article.ean else match.code,
                saleUnit = if (soldByMeasure) sold else if (sold != "szt" && byWeight) "kg" else "Szt",
                unitPrice = if (soldByMeasure) "CENA ZA $sold ${plainMoney(price)}zł" else {
                    unitPriceOf(price, if (sold == "szt" && byWeight) "" else article.unit, article.netContent, share)
                },
                deposit = depositValue(deposit),
                printedOn = today,
            )
        }

        private fun depositValue(deposit: String): BigDecimal =
            decimalOrNull(deposit.substringBefore(';')) ?: BigDecimal.ZERO

        /** „CENA ZA kg 151.96zł” za kg albo l z zawartości (część dla kodu z multikodów), reszta za szt. */
        fun unitPriceOf(price: BigDecimal, unit: String, netContent: String, share: BigDecimal): String {
            val kind = unit.trim().lowercase(Locale.ROOT)
            if (kind == "a.wa") return "CENA ZA kg ${plainMoney(price)}zł"
            val per = when (kind) {
                "kg", "g" -> "kg"
                "l", "ml" -> "l"
                else -> ""
            }
            var content = decimalOrNull(netContent) ?: BigDecimal.ZERO
            if (kind == "g" || kind == "ml") content = content.movePointLeft(3)
            content *= share
            if (per.isEmpty() || !content.isPositive()) return "CENA ZA szt. ${plainMoney(price)}zł"
            return "CENA ZA $per ${plainMoney(price.over(content))}zł"
        }

        /** Cenówka próbna: ta sama co na wzorze ze sklepu, żeby dało się je porównać. */
        fun sample(today: LocalDate) = PriceLabel(
            name = "KAWA BRAZIL SANTOS 250G M.", brand = "VASPIATTA", price = BigDecimal("37.99"),
            unitPrice = "CENA ZA kg 151.96zł", ean = "5906660548089", printedOn = today,
        )
    }
}

/**
 * Cenówka 52 × 38 mm w ZPL, w układzie sprawdzonym na drukarkach sklepu. Wymiary w punktach 203 dpi (8 na mm),
 * przeliczane do rozdzielczości drukarki. Obrót o 180° (^POI), bo bez niego cenówka wychodzi do góry nogami.
 * Przesunięcia wydruku nie ma w cenówce: trzyma je drukarka, bo zależy od niej i od rolki.
 */
object LabelZpl {
    private const val WIDTH = 380
    private const val NAME_HEIGHT = 30
    private const val NAME_WIDTH = 22
    private const val SMALL_HEIGHT = 22
    private const val SMALL_WIDTH = 20

    /** Linia dołu ceny. */
    private const val PRICE_BASE = 172
    private const val PRICE_RIGHT = 288
    private const val EMEA_PRICE_RIGHT = 270
    private const val EMEA_PRICE_HEIGHT = 142
    private val EMEA_SPARE = BigDecimal("1.15")
    private const val PRICE_GAP = 10
    private val WIDTH_MM = BigDecimal("51.5")
    private val HEIGHT_MM = BigDecimal("37.5")

    fun build(label: PriceLabel, dpi: Int, font: PriceFont): String {
        val z = start(dpi)
        // Nazwa jak największa, ale 30 znaków musi zmieścić się w jednej linii (znak ma ok. 0,62 szerokości czcionki).
        val nameWidth = minOf(NAME_WIDTH.toDouble(), WIDTH / (maxOf(1, label.name.length) * 0.62)).toInt()
        z.block(0, 0, WIDTH, NAME_HEIGHT, nameWidth, 'L', label.name)
        z.block(0, NAME_HEIGHT + 4, WIDTH, 20, 16, 'L', label.brand)

        val unit = "zł/" + label.saleUnit.lowercase(Locale.ROOT)
        val column = PRICE_RIGHT + 4
        when (font) {
            PriceFont.EMEA -> {
                emeaPrice(z, label.price)
                z.block(column - 20, 64, WIDTH - column + 20, 36, 26, 'R', unit)
            }
            PriceFont.OWN -> ownPrice(z, label.price, unit)
            PriceFont.PRINTER -> {
                printerPrice(z, label.price)
                z.block(column, 60, WIDTH - column, 40, 32, 'R', label.saleUnit)
            }
        }
        val split = label.unitPrice.lastIndexOf(' ')
        z.block(column - 20, 108, WIDTH - column + 20, SMALL_HEIGHT, 17, 'R', label.unitPrice.take(maxOf(0, split)))
        z.block(column - 20, 134, WIDTH - column + 20, 26, 20, 'R', label.unitPrice.substring(split + 1))

        z.barcode(0, 184, 44, label.ean)
        z.block(0, 244, 200, SMALL_HEIGHT, SMALL_WIDTH, 'L', label.ean)
        if (label.deposit.isPositive()) {
            val deposit = "+ KAUCJA ${plainMoney(label.deposit)}zł" + if (label.depositPerPiece) "/szt." else ""
            z.block(204, 196, WIDTH - 204, 20, if (deposit.length > 18) 15 else 17, 'R', deposit)
        }
        z.block(204, 244, WIDTH - 204, SMALL_HEIGHT, SMALL_WIDTH, 'R', showDay(label.printedOn))
        return z.finish()
    }

    /**
     * Test ceny: etykieta z czterema sposobami druku 5.99 (numery 1-4), potem dwie cenówki próbne z krótką i długą
     * ceną.
     */
    fun priceTest(dpi: Int, font: PriceFont, today: LocalDate): String {
        val z = start(dpi)
        val ways = listOf(
            "1 drukarki" to "", "2 IMCENA ^FO" to LabelFont.OWN_FILE, "3 IMCENA ^FT" to LabelFont.OWN_FILE,
            "4 IMP000 eMEA" to LabelFont.EMEA_FILE,
        )
        ways.forEachIndexed { i, (name, file) ->
            val y = 6 + i * 64
            z.block(0, y + 20, 150, 20, 16, 'L', name)
            z.testField(160, y, file, 56, 44, i != 2, "5.99 zł")
        }
        val short = PriceLabel.sample(today).copy(
            name = "ŻÓŁĆ GĘŚLĄ JAŹŃ TEST 1KG", brand = "ĄĆĘŁŃÓŚŹŻ ąćęłńóśźż", price = BigDecimal("5.99"),
            saleUnit = "kg", unitPrice = "CENA ZA kg 5.99zł", deposit = BigDecimal("0.50"),
        )
        val long = PriceLabel.sample(today).copy(name = "BARDZO DŁUGA NAZWA ARTYKUŁU 30Z", price = BigDecimal("1234.99"))
        return z.finish() + build(short, dpi, font) + build(long, dpi, font)
    }

    private fun start(dpi: Int): Zpl {
        val z = Zpl(dpi)
        z.text.append("^XA^CI28^POI^MMT^LH0,0^PW").append(z.mm(WIDTH_MM)).append("^LL").append(z.mm(HEIGHT_MM))
        return z
    }

    /**
     * Cała cena w jednym polu, więc odstępy między cyframi, kropką i groszami ustawia drukarka: liczone osobno grosze
     * wchodziły na złote. Cena, która nie mieści się przed kolumną ceny za kg, zwęża się.
     */
    private fun emeaPrice(z: Zpl, price: BigDecimal) {
        val text = plainMoney(price)
        var width = EMEA_PRICE_HEIGHT * (if (price < BigDecimal.TEN) 180 else 140) / 160
        val em = LabelFont.emeaWidth(text) * EMEA_SPARE
        val room = BigDecimal(EMEA_PRICE_RIGHT)
        if (em * BigDecimal(width) > room) width = room.over(em).toInt()
        z.price(LabelFont.EMEA_FILE, 0, PRICE_BASE, EMEA_PRICE_HEIGHT, width, text)
    }

    /** Złote wyrównane do prawej przed kropką (szerokość liczy drukarka), za nimi grosze i mała jednostka. */
    private fun ownPrice(z: Zpl, price: BigDecimal, unit: String) {
        val money = plainMoney(price)
        val whole = money.substringBefore('.')
        val cents = "." + money.substringAfter('.')
        var wholeWidth = 96
        var centsWidth = 58
        fun total() = LabelFont.ownWidth(whole, wholeWidth) + PRICE_GAP + LabelFont.ownWidth(cents, centsWidth) +
            PRICE_GAP + LabelFont.ownWidth(unit, 30)
        while (wholeWidth > 140 / 3 && total() > PRICE_RIGHT) {
            wholeWidth -= 4
            centsWidth = maxOf(centsWidth - 2, 84 / 3)
        }
        val split = LabelFont.ownWidth(whole, wholeWidth)
        z.price(LabelFont.OWN_FILE, 0, PRICE_BASE, 140, wholeWidth, whole, split, 'R')
        val x = split + PRICE_GAP
        z.price(LabelFont.OWN_FILE, x, PRICE_BASE, 84, centsWidth, cents)
        z.price(LabelFont.OWN_FILE, x + LabelFont.ownWidth(cents, centsWidth) + PRICE_GAP, PRICE_BASE, 38, 30, unit)
    }

    /** Czcionka 0: bez pliku w drukarce szerokości są szacunkiem, więc grosze mają stały odstęp. */
    private fun printerPrice(z: Zpl, price: BigDecimal) {
        val money = plainMoney(price)
        val whole = money.substringBefore('.')
        val cents = "." + money.substringAfter('.')
        // Dziesiąte części punktu w liczbach całkowitych: znak ma 0,6 szerokości czcionki.
        fun wholeSpace(width: Int) = whole.length * width * 6 / 10 + 14
        val centsSpace = (cents.length * 2 - 1) * 60 * 3 / 10 + 4
        var width = 96
        while (width > 96 / 2 && wholeSpace(width) + centsSpace + 2 * 30 * 6 / 10 + 4 > PRICE_RIGHT) width -= 4
        z.bold(0, PRICE_BASE, 150, width, whole)
        val x = wholeSpace(width)
        z.bold(x, PRICE_BASE, 96, 60, cents)
        z.bold(x + centsSpace, PRICE_BASE, 36, 30, "zł")
    }

    private class Zpl(dpi: Int) {
        val text = StringBuilder()
        private val dpi = if (dpi > 0) dpi else BASE_DPI
        private val margin = mm(BigDecimal(2))

        fun mm(mm: BigDecimal): Int = (mm * BigDecimal(dpi)).over(BigDecimal("25.4")).rounded(0).toInt()

        private fun d(dots: Int) = (dots * dpi + BASE_DPI / 2) / BASE_DPI

        private fun at(command: String, x: Int, y: Int) =
            text.append(command).append(margin + d(x)).append(',').append(margin + d(y))

        fun block(x: Int, y: Int, width: Int, height: Int, fontWidth: Int, align: Char, value: String) {
            if (value.isBlank()) return
            at("^FO", x, y).append("^A0N,").append(d(height)).append(',').append(d(fontWidth))
                .append("^FB").append(d(width)).append(",1,0,").append(align).append(",0^FD")
                .append(clean(value)).append("^FS")
        }

        /** Napis na linii dołu wydrukowany dwa razy, drugi o 2 punkty w prawo: grubsze kreski. */
        fun bold(x: Int, y: Int, height: Int, fontWidth: Int, value: String) {
            for (shift in intArrayOf(0, 2)) {
                at("^FT", x + shift, y).append("^A0N,").append(d(height)).append(',').append(d(fontWidth))
                    .append("^FD").append(clean(value)).append("^FS")
            }
        }

        fun price(
            file: String, x: Int, y: Int, height: Int, fontWidth: Int, value: String, box: Int = 0, align: Char = 'L',
        ) {
            at("^FT", x, y).append("^A@N,").append(d(height)).append(',').append(d(fontWidth)).append(',').append(file)
            if (box > 0) text.append("^FB").append(d(box)).append(",1,0,").append(align).append(",0")
            text.append("^FD").append(clean(value)).append("^FS")
        }

        fun testField(x: Int, y: Int, file: String, height: Int, fontWidth: Int, top: Boolean, value: String) {
            at(if (top) "^FO" else "^FT", x, if (top) y else y + height)
            text.append(if (file.isEmpty()) "^A0N," else "^A@N,").append(d(height)).append(',').append(d(fontWidth))
            if (file.isNotEmpty()) text.append(',').append(file)
            text.append("^FD").append(clean(value)).append("^FS")
        }

        /** EAN-13 i EAN-8 bez cyfr pod kodem (cyfry drukuje cenówka); inny kod Code 128. */
        fun barcode(x: Int, y: Int, height: Int, code: String) {
            if (code.isEmpty()) return
            at("^FO", x, y).append("^BY").append(maxOf(1, d(2)))
            if (code.length == 13 && isDigits(code)) {
                text.append("^BEN,").append(d(height)).append(",N,N^FD").append(code, 0, 12)
            } else if (code.length == 8 && isDigits(code)) {
                text.append("^B8N,").append(d(height)).append(",N,N^FD").append(code, 0, 7)
            } else {
                text.append("^BCN,").append(d(height)).append(",N,N,N^FD").append(clean(code))
            }
            text.append("^FS")
        }

        fun finish(): String = text.append("^PQ1^XZ").toString()
    }

    private const val BASE_DPI = 203
}

/** ^ i ~ są w ZPL poleceniami, więc nie mogą trafić do tekstu. */
internal fun clean(text: String): String = oneLine(text).replace('^', ' ').replace('~', ' ')
