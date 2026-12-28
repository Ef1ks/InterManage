package app.retilo.collector.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.retilo.collector.core.Article
import app.retilo.collector.core.Match
import app.retilo.collector.core.PriceLabel
import app.retilo.collector.core.Sticker
import app.retilo.collector.core.StickerArticle
import app.retilo.collector.core.StickerCode
import app.retilo.collector.core.StickerPreset
import app.retilo.collector.core.isPositive
import app.retilo.collector.core.plainMoney
import app.retilo.collector.core.rounded
import app.retilo.collector.core.showDay
import app.retilo.collector.core.showMoney
import app.retilo.collector.core.showNamedDay
import app.retilo.collector.device.ChosenPrinter
import app.retilo.collector.device.Printer
import app.retilo.collector.device.PrinterProblem
import app.retilo.collector.device.PrinterReport
import app.retilo.collector.device.Printers
import app.retilo.collector.device.bluetoothAllowed
import app.retilo.collector.device.showMac
import app.retilo.collector.core.Journal
import java.math.BigDecimal
import java.time.LocalDate

/** Wybrana drukarka, a bez niej najpierw jej wybór i zaraz potem wydruk. */
fun withPrinter(app: AppState, stickers: Boolean, print: (Printer) -> Unit) {
    val settings = app.hub.settings
    val chosen = app.hub.printers.of(if (stickers) settings.stickerPrinter else settings.labelPrinter)
    if (chosen != null) print(chosen) else app.open(PrintersScreen(app, stickers, print))
}

fun openSticker(app: AppState, article: Article, match: Match?, offerRemember: Boolean) {
    val source = StickerArticle.of(article, match, app.hub.today())
    if (source == null) {
        app.hub.feedback.error()
        app.printing.fail("Bez ceny sprzedaży", "${article.name}: naklejka nie została wydrukowana.")
    } else {
        withPrinter(app, stickers = true) { app.open(StickerScreen(app, source, offerRemember)) }
    }
}

/** „Druk cenówek” i „Druk naklejek”: każdy skan od razu drukuje, następny czeka w kolejce. */
class QuickPrintScreen(private val app: AppState, private val stickers: Boolean) : Screen {
    private val hub = app.hub
    private val settings = hub.settings
    private val lookup = Lookup(app, ::found)

    private fun found(article: Article, match: Match) = if (stickers) sticker(article, match) else label(article, match)

    private fun label(article: Article, match: Match) {
        val today = hub.today()
        val label = PriceLabel.of(article, match, today)
            ?: return app.printing.fail("Bez ceny sprzedaży", "${article.name}: cenówka nie została wydrukowana.")
        val promo = if (article.promotionOn(today)) ". W promocji ${showMoney(article.promoPrice)}, na cenówce cena zwykła." else ""
        withPrinter(app, stickers = false) { app.printing.print(it, label, showMoney(label.price) + promo) }
    }

    private fun sticker(article: Article, match: Match) {
        val preset = settings.stickerPreset ?: return openSticker(app, article, match, offerRemember = true)
        val today = hub.today()
        val source = StickerArticle.of(article, match, today)
            ?: return app.printing.fail("Bez ceny sprzedaży", "${article.name}: naklejka nie została wydrukowana.")
        when (val outcome = preset.apply(source, today)) {
            is StickerPreset.Outcome.Problem -> app.printing.fail("Nie wydrukowano: ${article.name}", outcome.text)
            is StickerPreset.Outcome.Ready -> withPrinter(app, stickers = true) {
                val sticker = outcome.sticker
                val prices = if (sticker.withoutMarkdown) showMoney(sticker.oldPrice) else "${showMoney(sticker.oldPrice)} → ${showMoney(sticker.newPrice)}"
                app.printing.print(it, sticker, prices + if (outcome.belowPurchase) ". Uwaga: poniżej ceny zakupu." else "", outcome.belowPurchase)
            }
        }
    }

    private fun forget(preset: StickerPreset) {
        settings.rememberPreset(null)
        app.undo("Kolejny skan otworzy naklejkę") { settings.rememberPreset(preset) }
    }

    @Composable
    override fun Content() {
        OnScan(handler = lookup::scan)
        OnKeys { false }
        DisposableEffect(Unit) {
            app.printing.clear()
            onDispose { }
        }
        val printer = hub.printers.of(if (stickers) settings.stickerPrinter else settings.labelPrinter)
        val preset = settings.stickerPreset.takeIf { stickers }
        Frame(
            if (stickers) "Druk naklejek" else "Druk cenówek", app::back,
            bottom = {
                PrintLine(app)
                ActionButton("Szukaj", { app.open(FindScreen(app, "Co wydrukować?", ::found)) }, Modifier.fillMaxWidth(), ButtonKind.SECONDARY, Icons.Search)
            },
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel {
                    MenuRow(
                        printer?.name ?: "Wybierz drukarkę", { app.open(PrintersScreen(app, stickers) {}) }, Icons.Printer,
                        if (printer == null) "Bez niej nic się nie wydrukuje" else "Dotknij, żeby zmienić",
                    )
                    if (preset != null) {
                        Divider()
                        MenuRow("Każdy skan drukuje", { forget(preset) }, Icons.Sticker, preset.describe().replaceFirstChar(Char::uppercase), trailing = {
                            Icon(Icons.Close, "Zapomnij ustawienia", tint = palette.mutedText)
                        })
                    }
                }
                lookup.notice?.let { Notice(it) }
                if (hub.catalog == null) Notice(missingCatalog(hub))
            }
            Empty(
                Icons.Scan, "Zeskanuj artykuł",
                when {
                    !stickers -> "Cenówka wydrukuje się od razu. W promocji też wychodzi z ceną zwykłą."
                    preset != null -> "Naklejka wydrukuje się od razu, z tymi samymi ustawieniami."
                    else -> "Otworzy się naklejka: wpiszesz nową cenę i wydrukujesz."
                },
            )
        }
        ChoiceSheet(app, lookup)
    }
}

/** Naklejka z przeceną jednego artykułu. */
class StickerScreen(private val app: AppState, private val article: StickerArticle, private val offerRemember: Boolean) : Screen {
    private val hub = app.hub
    private var code by mutableStateOf(article.scanned)
    private val price = NumberEntry(places = 2)
    private var kind by mutableIntStateOf(0)
    private var reason by mutableStateOf("")
    private var validTo by mutableStateOf(hub.today())
    private var count by mutableIntStateOf(1)
    private var withoutMarkdown by mutableStateOf(false)
    private var withoutPrice by mutableStateOf(false)
    private var remember by mutableStateOf(false)
    private var open by mutableStateOf("")
    private var problem by mutableStateOf("")

    init {
        choose(article.scanned)
        // Po skanie zostaje tylko wpisać cenę; reszta ma dobre wartości.
        if (!fixed) open = "price"
    }

    private val fixed get() = code?.markdown == true
    private val oldPrice get() = article.oldPrice(code)

    private fun choose(next: StickerCode?) {
        code = next
        if (next?.markdown == true) {
            withoutMarkdown = false
            withoutPrice = false
            price.set(plainMoney(next.price).replace('.', ','))
        } else {
            price.clear()
        }
    }

    private fun print() {
        val new = price.value?.rounded(2) ?: BigDecimal.ZERO
        val text = code?.code ?: article.ean
        problem = when {
            text.isEmpty() -> "Artykuł nie ma kodu EAN."
            withoutMarkdown -> ""
            !new.isPositive() -> "Wpisz cenę po przecenie."
            new >= oldPrice -> "Cena musi być niższa niż ${showMoney(oldPrice)}."
            else -> ""
        }
        if (problem.isNotEmpty()) {
            hub.feedback.error()
            if (text.isNotEmpty()) open = "price"
            return
        }
        val sticker = Sticker(
            article.nameOf(code), article.brand, text, oldPrice, if (withoutMarkdown) oldPrice else new, Sticker.KINDS[kind], reason.trim(), validTo, count,
            withoutMarkdown, withoutPrice, article.unit, article.netContent, article.share(code),
        )
        if (!withoutMarkdown) app.save { hub.reasons.remember(sticker.reason) }
        if (offerRemember && remember) hub.settings.rememberPreset(StickerPreset.from(sticker, code, hub.today()))
        withPrinter(app, stickers = true) {
            app.printing.print(it, sticker, counted(count, "naklejka", "naklejki", "naklejek"))
            app.close(this)
        }
    }

    @Composable
    override fun Content() {
        OnScan { hub.feedback.error(); app.snack = Snack("Najpierw wydrukuj tę naklejkę albo wróć.") }
        OnKeys { event -> if (event.isEnter) { print(); true } else false }
        val new = price.value ?: BigDecimal.ZERO
        val purchase = article.purchasePrice(code)
        Frame(
            "Naklejka", app::back,
            bottom = {
                if (problem.isNotEmpty()) Text(problem, style = Type.smallStrong, color = palette.danger)
                ActionButton(if (count == 1) "Drukuj" else "Drukuj $count szt.", ::print, Modifier.fillMaxWidth(), icon = Icons.Printer)
            },
        ) {
            Scrolling {
                Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(article.nameOf(code), style = Type.title, color = palette.text)
                    Text("Na kasie ${showMoney(oldPrice)}", style = Type.body, color = palette.text)
                    val note = article.purchaseNote(code)
                    if (note.isNotEmpty()) Text(note, style = Type.small, color = palette.mutedText)
                }
                if (!withoutMarkdown) {
                    NumberField(price, "zł", "Nowa cena", active = !fixed) { if (!fixed) open = "price" }
                    if (new.isPositive()) when {
                        new >= oldPrice -> Badge("Nie niżej niż ${showMoney(oldPrice)}", Tone.WARN)
                        purchase != null && new < purchase -> Badge("Taniej o ${Sticker.percentOff(oldPrice, new)}%, poniżej zakupu!", Tone.DANGER)
                        else -> Badge("Taniej o ${Sticker.percentOff(oldPrice, new)}%", Tone.OK)
                    }
                }
                Panel {
                    if (article.codes.isNotEmpty()) {
                        Pick("Kod", (code?.code ?: article.ean) + if (fixed) " (−${code?.percent}%)" else "") { open = "code" }
                        Divider()
                    }
                    if (!withoutMarkdown) {
                        Pick("Rodzaj", Sticker.KINDS[kind].lowercase().replaceFirstChar(Char::uppercase)) { open = "kind" }
                        Divider()
                        Pick("Przyczyna", reason.ifEmpty { "Bez przyczyny" }) { open = "reason" }
                        Divider()
                        Pick("Ważne do", showNamedDay(validTo)) { open = "day" }
                        Divider()
                    }
                    Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Ile naklejek", Modifier.weight(1f), style = Type.body, color = palette.mutedText)
                        IconAction(Icons.Minus, "Mniej", enabled = count > 1) { count-- }
                        Text("$count", Modifier.clickable { open = "count" }.padding(horizontal = 8.dp, vertical = 12.dp), style = Type.title, color = palette.text, textAlign = TextAlign.Center)
                        IconAction(Icons.Plus, "Więcej", enabled = count < Sticker.MAX_COUNT) { count++ }
                    }
                }
                Panel {
                    SwitchRow("Bez przeceny", withoutMarkdown, "Sama cena z kasy", enabled = !fixed) {
                        withoutMarkdown = it
                        if (!it) withoutPrice = false
                    }
                    Divider()
                    SwitchRow("Bez ceny", withoutPrice, "Sam kod i nazwa", enabled = !fixed) {
                        withoutPrice = it
                        if (it) withoutMarkdown = true
                    }
                    if (offerRemember) {
                        Divider()
                        SwitchRow("Zapamiętaj", remember, "Kolejne naklejki tylko skanem") { remember = it }
                    }
                }
            }
        }
        Windows()
    }

    @Composable
    private fun Pick(label: String, value: String, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(label, style = Type.body, color = palette.mutedText)
            Text(value, Modifier.weight(1f), style = Type.strong, color = palette.text, textAlign = TextAlign.End)
        }
    }

    @Composable
    private fun Windows() {
        val close = { open = "" }
        when (open) {
            "price" -> {
                val done = { problem = ""; close() }
                OnKeys { price.key(it, done) }
                Sheet("Cena po przecenie", close, "Na kasie ${showMoney(oldPrice)}") {
                    Choice(listOf(30, 50, 70).map { it to "−$it%" }, null) { percent ->
                        price.set(plainMoney(StickerPreset.endingNine((oldPrice * BigDecimal(100 - percent)).movePointLeft(2))).replace('.', ','))
                    }
                    NumberField(price, "zł", "Cena")
                    NumberPad(price, "Gotowe", done)
                }
            }
            "count" -> {
                val entry = remember { NumberEntry("$count", places = 0, digits = 2) }
                val done = { entry.value?.toInt()?.takeIf { it > 0 }?.let { count = it }; close() }
                OnKeys { entry.key(it, done) }
                Sheet("Ile naklejek?", close, "Od 1 do ${Sticker.MAX_COUNT}") {
                    NumberField(entry, "szt.")
                    NumberPad(entry, "Gotowe", done)
                }
            }
            "code" -> OptionSheet(
                "Kod na naklejce", listOf(article.ean to "Główny EAN, ${showMoney(article.price)}") + article.codes.map {
                    it.code to if (it.markdown) "Multikod przeceny −${it.percent}%, ${showMoney(it.price)}" else "${it.name}, ${showMoney(it.price)}"
                }, close, "Multikod przeceny ma na kasie już niższą cenę.",
            ) { choose(if (it == 0) null else article.codes[it - 1]); close() }
            "kind" -> OptionSheet("Rodzaj naklejki", Sticker.KINDS.map { it.lowercase().replaceFirstChar(Char::uppercase) to "" }, close) { kind = it; close() }
            "day" -> {
                val today = hub.today()
                DaySheet("Ważne do", validTo, today, listOf("Dziś" to today, "Jutro" to today.plusDays(1), "Pojutrze" to today.plusDays(2)), close) { validTo = it; close() }
            }
            "reason" -> Sheet("Przyczyna", close) {
                TextInput(reason, { reason = it.uppercase().take(40) }, hint = "Wpisz albo wybierz", onDone = close)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Panel {
                        val known = remember { hub.reasons.all() }
                        known.forEachIndexed { i, text ->
                            if (i > 0) Divider()
                            MenuRow(text, { reason = text; close() }, trailing = {})
                        }
                    }
                }
                ActionButton("Gotowe", close, Modifier.fillMaxWidth())
            }
        }
    }
}

/** Wybór drukarki cenówek albo naklejek: z listy sklepu lub skanem adresu z drukarki. */
class PrintersScreen(private val app: AppState, private val stickers: Boolean, private val onChosen: (Printer) -> Unit) : Screen {
    private val hub = app.hub
    private var checking by mutableStateOf<Printer?>(null)
    private var failed by mutableStateOf<Pair<Printer, String>?>(null)
    private var asked: Printer? = null

    private fun check(printer: Printer) {
        if (checking != null) return
        val other = if (stickers) hub.settings.labelPrinter else hub.settings.stickerPrinter
        if (printer.mac == other?.mac) {
            // Naklejka i cenówka ustawiają drukarkę inaczej: jedna do obu psułaby drugi wydruk.
            hub.feedback.error()
            failed = printer to "Ta drukarka drukuje już ${if (stickers) "cenówki" else "naklejki"}. Wybierz drugą, z innymi etykietami."
            return
        }
        failed = null
        checking = printer
        app.background({ hub.printers.check(printer) }) { result ->
            checking = null
            result.onSuccess { report ->
                hub.feedback.ok()
                val chosen = ChosenPrinter(printer.mac, printer.name)
                if (stickers) hub.settings.chooseStickerPrinter(chosen) else hub.settings.chooseLabelPrinter(chosen)
                app.close(this)
                report.warnings.firstOrNull()?.let { app.snack = Snack(it) }
                onChosen(printer)
            }.onFailure {
                hub.feedback.error()
                failed = printer to printerMessage(it)
            }
        }
    }

    @Composable
    override fun Content() {
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val printer = asked ?: return@rememberLauncherForActivityResult
            if (granted) check(printer) else failed = printer to "Bez zgody na Bluetooth kolektor nie połączy się z drukarką."
        }
        val choose = { printer: Printer ->
            asked = printer
            if (bluetoothAllowed(hub.context) || Build.VERSION.SDK_INT < 31) check(printer) else permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
        OnScan { code ->
            val printer = hub.printers.scanned(code)
            if (printer != null) choose(printer) else {
                hub.feedback.error()
                app.snack = Snack("To nie jest adres drukarki. Zeskanuj kod z jej wydruku konfiguracji.")
            }
        }
        OnKeys { event -> event.digit()?.let { digit -> hub.printers.list.getOrNull(digit - 1)?.let(choose); true } ?: false }
        val chosen = if (stickers) hub.settings.stickerPrinter else hub.settings.labelPrinter
        val other = if (stickers) hub.settings.labelPrinter else hub.settings.stickerPrinter
        val list = hub.printers.list + listOfNotNull(hub.printers.of(chosen)?.takeIf { it.unlisted })
        Frame(if (stickers) "Drukarka naklejek" else "Drukarka cenówek", app::back) {
            Scrolling {
                failed?.let { (printer, text) -> Notice(NoticeData(Tone.DANGER, "Nie wybrano: ${printer.name}", text), action = "Spróbuj jeszcze raz") { choose(printer) } }
                if (list.isNotEmpty()) Panel {
                    list.forEachIndexed { i, printer ->
                        if (i > 0) Divider()
                        MenuRow(
                            printer.name, { choose(printer) }, Icons.Printer,
                            when (printer.mac) {
                                checking?.mac -> "Łączę, to trwa do kilkunastu sekund…"
                                other?.mac -> if (stickers) "Drukuje cenówki" else "Drukuje naklejki"
                                else -> printer.model.ifEmpty { showMac(printer.mac) }
                            },
                            trailing = {
                                if (printer.mac == checking?.mac) CircularProgressIndicator(Modifier.heightIn(max = 24.dp), color = palette.text, strokeWidth = 2.dp)
                                else if (printer.mac == chosen?.mac) Icon(Icons.Check, "Wybrana", tint = palette.text)
                            },
                        )
                    }
                }
                Text(
                    (if (list.isEmpty()) "Sklep nie ma jeszcze drukarek w retilo. Dodasz je w Kolektory, Urządzenia. " else "") +
                        "Możesz też zeskanować kod z adresem Bluetooth z drukarki.",
                    Modifier.padding(horizontal = 4.dp), style = Type.body, color = palette.mutedText,
                )
            }
        }
    }
}

private fun printerMessage(error: Throwable): String {
    if (error !is PrinterProblem) Journal.write("Drukarka", error)
    return if (error is PrinterProblem) error.message.orEmpty() else "Nie udało się połączyć z drukarką."
}

/** Stan drukarki, wydruk próbny, położenie wydruku i mierzenie etykiet. */
class PrinterScreen(private val app: AppState, private val stickers: Boolean) : Screen {
    private val hub = app.hub
    private val printer get() = hub.printers.of(if (stickers) hub.settings.stickerPrinter else hub.settings.labelPrinter)
    private var busy by mutableStateOf("")
    private var report by mutableStateOf<PrinterReport?>(null)
    private var result by mutableStateOf<NoticeData?>(null)
    private var moving by mutableStateOf(false)
    private var right by mutableFloatStateOf(0f)
    private var up by mutableFloatStateOf(0f)

    private fun <T> run(what: String, work: (Printer) -> T, done: (T) -> Unit) {
        val target = printer ?: return
        if (busy.isNotEmpty()) return
        busy = what
        result = null
        app.background({ work(target) }) { outcome ->
            busy = ""
            outcome.onSuccess { hub.feedback.ok(); done(it) }.onFailure {
                hub.feedback.error()
                result = NoticeData(Tone.DANGER, "Nie udało się", printerMessage(it))
            }
        }
    }

    private fun test() = run("Drukuję próbną etykietę…", {
        if (stickers) hub.printers.testSticker(it, hub.today()) else hub.printers.testLabel(it, hub.today())
    }) { result = NoticeData(Tone.OK, "Wydrukowano próbną etykietę") }

    private fun move(byRight: Float, byUp: Float) {
        val target = printer ?: return
        right = (right + byRight).coerceIn(-Printers.MAX_OFFSET_MM, Printers.MAX_OFFSET_MM)
        up = (up + byUp).coerceIn(-Printers.MAX_OFFSET_MM, Printers.MAX_OFFSET_MM)
        hub.printers.move(target, right, up)
    }

    @Composable
    override fun Content() {
        val current = printer
        OnScan { hub.feedback.error() }
        OnKeys { false }
        LaunchedEffect(current?.mac) { if (current != null && bluetoothAllowed(hub.context)) run("Sprawdzam drukarkę…", hub.printers::check) { report = it } }
        Frame(if (stickers) "Drukarka naklejek" else "Drukarka cenówek", app::back) {
            Scrolling {
                Panel {
                    MenuRow(current?.name ?: "Wybierz drukarkę", { app.open(PrintersScreen(app, stickers) {}) }, Icons.Printer, current?.let { showMac(it.mac) }.orEmpty())
                    for ((label, value) in report?.facts.orEmpty()) {
                        Divider()
                        Fact(label, value)
                    }
                }
                if (busy.isNotEmpty()) Notice(NoticeData(Tone.INFO, busy, "Drukarka musi być włączona i blisko."))
                for (warning in report?.warnings.orEmpty()) Notice(NoticeData(Tone.WARN, warning))
                result?.let { Notice(it) }
                if (current != null) Panel {
                    MenuRow("Wydrukuj próbną", ::test, Icons.Tag, trailing = {})
                    if (!stickers) {
                        Divider()
                        MenuRow("Przesuń wydruk", {
                            run("Czytam ustawienia drukarki…", hub.printers::offsets) { (x, y) -> right = x; up = y; moving = true }
                        }, Icons.Shelf, "Gdy cenówka wychodzi krzywo na etykiecie")
                    }
                    Divider()
                    MenuRow("Zmierz etykiety z przerwą", { calibrate(false) }, Icons.Box, "Po zmianie rolki; wysunie kilka etykiet", trailing = {})
                    Divider()
                    MenuRow("Zmierz etykiety z czarnym znacznikiem", { calibrate(true) }, Icons.Box, "Znacznik jest na spodzie rolki", trailing = {})
                    if (!stickers) {
                        Divider()
                        MenuRow("Napraw czcionkę ceny", {
                            run("Wysyłam czcionkę, to trwa do minuty…", { hub.printers.priceTest(it, hub.today()) }) { result = NoticeData(Tone.OK, "Wydrukowano trzy etykiety", it) }
                        }, Icons.Edit, "Gdy cena jest nieczytelna albo jej brak", trailing = {})
                    }
                }
            }
        }
        if (moving) Sheet("Przesuń wydruk", { moving = false }, "Drukarka zapamięta to przy najbliższym wydruku.") {
            Text(
                "${millimetres(right)} ${if (right < 0) "w lewo" else "w prawo"}, ${millimetres(up)} ${if (up < 0) "w dół" else "w górę"}",
                Modifier.fillMaxWidth(), style = Type.title, color = palette.text, textAlign = TextAlign.Center,
            )
            val step = Printers.OFFSET_STEP_MM
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Lewo", { move(-step, 0f) }, Modifier.weight(1f), ButtonKind.SECONDARY, Icons.Left)
                ActionButton("Prawo", { move(step, 0f) }, Modifier.weight(1f), ButtonKind.SECONDARY, Icons.Right)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Góra", { move(0f, step) }, Modifier.weight(1f), ButtonKind.SECONDARY, Icons.Up)
                ActionButton("Dół", { move(0f, -step) }, Modifier.weight(1f), ButtonKind.SECONDARY, Icons.DownArrow)
            }
            ActionButton("Wydrukuj próbną", ::test, Modifier.fillMaxWidth(), busy = busy.isNotEmpty())
        }
    }

    private fun calibrate(blackMark: Boolean) = run("Mierzę etykiety…", { hub.printers.calibrate(it, blackMark) }) {
        result = NoticeData(Tone.OK, "Etykiety zmierzone", it)
    }

    private fun millimetres(value: Float) = "%.1f mm".format(kotlin.math.abs(value)).replace('.', ',')
}
