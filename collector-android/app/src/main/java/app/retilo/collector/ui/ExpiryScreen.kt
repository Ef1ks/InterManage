package app.retilo.collector.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.retilo.collector.core.Article
import app.retilo.collector.core.Expiry
import app.retilo.collector.core.ExpiryBatch
import app.retilo.collector.core.MapRack
import app.retilo.collector.core.MapShelf
import app.retilo.collector.core.Round
import app.retilo.collector.core.RoundAction
import app.retilo.collector.core.RoundItem
import app.retilo.collector.core.ShelfProduct
import app.retilo.collector.core.isPositive
import app.retilo.collector.core.showDay
import app.retilo.collector.core.showNumber
import java.math.BigDecimal
import java.time.LocalDate

class ExpiryScreen(private val app: AppState) : Screen {
    private val hub = app.hub

    @Composable
    override fun Content() {
        hub.revision
        // Kod z półki otwiera ją od razu, artykuł od razu się wykłada.
        OnScan { code ->
            val place = Expiry.placeCode(code)
            if (place != null) app.open(ShelvesScreen(app).apply { openPlace(place) })
            else app.open(LayOutScreen(app).apply { scan(code) })
        }
        val rounds = hub.expiry.rounds
        val go = { position: Int ->
            when (position) {
                1 -> app.open(LayOutScreen(app))
                2 -> app.open(ShelvesScreen(app))
                else -> rounds.getOrNull(position - 3)?.let { app.open(RoundScreen(app, it.id)) }
            }
        }
        OnKeys { event -> event.digit()?.let { go(it); true } ?: false }
        Frame("Daty ważności", app::back) {
            Scrolling {
                Panel {
                    MenuRow("Wykładanie", { go(1) }, Icons.Box, "Data i ilość towaru, który stawiasz na półkę")
                    Divider()
                    MenuRow("Układanie półek", { go(2) }, Icons.Shelf, "Co stoi na której półce")
                }
                Heading("Obchody")
                if (rounds.isEmpty()) {
                    Text("Obchód wybierzesz w retilo: Mapa sklepu, Obchody. Pobierze się tu sam, gdy kolektor ma Wi-Fi.", Modifier.padding(horizontal = 4.dp), style = Type.body, color = palette.mutedText)
                } else Panel {
                    rounds.forEachIndexed { i, round ->
                        if (i > 0) Divider()
                        MenuRow(round.name, { go(i + 3) }, Icons.Calendar, if (round.open.isEmpty()) "Wszystko sprawdzone" else "Zostało ${round.open.size} z ${round.items.size}")
                    }
                }
                val waiting = hub.expiry.waitingActions
                if (waiting > 0) Notice(NoticeData(Tone.INFO, "Do wysłania: $waiting", "Pójdzie samo, gdy kolektor złapie Wi-Fi."))
            }
        }
    }
}

/** Dzień wpisany cyframi, jak na opakowaniu: 0501, 050127. */
private class DayEntry(initial: String = "") {
    val entry = NumberEntry(initial, places = 0, digits = 8)
}

/** Wykładanie: skan, ilość i data; przy krótszej dacie niż na półce ostrzega, że towar idzie na przód. */
class LayOutScreen(private val app: AppState) : Screen {
    private enum class Step { BASE, FORM, GUARD, LEGACY }

    private class Laying(val article: Article, val waiting: List<ExpiryBatch>) {
        var step by mutableStateOf(if (waiting.isEmpty()) Step.FORM else Step.BASE)
        var confirming by mutableStateOf<ExpiryBatch?>(null)
        val quantity = NumberEntry(places = 3)
        val day = DayEntry()
        val legacy = NumberEntry(places = 3)
        var onDay by mutableStateOf(false)
    }

    private val hub = app.hub
    private val expiry = hub.expiry
    private var laying by mutableStateOf<Laying?>(null)
    private var saved by mutableStateOf<NoticeData?>(null)
    private val lookup = Lookup(app, ::found)

    fun scan(code: String) {
        val open = laying
        if (open != null) {
            hub.feedback.error()
            app.snack = Snack("Najpierw dokończ: ${open.article.name}")
            return
        }
        saved = null
        lookup.scan(code)
    }

    private fun found(article: Article, @Suppress("UNUSED_PARAMETER") match: app.retilo.collector.core.Match) {
        hub.feedback.ok()
        laying = Laying(article, expiry.openOf(article.itm8).filter { it.source == "B" && !it.confirmed && it.id.isNotEmpty() })
    }

    private fun next(open: Laying) {
        val quantity = open.quantity.value
        val day = Expiry.typedDay(open.day.entry.text, hub.today())
        if (quantity == null || !quantity.isPositive()) {
            open.onDay = false
            hub.feedback.error()
            return
        }
        if (day == null) {
            // Enter po ilości przechodzi do daty; dopiero zła data to błąd.
            if (open.onDay) hub.feedback.error()
            open.onDay = true
            return
        }
        val oldest = expiry.openOf(open.article.itm8).filter { it.id != open.confirming?.id || it.id.isEmpty() }.minOfOrNull { it.expiry }
        if (oldest != null && day < oldest) {
            hub.feedback.error()
            open.step = Step.GUARD
        } else {
            afterGuard(open)
        }
    }

    private fun afterGuard(open: Laying) {
        val ask = open.confirming == null && expiry.openOf(open.article.itm8).isEmpty() && expiry.askLegacy(open.article.itm8, open.article.subfamily)
        if (ask) open.step = Step.LEGACY else save(open, null)
    }

    private fun save(open: Laying, legacy: BigDecimal?) {
        val day = Expiry.typedDay(open.day.entry.text, hub.today()) ?: return
        val quantity = open.quantity.value ?: return
        record(open, day) {
            val batch = open.confirming
            if (batch != null) expiry.confirm(batch, day, quantity, hub.now()) else expiry.layOut(open.article.itm8, day, quantity, legacy, hub.now())
        }
    }

    private fun record(open: Laying, day: LocalDate, action: () -> String) {
        var id = ""
        if (!app.save { id = action() }) return
        hub.feedback.ok()
        laying = null
        saved = NoticeData(Tone.OK, "Zapisano: ${open.article.name}", "Data ${showDay(day)}. Skanuj następny.")
        hub.sync.wake()
        app.undo("Zapisano datę") { app.save { if (expiry.undo(id)) saved = null else app.snack = Snack("Już poszło do retilo, popraw w przeglądarce.") } }
    }

    @Composable
    override fun Content() {
        hub.revision
        OnScan(handler = ::scan)
        OnKeys { false }
        Frame("Wykładanie", app::back, bottom = {
            ActionButton("Szukaj", { app.open(FindScreen(app, "Co wykładasz?", ::found)) }, Modifier.fillMaxWidth(), ButtonKind.SECONDARY, Icons.Search)
        }) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                lookup.notice?.let { Notice(it) }
                saved?.let { Notice(it) }
            }
            Empty(Icons.Scan, "Zeskanuj towar", "Wpiszesz, ile sztuk stawiasz na półkę i z jaką datą.")
        }
        ChoiceSheet(app, lookup)
        laying?.let { Window(it) }
    }

    @Composable
    private fun Window(open: Laying) {
        val close = { laying = null }
        val name = open.article.name
        when (open.step) {
            Step.BASE -> Sheet(name, close, "Dostawa z bazy ma już datę. Zgadza się?") {
                for (batch in open.waiting) {
                    Column(
                        Modifier.fillMaxWidth().clip(Rounded).background(palette.background).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("${showDay(batch.expiry)}, ${showNumber(batch.quantity)} szt.", style = Type.title, color = palette.text)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton("Zgadza się", { record(open, batch.expiry) { expiry.confirm(batch, batch.expiry, batch.quantity, hub.now()) } }, Modifier.weight(1f))
                            ActionButton("Popraw", {
                                open.confirming = batch
                                open.quantity.set(showNumber(batch.quantity))
                                open.day.entry.set("%02d%02d%02d".format(batch.expiry.dayOfMonth, batch.expiry.monthValue, batch.expiry.year % 100))
                                open.step = Step.FORM
                            }, Modifier.weight(1f), ButtonKind.SECONDARY)
                        }
                    }
                }
                ActionButton("To inna dostawa", { open.step = Step.FORM }, Modifier.fillMaxWidth(), ButtonKind.SECONDARY)
            }
            Step.FORM -> {
                val active = if (open.onDay) open.day.entry else open.quantity
                OnKeys { active.key(it) { next(open) } }
                val oldest = expiry.openOf(open.article.itm8).firstOrNull()
                val day = Expiry.typedDay(open.day.entry.text, hub.today())
                Sheet(name, close, if (oldest == null) "Na półce nie ma towaru ze znaną datą." else "Najkrótsza data na półce: ${showDay(oldest.expiry)}") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Ile wykładasz", style = Type.small, color = palette.mutedText)
                            NumberField(open.quantity, active = !open.onDay) { open.onDay = false }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Data, np. 050127", style = Type.small, color = palette.mutedText)
                            NumberField(open.day.entry, hint = "DDMMRR", active = open.onDay) { open.onDay = true }
                        }
                    }
                    Text(
                        if (day != null) "Ważne do ${showDay(day)}" else if (open.day.entry.text.length >= 6) "Nie ma takiej daty" else " ",
                        style = Type.smallStrong, color = if (day == null) palette.danger else palette.text,
                    )
                    NumberPad(active, if (open.onDay) "Zapisz" else "Dalej", { next(open) }, if (open.onDay) day != null else open.quantity.value != null)
                }
            }
            Step.GUARD -> {
                OnKeys { if (it.isEnter) { afterGuard(open); true } else false }
                Sheet(name, close) {
                    Notice(NoticeData(Tone.DANGER, "Wyłóż NA PRZÓD", "Ta data jest krótsza niż towaru, który już stoi na półce (${showDay(expiry.openOf(open.article.itm8).firstOrNull()?.expiry)})."))
                    ActionButton("Wyłożę na przód", { afterGuard(open) }, Modifier.fillMaxWidth())
                }
            }
            Step.LEGACY -> {
                val done = { save(open, open.legacy.value ?: BigDecimal.ZERO) }
                OnKeys { open.legacy.key(it, done) }
                Sheet(name, close, "Ile starych sztuk stoi teraz na półce?") {
                    NumberField(open.legacy, "szt.")
                    NumberPad(open.legacy, "Zapisz", done)
                }
            }
        }
    }
}

/** Obchód: miejsca po kolei na trasie, a w każdym towar z kończącą się datą. */
class RoundScreen(private val app: AppState, private val id: String) : Screen {
    private val hub = app.hub
    private val expiry = hub.expiry
    private var soldTab by mutableStateOf(false)

    /** Otwarte miejsce: półka (pusty tekst = bez miejsca na mapie) albo cały regał. */
    private var shelf by mutableStateOf<String?>(null)
    private var rack by mutableStateOf<String?>(null)
    private var choosing by mutableStateOf<MapRack?>(null)
    private var item by mutableStateOf<RoundItem?>(null)
    private var counting by mutableStateOf<NumberEntry?>(null)

    private val round: Round? get() = expiry.rounds.firstOrNull { it.id == id }
    private val inPlace get() = shelf != null || rack != null

    private fun leavePlace() {
        shelf = null
        rack = null
        item = null
    }

    private fun scan(code: String) {
        val current = round ?: return
        counting = null
        val place = Expiry.placeCode(code)
        if (place != null) openPlace(current, place) else openItem(current, code)
    }

    private fun openPlace(current: Round, code: String) {
        val found = expiry.shelfByCode(code)
        val foundRack = if (found == null) expiry.rackByCode(code) else null
        if (found == null && foundRack == null) {
            hub.feedback.error()
            app.snack = Snack("Nie znam tego miejsca. Połącz kolektor z Wi-Fi, żeby pobrać mapę.")
            return
        }
        val here = current.open.filter { if (found != null) it.shelfId == found.id else expiry.shelf(it.shelfId)?.rackId == foundRack!!.id }
        if (here.isEmpty()) {
            hub.feedback.ok()
            app.snack = Snack("Tutaj nie ma nic do sprawdzenia.")
            leavePlace()
            return
        }
        hub.feedback.ok()
        leavePlace()
        if (found != null) shelf = found.id
        else if (here.map { it.shelfId }.distinct().size > 1) choosing = foundRack
        else rack = foundRack!!.id
    }

    private fun openItem(current: Round, code: String) {
        val number = hub.catalog?.let { catalog -> catalog.find(code).firstOrNull()?.let { Expiry.key(catalog.read(it.index).itm8) } }
        val same = current.open.filter { it.itm8 == number || (it.ean.isNotEmpty() && it.ean.trimStart('0') == code.trimStart('0')) }
        val best = same.firstOrNull { it.shelfId == shelf } ?: same.firstOrNull()
        if (best == null) {
            hub.feedback.error()
            app.snack = Snack("Tego artykułu nie ma w tym obchodzie.")
            return
        }
        hub.feedback.ok()
        leavePlace()
        shelf = best.shelfId
        item = best
    }

    private fun record(target: RoundItem, what: String, action: (Round) -> String) {
        val current = round ?: return
        var key = ""
        if (!app.save { key = action(current) }) return
        hub.feedback.ok()
        item = null
        counting = null
        if (inPlace && here(round).isEmpty()) leavePlace()
        app.undo("$what: ${target.name}") { app.save { if (!expiry.undo(key)) app.snack = Snack("Już poszło do retilo, popraw w przeglądarce.") } }
    }

    private fun here(current: Round?) = current?.open.orEmpty().filter { if (shelf != null) it.shelfId == shelf else expiry.shelf(it.shelfId)?.rackId == rack }

    private fun finish(current: Round) {
        if (!app.save { expiry.finish(current) }) return
        hub.feedback.ok()
        app.back()
        hub.sync.wake()
        app.undo("Obchód zakończony") { app.save { expiry.resume(current) } }
    }

    @Composable
    override fun Content() {
        hub.revision
        val current = round
        OnScan(handler = ::scan)
        OnKeys { false }
        val back = { if (inPlace) leavePlace() else app.back() }
        BackHandler(onBack = back)
        if (current == null) {
            Frame("Obchód", app::back) { Empty(Icons.Calendar, "Tego obchodu już nie ma", "Został zakończony albo anulowany w retilo.") }
            return
        }
        val placeName = when {
            shelf != null -> expiry.place(expiry.shelf(shelf))
            rack != null -> expiry.rack(rack)?.name.orEmpty()
            else -> current.name
        }
        Frame(
            placeName, back, if (inPlace) current.name else "Zostało ${current.open.size} z ${current.items.size}",
            bottom = if (inPlace) null else {
                { ActionButton("Zakończ obchód", { finish(current) }, Modifier.fillMaxWidth(), if (current.open.isEmpty()) ButtonKind.PRIMARY else ButtonKind.SECONDARY, Icons.Check) }
            },
        ) {
            if (inPlace) Items(here(current)) else Places(current)
        }
        choosing?.let { Shelves(current, it) }
        item?.let { Actions(it) }
    }

    @Composable
    private fun ColumnScope.Places(current: Round) {
        if (current.open.isEmpty()) return Empty(Icons.Check, "Wszystko sprawdzone", "Zakończ obchód, a wynik pójdzie do retilo.")
        val (sold, check) = current.open.partition { it.risk == "L" }
        Choice(listOf(false to "Sprawdzić ${check.size}", true to "Pewnie zeszło ${sold.size}"), soldTab, Modifier.padding(horizontal = 12.dp)) { soldTab = it }
        val places = (if (soldTab) sold else check).groupBy { it.shelfId }.toList()
        if (places.isEmpty()) return Empty(Icons.Check, "Tu już nic nie ma", if (soldTab) "" else "Zajrzyj jeszcze do „Pewnie zeszło”.")
        LazyColumn(Modifier.weight(1f), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(places, key = { it.first }) { (shelfId, items) ->
                val on = expiry.shelf(shelfId)
                Panel(Modifier.animateItem()) {
                    MenuRow(expiry.place(on), { shelf = shelfId }, Icons.Shelf, listOf(expiry.aisle(on), "do sprawdzenia: ${items.size}").filter(String::isNotEmpty).joinToString(" · "))
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.Items(items: List<RoundItem>) {
        LazyColumn(Modifier.weight(1f), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(items, key = { it.batchId + it.shelfId }) { entry ->
                Panel(Modifier.animateItem()) {
                    MenuRow(entry.name, { item = entry }, note = describe(entry), trailing = { RiskBadge(entry) })
                }
            }
        }
    }

    private fun describe(entry: RoundItem) = "${showDay(entry.expiry)} · ${showNumber(entry.quantity)} szt." + (if (entry.discounted) " · przeceniony" else "") +
        if (rack != null) " · półka ${expiry.shelf(entry.shelfId)?.position}" else ""

    @Composable
    private fun RiskBadge(entry: RoundItem) = when (entry.risk) {
        "H" -> Badge("Leży", Tone.DANGER)
        "M" -> Badge("Sprawdź", Tone.WARN)
        else -> Badge("Pewnie zeszło", Tone.PLAIN)
    }

    /** Regał z kilkoma półkami: numer liczony od dołu, 0 na klawiaturze to cały regał. */
    @Composable
    private fun Shelves(current: Round, at: MapRack) {
        val shelves = expiry.shelvesOf(at.id)
        val open = { target: MapShelf -> choosing = null; shelf = target.id }
        OnKeys { event ->
            event.digit()?.let { digit ->
                if (digit == 0) { choosing = null; rack = at.id } else shelves.firstOrNull { it.position == digit }?.let(open) ?: hub.feedback.error()
                true
            } ?: false
        }
        Sheet(at.name, { choosing = null }, "1 to najniższa.") {
            Panel {
                shelves.forEachIndexed { i, target ->
                    if (i > 0) Divider()
                    val count = current.open.count { it.shelfId == target.id }
                    MenuRow("${at.shelfWord} ${target.position}", { open(target) }, note = if (count == 0) "Nic do sprawdzenia" else "Do sprawdzenia: $count")
                }
            }
            ActionButton("Cały regał", { choosing = null; rack = at.id }, Modifier.fillMaxWidth(), ButtonKind.SECONDARY)
        }
    }

    @Composable
    private fun Actions(target: RoundItem) {
        val entry = counting
        if (entry != null) {
            val done = {
                val value = entry.value
                if (value == null) hub.feedback.error()
                else record(target, if (value.signum() == 0) "Brak na półce" else "Policzono ${showNumber(value)}") { expiry.adjust(it, target, value, hub.now()) }
            }
            OnKeys { entry.key(it) { done() } }
            Sheet(target.name, { counting = null }, "Policz sztuki z datą ${showDay(target.expiry)}. 0 znaczy, że ich nie ma.") {
                NumberField(entry, "szt.")
                NumberPad(entry, "Zapisz", done, entry.value != null)
            }
            return
        }
        val act = { action: RoundAction, what: String -> record(target, what) { expiry.act(it, target, action, hub.now()) } }
        Sheet(target.name, { item = null }, target.brand) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(showDay(target.expiry), style = Type.number, color = palette.text)
                RiskBadge(target)
            }
            Text(
                "Według retilo: ${showNumber(target.quantity)} szt." + (if (target.discounted) ", przeceniony" else "") + if (target.sold.isEmpty()) "" else "\nSprzedano: ${target.sold}",
                style = Type.body, color = palette.mutedText,
            )
            ActionButton("Brak na półce", { act(RoundAction.DEPLETED, "Brak na półce") }, Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Przecenione", { act(RoundAction.DISCOUNTED, "Przecenione") }, Modifier.weight(1f), ButtonKind.SECONDARY)
                ActionButton("Strata", { act(RoundAction.WRITTEN_OFF, "Strata") }, Modifier.weight(1f), ButtonKind.SECONDARY)
            }
            ActionButton("Wpisz ilość", { counting = NumberEntry(places = 3) }, Modifier.fillMaxWidth(), ButtonKind.SECONDARY)
        }
    }
}

/** Układanie półek: skan półki, potem artykuły, które na niej stoją. */
class ShelvesScreen(private val app: AppState) : Screen {
    private val hub = app.hub
    private val expiry = hub.expiry
    private var shelf by mutableStateOf<MapShelf?>(null)
    private var choosing by mutableStateOf<MapRack?>(null)
    private var note by mutableStateOf<NoticeData?>(null)
    private val lookup = Lookup(app) { article, _ -> add(article) }

    fun openPlace(code: String) {
        note = null
        lookup.notice = null
        val found = expiry.shelfByCode(code)
        val rack = if (found == null) expiry.rackByCode(code) else null
        when {
            found != null -> shelf = found
            rack == null -> {
                hub.feedback.error()
                note = NoticeData(Tone.DANGER, "Nie znam kodu $code", "Połącz kolektor z Wi-Fi, żeby pobrać mapę sklepu.")
                return
            }
            else -> expiry.shelvesOf(rack.id).let { if (it.size == 1) shelf = it[0] else choosing = rack }
        }
        hub.feedback.ok()
    }

    private fun scan(code: String) {
        val place = Expiry.placeCode(code)
        when {
            place != null -> openPlace(place)
            shelf == null -> {
                hub.feedback.error()
                note = NoticeData(Tone.WARN, "Najpierw kod z półki", "Zeskanuj naklejkę na półce albo regale.")
            }
            else -> lookup.scan(code)
        }
    }

    private fun add(article: Article) {
        val on = shelf ?: return
        val number = Expiry.key(article.itm8)
        if (expiry.productsOn(on.id).any { it.itm8 == number }) {
            hub.feedback.ok()
            note = NoticeData(Tone.INFO, "Już stoi na tej półce", article.name)
            return
        }
        var id = ""
        if (!app.save { id = expiry.putOnShelf(on, ShelfProduct(number, article.ean, article.name), hub.now()) }) return
        hub.feedback.ok()
        note = null
        undoable(id, "Dodano: ${article.name}")
    }

    private fun undoable(id: String, text: String) = app.undo(text) { app.save { if (!expiry.undo(id)) app.snack = Snack("Już poszło do retilo.") } }

    @Composable
    override fun Content() {
        hub.revision
        OnScan(handler = ::scan)
        OnKeys { false }
        val on = shelf
        val products = on?.let { expiry.productsOn(it.id) }.orEmpty()
        val back = { if (shelf != null) shelf = null else app.back() }
        BackHandler(onBack = back)
        Frame(
            if (on == null) "Układanie półek" else expiry.place(on), back, if (on == null) "" else counted(products.size, "artykuł", "artykuły", "artykułów"),
            actions = {
                if (on != null && products.isNotEmpty()) IconAction(Icons.Trash, "Zdejmij wszystko") {
                    var id = ""
                    if (app.save { id = expiry.clearShelf(on, hub.now()) }) undoable(id, "Półka jest pusta")
                }
            },
            bottom = if (on == null) null else {
                { ActionButton("Szukaj", { app.open(FindScreen(app, "Co stoi na półce?") { article, _ -> add(article) }) }, Modifier.fillMaxWidth(), ButtonKind.SECONDARY, Icons.Search) }
            },
        ) {
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                note?.let { Notice(it) }
                lookup.notice?.let { Notice(it) }
            }
            when {
                on == null -> Empty(Icons.Shelf, "Zeskanuj kod z półki", "Potem skanuj po kolei artykuły, które na niej stoją.")
                products.isEmpty() -> Empty(Icons.Scan, "Skanuj artykuły", "Po kolei, od lewej do prawej.")
                else -> LazyColumn(Modifier.weight(1f), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(products.asReversed(), key = { it.itm8 }) { product ->
                        Panel(Modifier.animateItem()) {
                            Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(product.name.ifEmpty { product.itm8 }, Modifier.weight(1f).padding(vertical = 10.dp), style = Type.strong, color = palette.text)
                                IconAction(Icons.Close, "Zdejmij z półki") {
                                    var id = ""
                                    if (app.save { id = expiry.takeOffShelf(on, product, hub.now()) }) undoable(id, "Zdjęto: ${product.name}")
                                }
                            }
                        }
                    }
                }
            }
        }
        ChoiceSheet(app, lookup)
        choosing?.let { rack ->
            val shelves = remember(rack) { expiry.shelvesOf(rack.id) }
            OnKeys { event -> event.digit()?.let { digit -> shelves.firstOrNull { it.position == digit }?.let { shelf = it; choosing = null } ?: hub.feedback.error(); true } ?: false }
            Sheet(rack.name, { choosing = null }, "1 to najniższa. Możesz też zeskanować kod półki.") {
                Panel {
                    shelves.forEachIndexed { i, target ->
                        if (i > 0) Divider()
                        MenuRow("${rack.shelfWord} ${target.position}", { shelf = target; choosing = null }, note = counted(expiry.productsOn(target.id).size, "artykuł", "artykuły", "artykułów"))
                    }
                }
            }
        }
    }
}
