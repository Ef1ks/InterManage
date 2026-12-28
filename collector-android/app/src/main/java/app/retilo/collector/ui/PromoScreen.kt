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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.retilo.collector.core.Article
import app.retilo.collector.core.PromoLine
import app.retilo.collector.core.isPositive
import app.retilo.collector.core.plainMoney
import app.retilo.collector.core.rounded
import app.retilo.collector.core.showMoney
import app.retilo.collector.core.showNamedDay
import app.retilo.collector.core.showShortDay
import java.math.BigDecimal
import java.time.LocalDate

/** „Promocje”: skan, cena (albo przecena 30/50/70%) i koniec; wysyłka może od razu ustawić je w Mercalys. */
class PromoScreen(private val app: AppState) : Screen {
    private enum class Day { START, DEFAULT_END, LINE_END }

    /** Artykuł, któremu właśnie ustawiamy cenę. */
    private class Pricing(val line: PromoLine, val article: Article?, val editing: Boolean) {
        val entry = NumberEntry(places = 2)
        var discount by mutableIntStateOf(line.discount)
        var end by mutableStateOf(line.dateTo)

        /** Zapisać od razu po wybraniu końca promocji. */
        var saveAfterEnd = false
    }

    private val hub = app.hub
    private val promos = hub.promos
    private var pricing by mutableStateOf<Pricing?>(null)
    private var day by mutableStateOf<Day?>(null)
    private var sending by mutableStateOf(false)
    private var menu by mutableStateOf(false)
    private val lookup = Lookup(app) { article, _ ->
        hub.feedback.ok()
        open(article)
    }

    private fun scan(code: String) {
        val current = pricing
        if (current != null) {
            // Gotowa cena zapisuje się przy następnym skanie; niedokończona przepada, ale z sygnałem.
            val ready = current.entry.value?.isPositive() == true && endOf(current) != null
            if (ready) {
                if (!commit(current)) return
            } else {
                hub.feedback.error()
                app.snack = Snack("Pominięto bez ceny: ${current.line.name}")
            }
            pricing = null
            day = null
        }
        lookup.scan(code)
    }

    private fun open(article: Article) {
        if (article.ean.isEmpty()) {
            hub.feedback.error()
            lookup.notice = NoticeData(Tone.DANGER, "Artykuł bez EAN-u", "${article.name} nie trafi do promocji.")
            return
        }
        val known = promos.find(article.itm8)
        if (known != null) edit(known, article)
        else pricing = Pricing(
            PromoLine(article.itm8, article.ean, article.name, article.brand, article.regularOn(hub.today()), dateTo = promos.defaultEnd), article, false,
        )
    }

    private fun edit(line: PromoLine, article: Article? = null) {
        pricing = Pricing(line, article, true).also { it.entry.set(plainMoney(line.price).replace('.', ',')) }
    }

    /** Koniec, jeśli nie wypada przed początkiem promocji. */
    private fun endOf(current: Pricing): LocalDate? = current.end?.takeIf { it >= promos.startOn(hub.today()) }

    private fun commit(current: Pricing): Boolean {
        val price = current.entry.value?.rounded(2)
        if (price == null || !price.isPositive()) {
            hub.feedback.error()
            return false
        }
        val end = endOf(current)
        if (end == null) {
            // Pierwszy artykuł: koniec wybiera się raz, następne go dostają.
            current.saveAfterEnd = true
            day = Day.LINE_END
            return false
        }
        val regular = current.line.regularPrice
        val discount = current.discount.takeIf { it > 0 && regular != null && PromoLine.discounted(regular, it).compareTo(price) == 0 } ?: 0
        val done = app.save { promos.put(current.line.copy(price = price, discount = discount, dateTo = end), hub.now()) }
        if (done) {
            hub.feedback.ok()
            pricing = null
        }
        return done
    }

    private fun remove(line: PromoLine) {
        val position = promos.visible.indexOfFirst { it.itm8 == line.itm8 }
        val kept = promos.find(line.itm8) ?: return
        pricing = null
        if (app.save { promos.remove(line.itm8) }) app.undo("Usunięto: ${line.name}") { app.save { promos.putBack(kept, position) } }
    }

    private fun clear() {
        menu = false
        if (app.save { promos.reset(hub.now()) }) app.undo("Usunięto promocje") { app.save(promos::restore) }
    }

    private fun send(macro: Boolean) {
        sending = false
        if (app.save { promos.prepareSend(macro, hub.now()) }) {
            hub.feedback.ok()
            hub.sync.request()
        }
    }

    @Composable
    override fun Content() {
        hub.revision
        OnScan(handler = ::scan)
        OnKeys { false }
        val lines = promos.visible
        val today = hub.today()
        val start = promos.startOn(today)
        Frame(
            "Promocje", app::back, if (lines.isEmpty()) "" else counted(lines.size, "artykuł", "artykuły", "artykułów"),
            actions = { if (lines.isNotEmpty()) IconAction(Icons.More, "Więcej") { menu = true } },
            bottom = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Szukaj", { app.open(FindScreen(app, "Dodaj promocję") { article, _ -> open(article) }) }, Modifier.weight(1f), ButtonKind.SECONDARY, Icons.Search)
                    ActionButton("Wyślij", { sending = true }, Modifier.weight(1f), icon = Icons.Send, enabled = promos.unsent)
                }
            },
        ) {
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                lookup.notice?.let { Notice(it) }
                val result = promos.lastResult
                if (promos.waiting.isNotEmpty()) {
                    Notice(
                        if (hub.sync.online && hub.sync.problem.isEmpty()) NoticeData(Tone.INFO, "Wysyłam promocje…")
                        else NoticeData(Tone.INFO, "Promocje czekają na Wi-Fi", "Pójdą same, gdy kolektor złapie sieć w biurze."),
                    )
                } else if (result != null && !promos.unsent) {
                    Notice(
                        NoticeData(if (result.problem) Tone.DANGER else Tone.OK, if (result.problem) "Promocje wysłane, ale sprawdź" else "Promocje wysłane", result.note),
                        action = "Usuń z kolektora", onAction = ::clear,
                    )
                }
                Panel {
                    Setting("Początek", if (start == today) "Dziś" else showNamedDay(start)) { day = Day.START }
                    Divider()
                    Setting("Koniec", promos.defaultEnd?.let(::showNamedDay) ?: "Wybierz") { day = Day.DEFAULT_END }
                }
            }
            if (lines.isEmpty()) {
                Empty(Icons.Promo, "Skanuj artykuły", "Do każdego wpiszesz cenę promocyjną albo wybierzesz przecenę.")
                return@Frame
            }
            LazyColumn(Modifier.weight(1f), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(lines, key = { it.itm8 }) { line ->
                    Row(
                        Modifier.animateItem().fillMaxWidth().clip(Rounded).background(palette.card).border(1.dp, palette.border, Rounded).clickable(onClickLabel = "Popraw") { edit(line) }
                            .heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(line.name, style = Type.strong, color = palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "do ${showShortDay(line.dateTo)}" + (line.regularPrice?.let { " · zwykła ${showMoney(it)}" } ?: "") + if (line.unsent || promos.waiting.isNotEmpty()) "" else " · wysłane",
                                style = Type.small, color = palette.mutedText,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(showMoney(line.price), style = Type.title, color = palette.text)
                            PromoLine.percentOff(line.price, line.regularPrice)?.let { Text("−$it%", style = Type.smallStrong, color = palette.mutedText) }
                        }
                    }
                }
            }
        }
        ChoiceSheet(app, lookup)
        pricing?.let { Price(it) }
        if (sending) OptionSheet(
            "Wyślij promocje",
            listOf("Wyślij i ustaw w Mercalys" to "Komputer sklepu ustawi je i zrobi cenówki", "Tylko wyślij" to "Wstawisz je w retilo"),
            { sending = false }, counted(promos.count, "artykuł", "artykuły", "artykułów") + ", od " + if (start == today) "dziś" else showNamedDay(start),
        ) { send(macro = it == 0) }
        day?.let { Days(it, start, today) }
        if (menu) Sheet("Promocje", { menu = false }) {
            Panel {
                if (promos.waiting.isEmpty() && !promos.unsent) {
                    MenuRow("Wyślij wszystkie jeszcze raz", { menu = false; if (app.save { promos.markAllUnsent() }) sending = true }, Icons.Send, trailing = {})
                    Divider()
                }
                MenuRow("Usuń wszystkie", ::clear, Icons.Trash, if (promos.unsent) "Nie poszły jeszcze do retilo. Da się je przywrócić." else "Da się je przywrócić", trailing = {})
            }
        }
    }

    @Composable
    private fun Setting(label: String, value: String, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), style = Type.body, color = palette.mutedText)
            Text(value, style = Type.strong, color = palette.text)
        }
    }

    @Composable
    private fun Price(current: Pricing) {
        val line = current.line
        val regular = line.regularPrice
        val article = current.article
        val today = hub.today()
        OnKeys { current.entry.key(it) { commit(current) } }
        Sheet(line.name, { pricing = null }) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    (regular?.let { "Zwykła ${showMoney(it)}" } ?: "Brak ceny zwykłej") +
                        if (article != null && article.promotionOn(today)) ", teraz ${showMoney(article.promoPrice)} do ${showShortDay(article.promoTo)}" else "",
                    style = Type.body, color = palette.text,
                )
                val price = current.entry.value
                val chosen = current.discount.takeIf { it > 0 && regular != null && price?.compareTo(PromoLine.discounted(regular, it)) == 0 }
                Choice(PromoLine.DISCOUNTS.map { it to "−$it%" }, chosen, enabled = regular != null) { percent ->
                    current.discount = percent
                    current.entry.set(plainMoney(PromoLine.discounted(regular!!, percent)).replace('.', ','))
                }
                NumberField(current.entry, unit = "zł", hint = "Cena")
                when {
                    price == null || !price.isPositive() || regular == null -> Unit
                    price >= regular -> Badge("Nie niżej niż zwykła ${showMoney(regular)}", Tone.WARN)
                    else -> Text("−${PromoLine.percentOff(price, regular)}% od ceny zwykłej", style = Type.smallStrong, color = palette.text)
                }
                Panel { Setting("Koniec promocji", endOf(current)?.let(::showNamedDay) ?: "Wybierz") { current.saveAfterEnd = false; day = Day.LINE_END } }
            }
            if (current.editing) ActionButton("Usuń z promocji", { remove(line) }, Modifier.fillMaxWidth(), ButtonKind.DANGER, Icons.Trash)
            NumberPad(current.entry, if (current.editing) "Zapisz" else "Dodaj", { commit(current) }, (current.entry.value ?: BigDecimal.ZERO).isPositive())
        }
    }

    @Composable
    private fun Days(which: Day, start: LocalDate, today: LocalDate) {
        if (which == Day.START) {
            DaySheet(
                "Początek promocji", start, today, listOf("Dziś" to today, "Jutro" to today.plusDays(1), "Za tydzień" to today.plusDays(7)), { day = null },
            ) {
                day = null
                app.save { promos.chooseStart(it, today) }
            }
            return
        }
        val current = pricing
        val shortcuts = listOf("Tydzień" to start.plusDays(6), "2 tygodnie" to start.plusDays(13), "Koniec mies." to PromoLine.monthEnd(start))
        DaySheet(
            "Koniec promocji", if (which == Day.LINE_END) current?.end else promos.defaultEnd, start, shortcuts, { day = null },
            if (promos.defaultEnd == null) "Następne artykuły dostaną ten sam koniec." else "",
        ) { picked ->
            day = null
            if (which == Day.DEFAULT_END) {
                app.save { promos.chooseEnd(picked) }
            } else if (current != null) {
                current.end = picked
                if (current.saveAfterEnd) commit(current)
            }
        }
    }
}
