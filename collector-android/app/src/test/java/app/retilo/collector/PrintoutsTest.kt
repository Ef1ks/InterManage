package app.retilo.collector

import app.retilo.collector.core.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * Cenówki i naklejki co do znaku takie same jak ze starego kolektora: wzór (wydruki-wzor.txt) policzył jego własny kod
 * dla artykułów z wydruki-artykuly.txt.
 */
class PrintoutsTest {
    private fun resource(name: String) = javaClass.getResource("/$name")!!.readText()

    @Test
    fun sameAsOldCollector() {
        val golden = resource("wydruki-wzor.txt")
        val today = parseDay(golden.substringAfter("today=").take(8))!!
        val expected = LinkedHashMap<String, String>()
        for (part in golden.substringAfter("\n## ").substringBefore("\np ").split("\n## ")) {
            expected[part.substringBefore('\n')] = part.substringAfter('\n')
        }
        val actual = LinkedHashMap<String, String>()
        for (line in resource("wydruki-artykuly.txt").lines().filter(String::isNotEmpty)) {
            val (name, code, numerator, denominator, scale) = line.substringBefore('@').split(',')
            val article = Article(line.substringAfter('@'))
            val match = Match(0, code, numerator.toInt(), denominator.toInt(), scale)
            val label = PriceLabel.of(article, match, today)
            if (label == null) actual["$name label"] = "brak" else for (dpi in listOf(203, 300)) {
                for (font in PriceFont.entries) actual["$name label $dpi $font"] = LabelZpl.build(label, dpi, font)
            }
            val source = StickerArticle.of(article, match, today)
            if (source == null) {
                actual["$name sticker"] = "brak"
                continue
            }
            actual["$name scanned"] = source.scanned?.code ?: "main"
            (listOf<StickerCode?>(null) + source.codes).forEachIndexed { i, chosen ->
                val old = source.oldPrice(chosen)
                val new = if (chosen?.markdown == true) chosen.price
                else StickerPreset.endingNine(old * BigDecimal("0.7"))
                for (plain in 0..2) {
                    actual["$name sticker $i $plain"] = StickerZpl.build(
                        Sticker(
                            source.nameOf(chosen), source.brand, chosen?.code ?: source.ean, old, new, Sticker.KINDS[i % 4],
                            if (i % 2 == 0) "KRÓTKA DATA" else "", today.plusDays(i.toLong()), i + 1, plain > 0, plain > 1,
                            source.unit, source.netContent, source.share(chosen),
                        ),
                    ).replace("\r\n", "\n").trimEnd('\n')
                }
                actual["$name purchase $i"] = plainMoney(source.purchasePrice(chosen) ?: BigDecimal.ZERO)
            }
            if (scale.isNotEmpty()) {
                actual["$name scale"] = Catalog.scaleNote(scale, article, false, today) + "|" +
                    Catalog.scaleNote(scale, article, true, today)
            }
        }
        for (font in PriceFont.entries) actual["test $font"] = LabelZpl.priceTest(203, font, today)
        assertEquals(expected.keys.sorted(), actual.keys.sorted())
        for ((key, value) in expected) assertEquals(key, if (key.startsWith("test ")) withPieceNote(value) else value, actual[key])
    }

    /** Cenówka próbna starego kolektora jako jedyna nie miała „/szt.” przy kaucji za sztukę; u nas jest jak na zwykłych. */
    private fun withPieceNote(zpl: String) = zpl.replace(
        "^A0N,20,17^FB176,1,0,R,0^FD+ KAUCJA 0.50zł^FS", "^A0N,20,15^FB176,1,0,R,0^FD+ KAUCJA 0.50zł/szt.^FS",
    )

    @Test
    fun samePrices() {
        val lines = resource("wydruki-wzor.txt").lines().filter { it.startsWith("p ") }
        assertTrue(lines.size > 50)
        for (line in lines) {
            val price = BigDecimal(line.split(' ')[1])
            val counted = PromoLine.DISCOUNTS.joinToString(" ") {
                plainMoney(PromoLine.discounted(price, it)) + "/" +
                    plainMoney(StickerPreset.endingNine((price * BigDecimal(100 - it)).movePointLeft(2)))
            }
            assertEquals(line, "p ${plainMoney(price)} $counted")
        }
    }
}
