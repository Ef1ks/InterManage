package app.retilo.collector

import app.retilo.collector.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

class ExpiryTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val now = LocalDateTime.of(2026, 12, 27, 10, 0)
    private val sent = ArrayList<String>()
    private val finished = ArrayList<String>()
    private var fail = false
    private var downloads = 0
    private var data = """
        D	3
        R	N	01	3	0
        R	N	0102	3	1
        R	I	00000099	3	0
        B	b1	00000007	20270105	12	O	B	0
        B	b2	00000007	20270101	3	O	C	1
        K	k1	R000001	Regał A1	Alejka 1	RACK	1	1
        S	s1	P000001	k1	1
        S	s2	P000002	k1	2
        P	s1	00000007	590	Jogurt
        O	r1	Alejka 1
    """.trimIndent()
    private val server = object : Expiry.Server {
        override fun shelfEnabled() = true
        override fun sendActions(lines: String) { if (fail) throw IOException() else sent.add(lines) }
        override fun finishRound(id: String) { finished.add(id) }
        override fun data() = (data to "v${++downloads}")
        override fun round(id: String) =
            "L\t1\tb2\t00000007\t590\tJogurt\tX\tR\t20270101\t3\t\tH\t5\tO\t2 szt.\ts1\n" +
                "L\t2\tb1\t00000007\t590\tJogurt\tX\tR\t20270105\t12\t\tL\t1\tO\t\ts2\n"
    }

    private fun synced() = Expiry(folder.root).apply { load(); assertTrue(sync(server, "1", "v1")) }

    @Test
    fun rulesMapAndBatches() {
        val expiry = synced()
        assertTrue(expiry.enabled)
        assertTrue(expiry.askLegacy("5", "010203"))
        assertFalse(expiry.askLegacy("5", "010300"))
        assertFalse(expiry.askLegacy("099", "010203"))
        assertEquals(listOf("b2", "b1"), expiry.openOf("7").map { it.id })
        assertEquals("Regał A1 · półka 2", expiry.place(expiry.shelfByCode("P000002")))
        assertEquals(2, expiry.shelvesOf(expiry.rackByCode("R000001")!!.id).size)
        assertEquals("Jogurt", expiry.productsOn("s1").single().name)
        assertEquals("P000002", Expiry.placeCode(" p000002 "))
        assertNull(Expiry.placeCode("5901234"))
    }

    @Test
    fun actionsWorkOfflineAndGoOnce() {
        val expiry = synced()
        val round = expiry.rounds.single()
        expiry.act(round, round.items[0], RoundAction.DEPLETED, now)
        expiry.adjust(round, round.items[1], BigDecimal(4), now)
        assertTrue(expiry.rounds.single().open.isEmpty())
        expiry.layOut("8", LocalDate.of(2027, 2, 1), BigDecimal("2.5"), BigDecimal.ZERO, now)
        val shelf = expiry.shelfByCode("P000002")!!
        expiry.putOnShelf(shelf, ShelfProduct("8", "591", "Masło"), now)

        val again = Expiry(folder.root).apply { load() }
        assertEquals("4", plainNumber(again.openOf("7").single().quantity))
        assertEquals("Masło", again.productsOn(shelf.id).single().name)
        assertEquals(4, again.waitingActions)
        fail = true
        assertThrows(IOException::class.java) { again.sync(server, "1", "v1") }
        assertEquals(4, again.waitingActions)
        fail = false
        again.finish(round)
        assertTrue(again.sync(server, "1", "v1"))
        assertEquals(listOf("r1"), finished)
        assertEquals(4, sent.single().lines().count(String::isNotEmpty))
        assertEquals("NEW\t\t8\t20270201\t2.5\t0\t\t20261227100000", sent.single().lines()[2].substringAfter('\t'))
        assertEquals(0, again.waitingActions)
        // Ta sama wersja danych: bez pobierania.
        val before = downloads
        assertFalse(again.sync(server, "1", "v$before"))
        assertEquals(before, downloads)
    }

    @Test
    fun undoUntilSent() {
        val expiry = synced()
        val round = expiry.rounds.single()
        val id = expiry.act(round, round.items[0], RoundAction.WRITTEN_OFF, now)
        assertTrue(expiry.undo(id))
        assertEquals(2, expiry.rounds.single().open.size)
        assertEquals(2, expiry.openOf("7").size)
        assertFalse(expiry.undo(id))
    }

    @Test
    fun cancelledRoundAndDisabledModule() {
        val expiry = synced()
        data = data.lines().filterNot { it.startsWith("O") }.joinToString("\n")
        assertTrue(expiry.sync(server, "1", "nowa"))
        assertTrue(expiry.rounds.isEmpty())
        assertTrue(expiry.sync(server, "0", ""))
        assertFalse(expiry.enabled)
        assertFalse(expiry.sync(server, "0", ""))
    }

    @Test
    fun typedDays() {
        val today = now.toLocalDate()
        assertEquals(LocalDate.of(2027, 1, 5), Expiry.typedDay("0501", today))
        assertEquals(LocalDate.of(2026, 12, 31), Expiry.typedDay("3112", today))
        assertEquals(LocalDate.of(2027, 2, 28), Expiry.typedDay("280227", today))
        assertEquals(LocalDate.of(2027, 2, 28), Expiry.typedDay("28.02.2027", today))
        for (bad in listOf("", "310227", "123", "010130", "0101")) if (bad != "0101") assertNull(bad, Expiry.typedDay(bad, today))
    }
}
