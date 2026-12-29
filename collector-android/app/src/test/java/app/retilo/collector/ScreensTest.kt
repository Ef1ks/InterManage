package app.retilo.collector

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.retilo.collector.device.ChosenPrinter
import app.retilo.collector.ui.AppState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.URL
import java.util.zip.InflaterInputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "pl-w360dp-h640dp-xhdpi")
class ScreensTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val folder = System.getProperty("podglad").orEmpty()
    private val hub get() = ApplicationProvider.getApplicationContext<CollectorApp>().hub
    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun shot(name: String) {
        rule.waitForIdle()
        scenario.onActivity {
            val view = it.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(folder, "$name.png").outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
    }

    private fun tap(text: String) {
        val byText = rule.onAllNodesWithText(text, substring = false)
        if (byText.fetchSemanticsNodes().isNotEmpty()) byText.onLast().performClick()
        else rule.onAllNodesWithContentDescription(text).onFirst().performClick()
        rule.waitForIdle()
    }

    private fun type(keys: String) = keys.forEach { tap(it.toString()) }
    private fun app(): AppState {
        var state: AppState? = null
        scenario.onActivity { activity -> state = MainActivity::class.java.getDeclaredField("app").also { it.isAccessible = true }.get(activity) as AppState }
        return state!!
    }

    private fun scan(code: String) {
        val app = app()
        rule.runOnUiThread { app.scanned(code) }
        rule.waitForIdle()
    }

    private fun pair() {
        hub.settings.useServer("http://127.0.0.1:8099")
        // Windows nie podmieni otwartej kartoteki (Android tak), więc leży tu, zanim program ją otworzy.
        val target = File(hub.context.filesDir, "sklep-6713/artykuly.dat")
        target.parentFile!!.mkdirs()
        InflaterInputStream(URL("http://127.0.0.1:8099/api/collector/catalog").openStream()).use { input -> target.outputStream().use(input::copyTo) }
        val thread = Thread { hub.sync.pair("12345678") }
        thread.start()
        thread.join()
        repeat(100) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (hub.catalog != null && hub.expiry.rounds.isNotEmpty() && hub.printers.list.isNotEmpty()) return
            Thread.sleep(50)
        }
        println("Dane: katalog ${hub.catalog?.count}, obchody ${hub.expiry.rounds.size}, drukarki ${hub.printers.list.size}, problem ${hub.sync.problem}")
    }

    private fun run(prefix: String, steps: () -> Unit) {
        org.junit.Assume.assumeTrue(folder.isNotEmpty())
        scenario = ActivityScenario.launch(MainActivity::class.java)
        try { steps() } catch (e: Throwable) { shot("$prefix-BLAD"); throw e }
    }

    @Test fun parowanie() = run("p") { shot("p1-parowanie") }

    @Test fun artykul() = run("a") {
        pair(); shot("a1-start")
        scan("5906660548089"); shot("a2-artykul")
        scan("5901359062020"); shot("a3-multikod")
        scan("59012344"); shot("a4-promocja")
        scan("5012345678919"); shot("a5-przecena")
        scan("5999999999999"); shot("a6-nieznany")
    }

    @Test fun listy() = run("l") {
        pair(); tap("Listy"); shot("l1-lista")
        scan("5906660548089"); shot("l3-ilosc")
        type("12"); scan("5901359062020"); shot("l4-multikod")
        tap("Pojedyncze sztuki"); type("3"); shot("l4b-sztuki"); tap("Dodaj")
        scan("5901359062013"); shot("l4c-juz-jest"); tap("Całe 4-paki"); type("2"); shot("l4d-paki"); tap("Dodaj")
        scan("5906660548089"); type("4"); shot("l4e-razem")
        scan("59012344"); type("1"); tap("Dodaj"); shot("l5-lista")
        tap("Wyślij"); shot("l6-wyslij"); tap("Protokół"); shot("l7-protokol")
    }

    /** Otwarta lista sama pokazuje, że doszła, także przy pozycjach. */
    @Test fun wyslanie() = run("w") {
        pair(); tap("Listy"); scan("5906660548089"); type("3"); tap("Dodaj")
        tap("Wyślij"); tap("Tylko wyślij")
        rule.waitUntil(5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            rule.onAllNodesWithText("Lista wysłana").fetchSemanticsNodes().isNotEmpty()
        }
        shot("w1-wyslana")
        assertEquals(1, rule.onAllNodesWithText("· wysłane", substring = true).fetchSemanticsNodes().size)
    }

    /** MM pyta o sklep, a po wysłaniu lista jest zamknięta. */
    @Test fun mm() = run("x") {
        pair(); tap("Listy"); scan("5906660548089"); type("3"); tap("Dodaj")
        tap("Wyślij"); tap("Protokół"); tap("MM"); shot("x1-sklep")
        tap("10024 Nowa Sól"); shot("x2-wydruk"); tap("Drukuj 1 kopię")
        rule.waitUntil(5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            rule.onAllNodesWithText("Lista wysłana").fetchSemanticsNodes().isNotEmpty()
        }
        shot("x3-wyslana"); scan("59012344"); shot("x4-nowa")
    }

    @Test fun promocje() = run("m") {
        pair(); tap("Promocje"); shot("m1-puste")
        scan("5012345678902"); shot("m2-cena")
        tap("−30%"); tap("Dodaj"); shot("m3-koniec")
        tap("Tydzień"); shot("m4-lista")
        scan("5906660548089"); type("29,99"); shot("m5-druga"); tap("Dodaj")
        tap("Wyślij"); shot("m6-wyslij")
    }

    @Test fun druk() = run("d") {
        pair(); tap("Druk cenówek"); shot("d1-druk")
        scan("5012345678902"); shot("d2-drukarki")
        app().let { rule.runOnUiThread { it.home() } }
        tap("Druk naklejek"); shot("d3-naklejki")
        rule.runOnUiThread { hub.settings.chooseStickerPrinter(ChosenPrinter("AC3FA4000002", "Zebra nabiał")) }
        scan("5012345678902"); shot("d4-cena")
        tap("−50%"); tap("Gotowe"); shot("d6-gotowa")
    }

    @Test fun daty() = run("e") {
        pair(); tap("Daty ważności"); shot("e1-daty")
        tap("Wykładanie"); scan("5012345678902"); shot("e2-z-bazy")
        tap("To inna dostawa"); type("6"); tap("Dalej"); shot("e3-data")
        type("281226"); tap("Zapisz"); shot("e4-przod")
        tap("Wyłożę na przód"); shot("e5-zapisane")
        app().let { rule.runOnUiThread { it.back() } }
        tap("Nabiał, sobota"); shot("e6-obchod")
        scan("R000001"); shot("e7-regal")
        tap("Cały regał"); shot("e8-polka")
        scan("5012345678902"); shot("e9-artykul")
        app().let { rule.runOnUiThread { it.home() } }
        tap("Daty ważności"); tap("Układanie półek"); scan("P000001"); scan("5906660548089"); shot("e10-polka")
    }

    @Test fun inwentaryzacja() = run("i") {
        pair(); shot("i1-start")
        tap("Inwentaryzacja 48 Zimowa"); shot("i2-pytanie"); tap("Włącz"); shot("i3-pusty")
        scan("5906660548089"); type("0"); tap("Dodaj"); shot("i4-zero")
        scan("5012345678902"); type("7"); tap("Dodaj")
        tap("Wgraj"); shot("i5-wydruk"); tap("Drukuj 1 kopię")
        repeat(40) { if (hub.lists.visible.single().waiting.isNotEmpty()) Thread.sleep(50) }
        rule.waitForIdle(); shot("i6-wyslana")
        scan("59012344"); shot("i7-nowa"); tap("Nowa lista"); shot("i8-ilosc")
        app().let { rule.runOnUiThread { it.home() } }; shot("i9-listy")
    }

    /** W inwentaryzacji nie ma „Skan = 1 sztuka”, a waga w kodzie 24 wymaga potwierdzenia. */
    @Test fun inwentaryzacjaIlosci() = run("j") {
        pair(); rule.runOnUiThread { hub.settings.changeOnePerScan(true); hub.switchInventory(true); app().home() }; rule.waitForIdle()
        scan("5906660548089"); shot("j1-ilosc")
        assertEquals(0, rule.onAllNodesWithText("Skan = 1 sztuka").fetchSemanticsNodes().size)
        type("2"); tap("Dodaj")
        assertEquals("2", hub.lists.visible.single().visible.single().entered.toPlainString())
        scan("2412345049208"); shot("j2-kod24")
        tap("24: waga"); shot("j3-pytanie"); tap("Zostaw cenę")
        assertEquals(0, rule.onAllNodesWithText("Kod 24 jako waga?").fetchSemanticsNodes().size)
        tap("24: waga"); tap("Włącz wagę"); shot("j4-waga")
    }

    @Test fun ustawienia() = run("u") { pair(); tap("Ustawienia"); shot("u1-ustawienia") }

    @Test @Config(sdk = [36], qualifiers = "pl-w360dp-h640dp-night-xhdpi") fun ciemny() = run("n") {
        pair(); shot("n1-start"); scan("59012344"); shot("n2-promocja")
        app().let { rule.runOnUiThread { it.home() } }
        tap("Listy"); scan("5906660548089"); shot("n3-ilosc")
    }

    @Test fun duzeLitery() = run("g") {
        pair(); rule.runOnUiThread { hub.settings.changeTextSize(2) }; shot("g1-start")
        scan("5900000000008"); shot("g2-artykul")
    }
}
