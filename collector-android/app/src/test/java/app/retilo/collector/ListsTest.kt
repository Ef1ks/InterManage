package app.retilo.collector

import app.retilo.collector.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

class ListsTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val now = LocalDateTime.of(2026, 12, 27, 10, 0)
    private val posted = ArrayList<Map<String, String>>()
    private var answer = mapOf<String, String>()
    private val post: Post = { path, form -> posted.add(form + ("path" to path)); answer }

    private fun line(itm8: String, entered: String, numerator: Int = 1, denominator: Int = 1, region: String = "01") =
        ProtocolLine(itm8, "c$itm8", "e$itm8", "Artykuł\t$itm8", "", BigDecimal(entered), numerator, denominator, region = region)

    private fun lists() = ProtocolLists(File(folder.root, "listy")).apply { load(now) }

    private fun ProtocolStore.sendAll() = waiting.forEach { send(it, post, now) }

    @Test
    fun articleCountedInPiecesAndPacksIsFoundInBothUnits() {
        val list = lists().create(now)
        list.add(line("2", "3", 1, 4), now)
        list.add(line("2", "2"), now)
        list.add(line("1", "5"), now)
        assertEquals(listOf("2", "3"), list.ofArticle("2").map { it.entered.toPlainString() })
        assertEquals(0, BigDecimal("0.75").compareTo(list.ofArticle("2").last().quantity))
        assertTrue(list.ofArticle("3").isEmpty())
    }

    @Test
    fun sendsOnlyChanges() {
        val list = lists().create(now)
        list.add(line("1", "5"), now)
        list.add(line("2", "8", 1, 4), now)
        list.add(line("1", "2"), now)
        assertEquals(listOf("1", "2"), list.visible.map { it.itm8 })
        assertTrue(list.prepareSend("", "", now))
        assertFalse(list.unsent)
        list.sendAll()
        assertEquals("2\tc2\te2\tArtykuł 2\t\t8\t2\t1/4\n1\tc1\te1\tArtykuł 1\t\t7\t7\t1/1\n", posted.single()["lines"])
        assertEquals("Rej. 01 · 9 szt.", posted.single()["name"])
        assertFalse(list.prepareSend("", "", now))

        list.change(list.visible[0], BigDecimal("3"))
        list.change(list.visible[1], BigDecimal.ZERO)
        assertEquals(1, list.count)
        assertTrue(list.prepareSend("1", "2", now))
        list.sendAll()
        assertEquals("2\tc2\te2\tArtykuł 2\t\t-8\t-2\t1/4\n1\tc1\te1\tArtykuł 1\t\t-4\t-4\t1/1\n", posted.last()["lines"])
        assertEquals("1" to "2", posted.last()["output"] to posted.last()["print"])
    }

    @Test
    fun inventoryGoesWholeAndOnlyOnce() {
        val all = lists().also { it.create(now).add(line("9", "1"), now) }
        all.inventoryMode = true
        assertTrue(all.visible.isEmpty())
        val list = all.create(now)
        list.add(line("1", "0"), now)
        list.add(line("2", "7"), now)
        list.add(line("3", "4"), now)
        list.remove(list.visible.first())
        assertEquals(listOf("2", "1"), list.visible.map { it.itm8 })
        assertTrue(list.prepareSend("inventory", "1", now))
        answer = mapOf("output" to "ok", "macro" to "brak trwającej inwentury.")
        list.sendAll()
        assertEquals("1\tc1\te1\tArtykuł 1\t\t0\t0\t1/1\n2\tc2\te2\tArtykuł 2\t\t7\t7\t1/1\n", posted.single()["lines"])
        assertEquals("inventory" to "1", posted.single()["output"] to posted.single()["print"])
        assertEquals(
            "Nie wczytano do Mercalys: brak trwającej inwentury. Lista czeka w retilo: Kolektory, Inwentaryzacje.", list.lastResult?.note,
        )

        val again = lists().also { it.inventoryMode = true }.visible.single()
        assertTrue(again.locked)
        assertEquals(2, again.count)
        assertFalse(again.prepareSend("inventory", "1", now))
        assertEquals("9", lists().visible.single().visible.single().itm8)
    }

    /** MM idzie w całości, z numerem sklepu i tylko raz; dalszy towar to już nowa lista. */
    @Test
    fun transferNamesStoreAndGoesOnlyOnce() {
        val stores = TransferStore.parse(
            mapOf("count" to "2", "store.1.number" to "09575", "store.1.name" to "Zielona Góra", "store.2.number" to "10024"),
        )
        assertEquals(listOf("09575 Zielona Góra", "10024"), stores.map { it.label })
        assertEquals(stores, TransferStore.read(TransferStore.format(stores)))
        assertTrue(TransferStore.read("").isEmpty())

        val list = lists().create(now)
        list.add(line("1", "5"), now)
        assertTrue(list.prepareSend("", "", now))
        list.sendAll()
        list.add(line("1", "2"), now)
        assertTrue(list.prepareSend(ListOutputs.TRANSFER, "1", now, stores[0]))
        answer = mapOf("output" to "ok", "macro" to "ok")
        list.sendAll()
        assertEquals("1\tc1\te1\tArtykuł 1\t\t7\t7\t1/1\n", posted.last()["lines"])
        assertEquals("6" to "09575", posted.last()["output"] to posted.last()["target"])
        assertEquals(
            "MM na 09575 Zielona Góra: komputer sklepu utworzy ją w Mercalys i wydrukuje. Drugi sklep już ją widzi.",
            list.lastResult?.note,
        )
        assertFalse(list.lastResult!!.problem)

        val again = lists().visible.single()
        assertTrue(again.locked && again.transferred)
        assertFalse(again.prepareSend(ListOutputs.TRANSFER, "1", now, stores[0]))

        val unknown = lists().create(now)
        unknown.add(line("2", "1"), now)
        unknown.prepareSend(ListOutputs.TRANSFER, "0", now, stores[1])
        answer = mapOf("output" to "nieznany towar (1), dokończ w panelu.", "macro" to "nieznany towar (1), dokończ w panelu.")
        unknown.sendAll()
        assertEquals("MM jeszcze nie ruszyła: nieznany towar (1), dokończ w panelu.", unknown.lastResult?.note)
        assertTrue(unknown.lastResult!!.problem)
    }

    @Test
    fun survivesRestartAndRepeatsWithSameId() {
        val list = lists().create(now)
        list.rename("Nabiał = lodówka")
        list.add(line("1", "1.5"), now)
        list.prepareSend("order", "", now)
        assertThrows(IOException::class.java) { list.send(list.waiting.single(), { _, _ -> throw IOException() }, now) }

        val again = lists().visible.single()
        assertEquals("Nabiał = lodówka", again.title)
        assertEquals("1.5", plainNumber(again.visible.single().entered))
        val id = again.waiting.single().name
        answer = mapOf("output" to "ok")
        again.sendAll()
        assertEquals(id, posted.single()["id"] + ".txt")
        assertEquals("Nabiał = lodówka", posted.single()["name"])
        assertEquals("Zamówienie: plik poszedł na komputer sklepu.", lists().visible.single().lastResult?.note)
        assertTrue(again.waiting.isEmpty())
    }

    @Test
    fun interruptedSendIsNeitherLostNorDoubled() {
        val list = lists().create(now)
        list.add(line("1", "1"), now)
        list.prepareSend("", "", now)
        val outbox = list.waiting.single().parentFile!!
        // Przerwane tuż przed nazwaniem pliku: lista ma już zapisane, że poszło.
        list.waiting.single().renameTo(File(outbox, list.waiting.single().name.replace(".txt", ".tmp")))
        // Przerwane przed zapisaniem listy: obcy plik, pozycje są dalej na liście.
        File(outbox, "obcy.tmp").writeText("started=1\n\n1\tx\n")
        val again = lists().visible.single()
        assertEquals(1, again.waiting.size)
        assertFalse(again.unsent)
        assertEquals(1, outbox.listFiles()!!.size)
    }

    @Test
    fun sentListDisappearsButRestoredStays() {
        val all = lists()
        val list = all.create(now)
        list.add(line("1", "1"), now)
        assertFalse(list.clearIfOld(now.plusDays(1)))
        list.prepareSend("", "", now)
        assertFalse(list.clearIfOld(now.plusDays(1)))
        list.sendAll()
        assertFalse(list.clearIfOld(now.plusMinutes(119)))
        assertTrue(list.clearIfOld(now.plusMinutes(121)))
        assertTrue(all.visible.isEmpty())
        all.removed.single().restore()
        assertEquals(1, all.visible.single().count)
        assertFalse(list.clearIfOld(now.plusDays(1)))
        // Po tygodniu usunięta lista schodzi z kolektora.
        list.reset(now)
        assertEquals(1, ProtocolLists(File(folder.root, "listy")).apply { load(now.plusDays(6)) }.removed.size)
        assertEquals(0, ProtocolLists(File(folder.root, "listy")).apply { load(now.plusDays(8)) }.everything.size)
    }

    @Test
    fun wholeListAgain() {
        val list = lists().create(now)
        list.add(line("1", "1"), now)
        list.add(line("2", "2"), now)
        list.prepareSend("", "", now)
        list.change(list.visible[0], BigDecimal.ZERO)
        assertEquals(1, list.markAllUnsent())
        assertTrue(list.nothingSent)
        list.prepareSend("", "", now)
        list.sendAll()
        assertEquals("1\tc1\te1\tArtykuł 1\t\t1\t1\t1/1\n", posted.last()["lines"])
    }

    @Test
    fun namesAndNumbers() {
        val all = lists()
        val first = all.create(now)
        val second = all.create(now)
        assertEquals(listOf("Lista 1", "Lista 2"), all.visible.map { it.title })
        for ((region, quantity) in listOf("01" to "1", "14" to "30", "26" to "5", "02" to "4")) {
            second.add(line(region, quantity, region = region), now)
        }
        assertEquals("Rej. 14, 26, 02+ · 40 szt.", second.title)
        first.discard(now)
        assertEquals(1, all.create(now).number)
    }

    @Test
    fun explainsWhatServerDid() {
        fun note(output: String, print: String, vararg values: Pair<String, String>): SendResult {
            val list = lists().create(now)
            list.add(line("1", "1"), now)
            list.prepareSend(output, print, now)
            answer = mapOf(*values)
            list.sendAll()
            return list.lastResult!!
        }
        assertTrue(note("1", "0", "output" to "ok", "macro" to "ok").note.endsWith("w Mercalys."))
        assertTrue(note("1", "2", "output" to "ok", "macro" to "ok").note.endsWith("i wydrukuje."))
        assertTrue(note("1", "2", "output" to "ok", "macro" to "komputer nie odpowiada").problem)
        assertTrue(note("inventory", "", "output" to "brak folderu.").problem)
    }

    @Test
    fun promotions() {
        val today = now.toLocalDate()
        val store = PromoStore(folder.root).apply { load() }
        val end = LocalDate.of(2027, 1, 3)
        val line = PromoLine("1", "590", "Kawa", "X", "10.00", BigDecimal("7.00"), 30, end)
        store.put(line, now)
        assertEquals(end, store.defaultEnd)
        assertTrue(store.prepareSend(true, now))
        answer = mapOf("macro" to "ok")
        store.waiting.forEach { store.send(it, post, now) }
        assertEquals("1\t590\tKawa\tX\t7.00\t20270103\n", posted.single()["lines"])
        assertEquals("" to "1", posted.single()["start"] to posted.single()["macro"])
        assertFalse(store.unsent)
        // Ta sama cena drugi raz to nie zmiana, nowa cena tak.
        store.put(line, now)
        assertFalse(store.unsent)
        store.put(line.copy(price = BigDecimal("5.00")), now)
        assertTrue(store.unsent)
        store.chooseStart(today.plusDays(10), today)
        assertNull(store.defaultEnd)
        val again = PromoStore(folder.root).apply { load() }
        assertEquals(today.plusDays(10), again.startOn(today))
        assertEquals(1, again.count)
        again.reset(now)
        assertEquals(today, again.startOn(today))
        again.restore()
        assertEquals(1, again.count)
        assertEquals(LocalDate.of(2027, 1, 31), PromoLine.monthEnd(LocalDate.of(2026, 12, 30)))
        assertEquals(LocalDate.of(2026, 12, 31), PromoLine.monthEnd(LocalDate.of(2026, 12, 28)))
    }
}
