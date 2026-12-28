package app.retilo.collector.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.retilo.collector.core.Article
import app.retilo.collector.core.Catalog
import app.retilo.collector.core.ListOutputs
import app.retilo.collector.core.Match
import app.retilo.collector.core.ProtocolLine
import app.retilo.collector.core.ProtocolLists
import app.retilo.collector.core.ProtocolStore
import app.retilo.collector.core.isDigits
import app.retilo.collector.core.isPositive
import app.retilo.collector.core.showMoney
import app.retilo.collector.core.showNumber
import app.retilo.collector.core.showQuantity
import app.retilo.collector.core.showRatio
import app.retilo.collector.device.Hub
import java.math.BigDecimal

private fun positions(count: Int) = counted(count, "pozycja", "pozycje", "pozycji")

private fun state(list: ProtocolStore, hub: Hub): Pair<String, Tone>? = when {
    list.waiting.isNotEmpty() -> (if (hub.sync.online) "Wysyłam…" else "Czeka na Wi-Fi") to Tone.INFO
    list.unsent -> (if (list.nothingSent) "Do wysłania" else "Zmiany do wysłania") to Tone.WARN
    list.lastResult?.problem == true -> "Sprawdź wynik" to Tone.DANGER
    list.sentAt != null && list.locked -> "Inwentaryzacja wysłana" to Tone.OK
    list.sentAt != null -> "Wysłana ${showWhen(list.sentAt!!, hub)}" to Tone.OK
    else -> null
}

/** „Inwentaryzacja 48”: nagłówek i nazwa w trybie liczenia. */
fun inventoryTitle(hub: Hub) = ("Inwentaryzacja " + hub.settings.inventory.substringBefore(' ')).trimEnd()

/**
 * Wszystkie listy kolektora: kilka działów zeskanowanych osobno wysyła się w biurze razem. [home]: ekran główny trybu
 * inwentaryzacji, z samymi listami do liczenia.
 */
class ListsScreen(private val app: AppState, private val home: Boolean = false) : Screen {
    private val hub = app.hub
    private var sending by mutableStateOf<List<ProtocolStore>?>(null)

    private fun create() = newList(app)?.let { app.open(ListScreen(app, it)) }

    /** W trybie inwentaryzacji skan od razu trafia na listę, gdy wiadomo na którą. */
    private fun scan(code: String) {
        val open = hub.lists.visible.filterNot { it.locked }
        if (!home || open.size > 1) {
            hub.feedback.error()
            app.snack = Snack("Najpierw otwórz listę, na którą ma trafić artykuł.")
            return
        }
        val list = open.firstOrNull() ?: newList(app) ?: return
        app.open(ListScreen(app, list).apply { scan(code) })
    }

    @Composable
    override fun Content() {
        hub.revision
        val lists = hub.lists.visible
        val unsent = lists.filter { it.unsent }
        OnScan(handler = ::scan)
        OnKeys { event -> event.digit()?.let { digit -> lists.firstOrNull { it.number == digit }?.let { app.open(ListScreen(app, it)); true } } ?: false }
        Frame(
            if (home) inventoryTitle(hub) else "Listy", if (home) null else app::back,
            subtitle = if (home) hub.settings.inventory.substringAfter(' ', "") else "", tone = if (home) Tone.OK else null,
            actions = { if (home) IconAction(Icons.Settings, "Ustawienia") { app.open(SettingsScreen(app)) } },
            bottom = {
                if (unsent.isNotEmpty()) {
                    ActionButton(
                        if (unsent.size == 1) "Wyślij" else "Wyślij wszystkie (${unsent.size})", { sending = unsent }, Modifier.fillMaxWidth(), icon = Icons.Send,
                    )
                }
                ActionButton("Nowa lista", { create() }, Modifier.fillMaxWidth(), if (unsent.isEmpty()) ButtonKind.PRIMARY else ButtonKind.SECONDARY, Icons.Plus)
            },
        ) {
            val removed = hub.lists.removed
            if (home) Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hub.catalog == null) Notice(missingCatalog(hub)) else DataStatus(hub)
            }
            if (lists.isEmpty() && removed.isEmpty()) {
                if (home) Empty(Icons.Scan, "Skanuj i licz", "Pierwszy skan sam założy listę. Osobna lista na każdy dział ułatwia wydruk.")
                else Empty(Icons.Lists, "Nie ma żadnej listy", "Załóż listę i skanuj na nią artykuły.")
                return@Frame
            }
            LazyColumn(Modifier.weight(1f), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(lists, key = { it.key }) { list ->
                    Column(
                        Modifier.animateItem().fillMaxWidth().clip(Rounded).background(palette.card).border(1.dp, palette.border, Rounded)
                            .clickable(role = Role.Button) { app.open(ListScreen(app, list)) }.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${list.number}", style = Type.strong, color = palette.mutedText)
                            Text(list.title, Modifier.weight(1f), style = Type.strong, color = palette.text)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(positions(list.count), Modifier.weight(1f), style = Type.small, color = palette.mutedText)
                            state(list, hub)?.let { (text, tone) -> Badge(text, tone) }
                        }
                    }
                }
                if (removed.isNotEmpty()) {
                    item { Heading("Usunięte, do przywrócenia przez tydzień") }
                    item {
                        Panel {
                            removed.forEachIndexed { i, list ->
                                if (i > 0) Divider()
                                MenuRow(
                                    list.name.ifEmpty { "Lista ${list.number}" }, { if (app.save(list::restore)) app.open(ListScreen(app, list)) }, Icons.Undo,
                                    note = list.removed?.let { "Usunięta ${showWhen(it, hub)}" }.orEmpty(), trailing = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        sending?.let { SendSheet(app, it) { sending = null } }
    }
}

/** Nowa lista albo `null` z komunikatem, gdy jest ich już najwięcej. */
private fun newList(app: AppState): ProtocolStore? {
    val hub = app.hub
    if (!hub.lists.canCreate) {
        hub.feedback.error()
        app.snack = Snack("Może być najwyżej ${ProtocolLists.MAX} list. Usuń którąś wysłaną.")
        return null
    }
    var created: ProtocolStore? = null
    app.save { created = hub.lists.create(hub.now()) }
    return created
}

/** Skan w trakcie wpisywania albo poprawianie pozycji z listy. */
private class Counting(val line: ProtocolLine, val article: Article?, val scaleCode: String, val edited: ProtocolLine?) {
    val entry = NumberEntry(places = 3)
    val multipack = if (scaleCode.isEmpty() && edited == null) article?.multipack?.takeIf { it > 1 } else null

    /** Wielopak: liczymy sztuki czy całe wielopaki. */
    var pieces by mutableStateOf(line.numerator == 1 && line.denominator > 1)

    /** Kod 24 w tym sklepie ma na końcu wagę zamiast ceny. */
    var weightIn24 by mutableStateOf(false)

    fun ratio() = if (multipack == null) line.numerator to line.denominator else 1 to (if (pieces) multipack else 1)
}

class ListScreen(private val app: AppState, private val list: ProtocolStore) : Screen {
    private val hub = app.hub
    private var counting by mutableStateOf<Counting?>(null)
    private var renaming by mutableStateOf<String?>(null)
    private var sending by mutableStateOf(false)
    private var menu by mutableStateOf(false)
    private val lookup = Lookup(app, ::found)

    /** Zamknięta lista: skan czeka na zgodę na nową. */
    private var after by mutableStateOf<String?>(null)

    fun scan(code: String) {
        if (list.locked) {
            hub.feedback.error()
            after = code
            return
        }
        // Skan przy wpisanej ilości najpierw ją zapisuje: kto liczy szybko, nie dotyka „Dodaj”.
        val open = counting
        if (open != null && !commit(open)) {
            if (open.entry.text.isNotEmpty()) return
            app.snack = Snack("Pominięto bez ilości: ${open.line.name}")
            counting = null
        }
        lookup.scan(code)
    }

    private fun found(article: Article, match: Match) {
        val label = match.scaleCode.isNotEmpty()
        val region = article.subfamily.take(2).takeIf { it.length == 2 && isDigits(it) }.orEmpty()
        // Etykieta wagi ma w kodzie cenę albo wagę, więc na listę idzie EAN artykułu.
        val line = ProtocolLine(
            article.itm8, if (match.code.isNotEmpty() && !label) match.code else article.ean, article.ean, article.name, article.brand,
            numerator = match.numerator, denominator = match.denominator, region = region, cadencier = article.cadencier,
        )
        if (line.code.isEmpty() || line.ean.isEmpty()) {
            hub.feedback.error()
            lookup.notice = NoticeData(Tone.DANGER, "Artykuł bez EAN-u", "${article.name} nie trafi na listę.")
            return
        }
        val next = Counting(line, article, match.scaleCode, null)
        val weight = if (label) Catalog.scaleQuantity(match.scaleCode, article, false, hub.today()) else null
        if (hub.settings.onePerScan) {
            val known = list.known(line)
            if (known != null) {
                hub.feedback.ok()
                edit(known, article)
                return
            }
            val entered = if (label) weight else BigDecimal.ONE
            if (entered != null && entered.isPositive()) {
                if (app.save { list.add(line.copy(entered = entered), hub.now()) }) hub.feedback.ok()
                counting = null
                return
            }
        }
        hub.feedback.ok()
        weight?.let { next.entry.set(showNumber(it)) }
        counting = next
    }

    private fun edit(line: ProtocolLine, known: Article? = null) {
        if (list.locked) {
            hub.feedback.error()
            app.snack = Snack("Lista poszła już jako inwentaryzacja. Złą ilość popraw w Mercalys.")
            return
        }
        val article = known ?: runCatching { hub.catalog?.byNumber(line.itm8) }.getOrNull()
        counting = Counting(line, article, "", line).also { it.entry.set(showNumber(line.entered)) }
    }

    /** Zapisuje wpisaną ilość; false = pusta albo zła. */
    private fun commit(open: Counting): Boolean {
        val value = open.entry.value
        val allowed = value != null && value <= MAX && (value.isPositive() || ((open.edited != null || list.inventory) && value.signum() == 0))
        if (!allowed) {
            hub.feedback.error()
            return false
        }
        val edited = open.edited
        val done = app.save {
            if (edited != null) {
                list.change(edited, value!!)
            } else {
                val (numerator, denominator) = open.ratio()
                list.add(open.line.copy(entered = value!!, numerator = numerator, denominator = denominator), hub.now())
            }
        }
        if (done) {
            hub.feedback.ok()
            counting = null
        }
        return done
    }

    private fun remove(line: ProtocolLine) {
        val position = list.visible.indexOf(line)
        counting = null
        if (app.save { list.remove(line) }) app.undo("Usunięto: ${line.name}") { app.save { list.putBack(line, position) } }
    }

    private fun clear() {
        menu = false
        val empty = list.count == 0
        if (app.save { if (empty) list.discard(hub.now()) else list.reset(hub.now()) }) {
            app.back()
            if (!empty) app.undo("Usunięto listę") { app.save(list::restore) }
        }
    }

    private fun resend() {
        menu = false
        if (app.save { list.markAllUnsent() }) sending = true
    }

    @Composable
    override fun Content() {
        hub.revision
        OnScan(handler = ::scan)
        OnKeys { false }
        val lines = list.visible
        Frame(
            list.title, app::back, subtitle = if (list.name.isEmpty()) "Dotknij, żeby nazwać" else list.autoName,
            onTitle = { renaming = list.name }, tone = if (list.inventory) Tone.OK else null,
            actions = { IconAction(Icons.More, "Więcej") { menu = true } },
            bottom = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (list.locked) {
                        ActionButton("Licz dalej na nowej liście", { after = "" }, Modifier.weight(1f), icon = Icons.Plus)
                    } else {
                        ActionButton("Szukaj", { app.open(FindScreen(app, "Dodaj do listy", ::found)) }, Modifier.weight(1f), ButtonKind.SECONDARY, Icons.Search)
                        ActionButton(if (list.inventory) "Wgraj" else "Wyślij", { sending = true }, Modifier.weight(1f), icon = Icons.Send, enabled = list.unsent)
                    }
                }
            },
        ) {
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                lookup.notice?.let { Notice(it) }
                Result()
                if (!list.locked) Panel {
                    SwitchRow("Skan = 1 sztuka", hub.settings.onePerScan, "Bez pytania o ilość") { hub.settings.changeOnePerScan(it) }
                }
            }
            if (lines.isEmpty()) {
                Empty(Icons.Scan, "Skanuj artykuły", if (list.inventory) "Wpisz policzoną ilość, może być 0." else "Każdy trafi na tę listę z ilością, którą wpiszesz.")
            } else {
                LazyColumn(Modifier.weight(1f), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(lines, key = { "${it.itm8}|${it.numerator}|${it.denominator}|${it.code}" }) { line -> Line(line, Modifier.animateItem()) }
                }
            }
        }
        ChoiceSheet(app, lookup)
        counting?.let { Quantity(it) }
        if (sending) SendSheet(app, listOf(list)) { sending = false }
        if (menu) Menu()
        after?.let { Next(it) }
        renaming?.let { Rename(it) }
    }

    /** Wysłanej inwentaryzacji nie da się dopisać: dalsze liczenie idzie na nową listę. */
    @Composable
    private fun Next(code: String) {
        val go = {
            after = null
            newList(app)?.let { next ->
                app.close(this)
                app.open(ListScreen(app, next).apply { if (code.isNotEmpty()) scan(code) })
            }
        }
        OnScan { hub.feedback.error() }
        OnKeys { if (it.isEnter) { go(); true } else false }
        Sheet("Założyć nową listę?", { after = null }) {
            Text(
                "Ta poszła już jako inwentaryzacja. Mercalys wczytuje ją raz, a dopisany towar policzyłby się podwójnie.",
                style = Type.body, color = palette.text,
            )
            ActionButton("Nowa lista", { go() }, Modifier.fillMaxWidth(), icon = Icons.Plus)
        }
    }

    /** Co serwer zrobił z ostatnią wysyłką; bez okna, które trzeba zamykać. */
    @Composable
    private fun Result() {
        val result = list.lastResult
        when {
            list.waiting.isNotEmpty() -> Notice(
                if (hub.sync.online && hub.sync.problem.isEmpty()) NoticeData(Tone.INFO, "Wysyłam listę…")
                else NoticeData(Tone.INFO, "Lista czeka na Wi-Fi", "Pójdzie sama, gdy kolektor złapie sieć w biurze."),
            )
            result != null && !list.unsent -> Notice(
                NoticeData(if (result.problem) Tone.DANGER else Tone.OK, if (result.problem) "Lista wysłana, ale sprawdź" else "Lista wysłana", result.note),
                action = "Usuń z kolektora", onAction = ::clear,
            )
        }
    }

    @Composable
    private fun Line(line: ProtocolLine, modifier: Modifier) {
        Row(
            modifier.fillMaxWidth().clip(Rounded).background(palette.card).border(1.dp, palette.border, Rounded).clickable(onClickLabel = "Popraw ilość") { edit(line) }
                .heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(line.name, style = Type.strong, color = palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    line.code + (if (line.cadencier) " · cadencier" else "") + (if (line.unsent || list.waiting.isNotEmpty()) "" else " · wysłane"),
                    style = Type.small, color = palette.mutedText,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(showNumber(line.entered), style = Type.quantity, color = palette.text)
                if (line.converted) {
                    Text("× ${showRatio(line.numerator, line.denominator)} = ${showNumber(line.quantity)}", style = Type.small, color = palette.mutedText)
                }
            }
        }
    }

    @Composable
    private fun Quantity(open: Counting) {
        val article = open.article
        OnKeys { open.entry.key(it) { commit(open) } }
        Sheet(open.line.name, { counting = null }, open.line.brand) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (article != null) About(article)
                open.multipack?.let { size ->
                    Choice(listOf(true to "Sztuki", false to "$size-paki"), open.pieces) { open.pieces = it }
                }
                if (open.scaleCode.length > 1 && open.scaleCode[1] == '4' && article != null) {
                    Choice(listOf(false to "24: cena", true to "24: waga"), open.weightIn24) { weight ->
                        open.weightIn24 = weight
                        open.entry.set(Catalog.scaleQuantity(open.scaleCode, article, weight, hub.today())?.let(::showNumber).orEmpty())
                    }
                }
                NumberField(open.entry, unit = if (open.multipack != null && !open.pieces) "${open.multipack}-pak" else article?.let(::saleUnit).orEmpty(), hint = "Ile?")
                Total(open)
            }
            if (open.edited != null) {
                ActionButton("Usuń z listy", { remove(open.edited) }, Modifier.fillMaxWidth(), ButtonKind.DANGER, Icons.Trash)
            }
            NumberPad(open.entry, if (open.edited == null) "Dodaj" else "Zapisz", { commit(open) }, open.entry.value != null)
        }
    }

    @Composable
    private fun About(article: Article) {
        val today = hub.today()
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (article.cadencier) {
                Badge("Cadencier" + if (article.cadencierPurchase.isEmpty()) "" else ", zakup ${showMoney(article.cadencierPurchase)}", Tone.PROMO)
            }
            Text(
                "Stan ${showQuantity(article.stock)}" + (if (article.rotation.isEmpty()) "" else ", rotacja ${showQuantity(article.rotation)} na tydzień") +
                    ", cena ${showMoney(article.priceOn(today))}",
                style = Type.small, color = palette.mutedText,
            )
            if (article.supplier.isNotEmpty()) Text(article.supplier, style = Type.small, color = palette.mutedText, maxLines = 1)
        }
    }

    /** Ile już jest na liście i ile będzie po dodaniu. */
    @Composable
    private fun Total(open: Counting) {
        val (numerator, denominator) = open.ratio()
        val typed = open.entry.value ?: BigDecimal.ZERO
        val before = if (open.edited != null) BigDecimal.ZERO else list.enteredOf(open.line.copy(numerator = numerator, denominator = denominator))
        val parts = buildList {
            if (before.signum() != 0) add("Na liście jest ${showNumber(before)}, razem będzie ${showNumber(before + typed)}")
            if (numerator != denominator && typed.isPositive()) {
                add("w Mercalys ${showNumber(ProtocolLine.convert(before + typed, numerator, denominator))}")
            }
        }
        if (typed > MAX) Text("Najwyżej ${showNumber(MAX)}.", style = Type.smallStrong, color = palette.danger)
        else if (parts.isNotEmpty()) Text(parts.joinToString(", ").replaceFirstChar(Char::uppercase), style = Type.smallStrong, color = palette.text)
    }

    @Composable
    private fun Rename(value: String) {
        val save = {
            app.save { list.rename(value) }
            renaming = null
        }
        Sheet("Nazwa listy", { renaming = null }, "Pusta nazwa: rejony i liczba sztuk.") {
            TextInput(value, { renaming = it.take(ProtocolStore.MAX_NAME) }, hint = list.autoName, autoFocus = true, onDone = save)
            ActionButton("Zapisz", save, Modifier.fillMaxWidth())
        }
    }

    @Composable
    private fun Menu() {
        Sheet("Lista ${list.number}", { menu = false }, positions(list.count)) {
            Panel {
                MenuRow("Zmień nazwę", { menu = false; renaming = list.name }, Icons.Edit, trailing = {})
                if (list.count > 0 && list.waiting.isEmpty() && !list.nothingSent && !list.locked) {
                    Divider()
                    MenuRow("Wyślij całą jeszcze raz", ::resend, Icons.Send, "W retilo będzie jako nowa lista", trailing = {})
                }
                Divider()
                MenuRow(
                    "Usuń listę", ::clear, Icons.Trash,
                    if (list.unsent) "Nie poszła jeszcze do retilo. Da się ją przywrócić." else "Da się ją przywrócić przez tydzień", trailing = {},
                )
            }
        }
    }

    private companion object {
        val MAX = BigDecimal(99_999)
    }
}

/** Co zrobić z list: samo wysłanie albo od razu protokół, zamówienie czy inwentaryzacja na komputerze sklepu. */
@Composable
fun SendSheet(app: AppState, lists: List<ProtocolStore>, onClose: () -> Unit) {
    // Lista do liczenia może pójść tylko jako inwentaryzacja, więc zostaje samo pytanie o wydruk.
    val onlyCounting = lists.all { it.inventory }
    val step = remember { mutableStateOf(if (onlyCounting) ListOutputs.INVENTORY else "") }
    val hub = app.hub
    val many = lists.size > 1
    fun send(output: String, print: String) {
        val done = app.save { for (list in lists) list.prepareSend(output, print, hub.now()) }
        if (done) {
            hub.feedback.ok()
            hub.sync.request()
        }
        onClose()
    }
    val changes = lists.any { !it.nothingSent }
    when (val at = step.value) {
        "" -> OptionSheet(
            if (many) "Wyślij ${counted(lists.size, "listę", "listy", "list")}" else "Wyślij listę",
            listOf(
                "Tylko wyślij" to "Resztę zrobisz w retilo", "Protokół" to "Likwidacje, potrzeby sklepu, MM…",
                "Zamówienie" to "Ilość z listy to kartony, od 1 do 99", "Inwentaryzacja" to "Ilość z listy to policzony stan",
            ),
            onClose,
            listOfNotNull(
                if (changes) "Pójdą same zmiany od ostatniej wysyłki." else null, if (many) "Każda lista osobno." else null,
            ).joinToString(" "),
        ) { option ->
            when (option) {
                0 -> send("", "")
                1 -> step.value = "protocol"
                2 -> send(ListOutputs.ORDER, "")
                else -> step.value = ListOutputs.INVENTORY
            }
        }
        ListOutputs.INVENTORY -> OptionSheet(
            if (many) "Wgrać ${counted(lists.size, "listę", "listy", "list")}?" else "Wgrać inwentaryzację?",
            listOf(
                "Drukuj 1 kopię" to "", "Drukuj 2 kopie" to "", "Bez wydruku" to "Wczyta ją do Mercalys",
                "Tylko plik" to "Bez wczytywania do Mercalys",
            ),
            { if (onlyCounting) onClose() else step.value = "" },
            "Potem nic już do ${if (many) "nich" else "niej"} nie dopiszesz. " + if (hub.settings.inventory.isEmpty()) "W retilo nie ma numeru inwentury: bez niego poczeka tam na wgranie."
            else "Inwentura ${hub.settings.inventory}.",
        ) { send(ListOutputs.INVENTORY, listOf("1", "2", "0", "")[it]) }
        "protocol" -> OptionSheet("Jaki protokół?", ListOutputs.PROTOCOLS.map { it to "" }, { step.value = "" }) { step.value = "${it + 1}" }
        else -> OptionSheet(
            ListOutputs.PROTOCOLS[at.toInt() - 1],
            listOf(
                "Drukuj 1 kopię" to "", "Drukuj 2 kopie" to "", "Bez wydruku" to "Wprowadzi go w Mercalys",
                "Tylko plik" to "Bez wprowadzania w Mercalys",
            ),
            { step.value = "protocol" }, "Komputer sklepu wprowadzi protokół w Mercalys i go zakończy.",
        ) { send(at, listOf("1", "2", "0", "")[it]) }
    }
}
