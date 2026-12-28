package app.retilo.collector

import app.retilo.collector.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate

/** Składa plik kartoteki w układzie CollectorCatalogFile z serwera. */
class CatalogFile {
    private val rows = ArrayList<List<String>>()
    private val eans = ArrayList<LongArray>()

    fun article(
        itm8: String, ean: String, name: String, price: String, brand: String = "", unit: String = "", multipack: Int = 0,
        others: List<Triple<String, Int, Int>> = emptyList(), subfamily: String = "010203",
    ) = apply {
        val f = MutableList(29) { "" }
        f[0] = itm8; f[1] = ean; f[2] = name; f[3] = brand; f[4] = subfamily; f[5] = price; f[13] = unit; f[16] = "1"
        f[21] = multipack.toString()
        eans.add(longArrayOf(ean.toLong(), rows.size.toLong(), 1, 1))
        for ((code, numerator, denominator) in others) {
            eans.add(longArrayOf(code.toLong(), rows.size.toLong(), numerator.toLong(), denominator.toLong()))
        }
        rows.add(f)
    }

    fun write(file: File, version: String = "v1"): File {
        val header = "version=$version\nstore=06713\nreport=202612270600\nsalesTo=20261226\n".toByteArray()
        val texts = rows.map { it.joinToString("\t").toByteArray() }
        val search = rows.joinToString("") { Catalog.plain(it[2] + " " + it[3]) + "\n" }.toByteArray(Charsets.US_ASCII)
        val names = "01\tNapoje\n0102\tSoki\n".toByteArray()
        val keys = eans.sortedBy { it[0] }
        val numbers = rows.mapIndexed { i, row -> row[0].toLong() to i }.sortedBy { it.first }
        val out = ByteBuffer.allocate(1_000_000).order(ByteOrder.LITTLE_ENDIAN)
        out.put("IMKATAL2".toByteArray()).putInt(header.size).put(header)
        out.putInt(rows.size).putInt(texts.sumOf { it.size }).putInt(search.size).putInt(keys.size).putInt(names.size)
        var at = 0
        for (text in texts) { out.putInt(at); at += text.size }
        out.putInt(at)
        texts.forEach(out::put)
        out.put(search)
        keys.forEach { out.putLong(it[0]) }
        for (field in 1..3) keys.forEach { out.putInt(it[field].toInt()) }
        numbers.forEach { out.putLong(it.first) }
        numbers.forEach { out.putInt(it.second) }
        out.put(names)
        file.writeBytes(out.array().copyOf(out.position()))
        return file
    }
}

class CatalogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun sample() = CatalogFile()
        .article("00012345", "5901234567892", "Ser żółty Gouda", "9.99", brand = "Łąka")
        .article("02000001", "5901359062013", "PIWO 4X0.5L", "23.99", multipack = 4, others = listOf(Triple("5901359062020", 1, 4)))
        .article("777", "2412345000001", "SZYNKA NA WAGĘ", "40.00", unit = "A.Wa")
        .article("778", "2912345000000", "POMIDORY", "10.00", unit = "A.Wa")

    @Test
    fun findsByEveryKindOfCode() {
        Catalog(sample().write(folder.newFile())).use { catalog ->
            assertEquals("Ser żółty Gouda", catalog.read(catalog.find("5901234567892").single().index).name)
            // ITM8 z zerami i bez nich nie jest kodem na listę.
            assertEquals("", catalog.find("12345").single().code)
            assertEquals("", catalog.find("00012345").single().code)
            val can = catalog.find("5901359062020").single()
            assertEquals(1 to 4, can.numerator to can.denominator)
            assertTrue(catalog.find("5909999999999").isEmpty())
            assertEquals("Soki", catalog.nomenclatureName("0102"))
            assertEquals("06713", catalog.storeNumber)
            assertEquals(LocalDate.of(2026, 12, 26), catalog.salesTo)
            assertEquals("777", catalog.byNumber("0777")?.itm8)
        }
    }

    @Test
    fun findsByNameWithoutPolishLetters() {
        Catalog(sample().write(folder.newFile())).use { catalog ->
            assertEquals(listOf(0), catalog.find("zolty laka").map { it.index })
            assertEquals(listOf(0), catalog.find("ŻÓŁTY gou").map { it.index })
            assertEquals(listOf(2), catalog.find("wage szyn").map { it.index })
            assertTrue(catalog.find("ser masło").isEmpty())
            assertTrue(catalog.find("   ").isEmpty())
        }
    }

    @Test
    fun readsScaleLabels() {
        val today = LocalDate.of(2026, 12, 27)
        Catalog(sample().write(folder.newFile())).use { catalog ->
            val price = catalog.find("2412345049208").single()
            assertEquals("2412345049208", price.scaleCode)
            val ham = catalog.read(price.index)
            assertEquals(BigDecimal("1.230"), Catalog.scaleQuantity(price.scaleCode, ham, false, today))
            assertEquals("Etykieta 49,20 zł = 1,23 kg", Catalog.scaleNote(price.scaleCode, ham, false, today))
            assertEquals("Etykieta 4,92 kg", Catalog.scaleNote(price.scaleCode, ham, true, today))
            val weight = catalog.find("2912345012305").single()
            assertEquals("Etykieta 1,23 kg", Catalog.scaleNote(weight.scaleCode, catalog.read(weight.index), false, today))
            // Kod z kartoteki (zera zamiast ceny) i początek kodu to zwykły artykuł.
            assertEquals("", catalog.find("2412345000001").single().scaleCode)
            assertEquals(2, catalog.find("2412345").single().index)
        }
    }

    @Test
    fun rejectsBrokenFile() {
        val whole = sample().write(folder.newFile()).readBytes()
        for (size in listOf(0, 7, 40, whole.size - 1)) {
            val broken = folder.newFile().apply { writeBytes(whole.copyOf(size)) }
            assertThrows(InvalidDataFileException::class.java) { Catalog(broken) }
        }
    }

    @Test
    fun findsNamesAcrossReadBlocks() {
        val big = CatalogFile()
        for (i in 1..3000) big.article("$i", "${5900000000000 + i}", "ARTYKUL NUMER $i Z DLUGA NAZWA", "1.00")
        Catalog(big.write(folder.newFile())).use { catalog ->
            for (i in listOf(1, 1700, 2999, 3000)) assertTrue(catalog.find("numer $i dluga").any { it.index == i - 1 })
            assertEquals(Catalog.RESULT_LIMIT, catalog.find("artykul").size)
        }
    }
}
