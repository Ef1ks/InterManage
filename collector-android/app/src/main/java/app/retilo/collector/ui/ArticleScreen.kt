package app.retilo.collector.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.retilo.collector.core.Article
import app.retilo.collector.core.Catalog
import app.retilo.collector.core.Journal
import app.retilo.collector.core.Match
import app.retilo.collector.core.PriceLabel
import app.retilo.collector.core.decimalOrNull
import app.retilo.collector.core.isPositive
import app.retilo.collector.core.showDay
import app.retilo.collector.core.showMoney
import app.retilo.collector.core.showQuantity
import app.retilo.collector.core.showShortDay
import app.retilo.collector.core.dayName
import app.retilo.collector.device.PrintState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Szukanie po kodzie, numerze i nazwie, wyniki w trakcie pisania. */
class Search(private val app: AppState, val lookup: Lookup) {
    var text by mutableStateOf("")
    var found by mutableStateOf(emptyList<Match>())
        private set
    var searching by mutableStateOf(false)
        private set

    fun clear() {
        text = ""
        found = emptyList()
    }

    /** Enter: jeden wynik otwiera od razu. */
    fun submit() {
        val catalog = app.hub.catalog ?: return lookup.scan(text)
        if (text.isBlank()) return
        val all = catalog.find(text)
        found = all
        if (all.size == 1) lookup.open(all[0])
        else if (all.isEmpty()) app.hub.feedback.notFound()
    }

    @Composable
    fun Field(autoFocus: Boolean = false, onType: () -> Unit = {}) {
        val focus = LocalFocusManager.current
        LaunchedEffect(text, app.hub.catalog) {
            val query = text.trim()
            val catalog = app.hub.catalog
            if (query.length < 2 || catalog == null) {
                found = emptyList()
                return@LaunchedEffect
            }
            delay(120)
            searching = true
            try {
                found = withContext(Dispatchers.Default) { catalog.find(query) }
            } catch (error: java.io.IOException) {
                Journal.write("Szukanie", error)
            } finally {
                searching = false
            }
        }
        TextInput(
            text, { text = it; onType() }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), hint = "Kod albo nazwa", icon = Icons.Search,
            action = ImeAction.Search, autoFocus = autoFocus, onDone = { focus.clearFocus(); submit() },
            trailing = {
                if (text.isNotEmpty()) IconAction(Icons.Close, "Wyczyść") { clear(); onType() }
                else IconAction(Icons.Scan, "Skanuj") { focus.clearFocus(); app.startScan() }
            },
        )
    }

    @Composable
    fun ColumnScope.Results(matches: List<Match> = found) {
        val catalog = app.hub.catalog ?: return
        val today = app.hub.today()
        val focus = LocalFocusManager.current
        LazyColumn(Modifier.weight(1f), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(matches) { _, match ->
                val article = remember(match, catalog) { runCatching { catalog.read(match.index) }.getOrNull() } ?: return@itemsIndexed
                ArticleRow(article, showMoney(article.priceOn(today)), if (article.promotionOn(today)) Tone.PROMO else null) {
                    focus.clearFocus()
                    lookup.open(match)
                }
            }
            if (matches.size >= Catalog.RESULT_LIMIT) item {
                Text("Pokazuję pierwsze ${Catalog.RESULT_LIMIT}. Dopisz więcej, żeby zawęzić.", Modifier.padding(8.dp), style = Type.small, color = palette.mutedText)
            }
        }
    }
}

@Composable
fun ArticleRow(article: Article, value: String, tone: Tone? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Rounded).background(palette.card).clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(article.name, style = Type.strong, color = palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(article.brand, article.ean).filter(String::isNotEmpty).joinToString(" · ") + if (article.active) "" else " · nieaktywny",
                style = Type.small, color = palette.mutedText, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (tone == null) Text(value, style = Type.strong, color = palette.text) else Badge(value, tone)
    }
}

/** Jeden kod na kilku artykułach. */
@Composable
fun ChoiceSheet(app: AppState, lookup: Lookup) {
    if (lookup.choices.isEmpty()) return
    val search = remember { Search(app, lookup) }
    Sheet("Który artykuł?", { lookup.choices = emptyList() }, "Ten kod jest na kilku artykułach.") {
        with(search) { Column(Modifier.weight(1f, fill = false)) { Results(lookup.choices) } }
    }
}

/** Szukanie na osobnym ekranie, dla list, promocji, druku i dat. */
class FindScreen(private val app: AppState, private val title: String, onFound: (Article, Match) -> Unit) : Screen {
    private val lookup = Lookup(app) { article, match ->
        app.close(this)
        onFound(article, match)
    }
    private val search = Search(app, lookup)

    @Composable
    override fun Content() {
        OnScan(handler = lookup::scan)
        OnKeys { false }
        Frame(title, app::back) {
            search.Field(autoFocus = true) { lookup.notice = null }
            Found(app, search)
        }
        ChoiceSheet(app, lookup)
    }
}

@Composable
private fun ColumnScope.Found(app: AppState, search: Search) {
    val notice = search.lookup.notice
    when {
        notice != null -> Notice(notice, Modifier.padding(12.dp))
        app.hub.catalog == null -> Notice(missingCatalog(app.hub), Modifier.padding(12.dp))
        search.found.isNotEmpty() -> with(search) { Results() }
        search.searching -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp), color = palette.text, strokeWidth = 2.dp)
        search.text.trim().length >= 2 -> Empty(Icons.Search, "Nic nie pasuje", "Spróbuj krótszego fragmentu nazwy albo samego kodu.")
        else -> Empty(Icons.Scan, "Zeskanuj albo wpisz", "Wystarczy kilka liter z nazwy, np. „ser zol”.")
    }
}

/** „Sprawdź artykuł”: skan pokazuje kartę z ceną, stanem, sprzedażą i dostawami. */
class ArticleScreen(private val app: AppState) : Screen {
    private val hub = app.hub
    private var shown by mutableStateOf<Pair<Article, Match>?>(null)
    val lookup: Lookup = Lookup(app) { article, match ->
        hub.feedback.ok()
        app.printing.clear()
        shown = article to match
    }
    private val search = Search(app, lookup)

    private var askPromo by mutableStateOf<PriceLabel?>(null)

    private fun scan(code: String) {
        askPromo = null
        search.clear()
        shown = null
        lookup.scan(code)
    }

    private fun printLabel(article: Article, match: Match, confirmed: Boolean = false) {
        val today = hub.today()
        val label = PriceLabel.of(article, match, today)
        if (label == null) {
            hub.feedback.error()
            app.snack = Snack("Artykuł nie ma ceny sprzedaży.")
        } else if (article.promotionOn(today) && !confirmed) {
            askPromo = label
        } else {
            withPrinter(app, stickers = false) { app.printing.print(it, label, showMoney(label.price)) }
        }
    }

    @Composable
    override fun Content() {
        OnScan(handler = ::scan)
        OnKeys { false }
        val current = shown
        // Wstecz z karty otwartej z wyników wraca do wyników.
        val toResults = current != null && search.text.isNotEmpty()
        val back = { if (toResults) shown = null else app.back() }
        BackHandler(onBack = back)
        Frame(
            "Artykuł", back,
            bottom = if (current == null) null else {
                {
                    PrintLine(app)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("Cenówka", { printLabel(current.first, current.second) }, Modifier.weight(1f), icon = Icons.Tag)
                        ActionButton(
                            "Naklejka", { openSticker(app, current.first, current.second, offerRemember = false) }, Modifier.weight(1f),
                            ButtonKind.SECONDARY, Icons.Sticker,
                        )
                    }
                }
            },
        ) {
            search.Field {
                shown = null
                lookup.notice = null
            }
            if (current == null) Found(app, search) else Card(current.first, current.second)
        }
        ChoiceSheet(app, lookup)
        askPromo?.let { label ->
            val article = current?.first ?: return@let
            Sheet("Artykuł jest w promocji", { askPromo = null }) {
                Text(
                    "Promocja ${showMoney(article.promoPrice)} do ${showDay(article.promoTo)}. Na małej cenówce będzie cena zwykła, ${showMoney(label.price)}.",
                    style = Type.body, color = palette.text,
                )
                ActionButton("Drukuj cenę zwykłą", { askPromo = null; printLabel(article, current.second, confirmed = true) }, Modifier.fillMaxWidth())
            }
        }
    }

    @Composable
    private fun ColumnScope.Card(article: Article, match: Match) {
        val today = hub.today()
        val catalog = hub.catalog ?: return
        Scrolling {
            if (!article.active) Notice(NoticeData(Tone.DANGER, "Artykuł nieaktywny", "Nie zamówisz go już z bazy."))
            Panel(Modifier) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(article.name, style = Type.title, color = palette.text)
                    if (article.brand.isNotEmpty()) Text(article.brand, style = Type.small, color = palette.mutedText)
                    val promo = article.promotionOn(today)
                    Text(
                        showMoney(article.priceOn(today)), style = Type.price,
                        color = if (promo) palette.tones.getValue(Tone.PROMO).second else palette.text, maxLines = 1,
                    )
                    if (promo) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Badge("Promocja do ${showShortDay(article.promoTo)}", Tone.PROMO)
                        Text(showMoney(article.regularOn(today)), style = Type.strong.copy(textDecoration = TextDecoration.LineThrough), color = palette.mutedText)
                    }
                    // Końcówka kodu 24 bywa ceną albo wagą, więc karta jej nie zgaduje.
                    if (match.scaleCode.isNotEmpty() && match.scaleCode[1] != '4') {
                        Text(Catalog.scaleNote(match.scaleCode, article, false, today), style = Type.strong, color = palette.text)
                    }
                    val code = article.codeFor(match.code)
                    val price = decimalOrNull(article.priceOn(today))
                    if (code != null && price != null) {
                        Text("Ten kod: ${showMoney(code.priceAt(price))}" + if (code.name.isEmpty()) "" else ", ${code.name}", style = Type.strong, color = palette.text)
                    }
                }
            }
            val from = article.promoFrom
            if (article.hasPromotion && from != null && from > today) {
                Notice(NoticeData(Tone.PROMO, "Promocja ${showMoney(article.promoPrice)}", "Od ${showDay(from)} do ${showDay(article.promoTo)}"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val stock = decimalOrNull(article.stock)
                Tile("Stan", showQuantity(article.stock), if (stock == null) Tone.PLAIN else if (stock.isPositive()) Tone.OK else Tone.DANGER, Modifier.weight(1f))
                Tile("Rotacja na tydzień", showQuantity(article.rotation), Tone.PLAIN, Modifier.weight(1f))
            }
            Sales(article, catalog)
            Panel {
                val deliveries = article.deliveries
                if (deliveries.isEmpty()) Fact("Ostatnia dostawa", showDay(article.lastDelivery))
                deliveries.forEachIndexed { i, delivery ->
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Dostawa ${showDay(delivery.day)}", style = Type.body, color = palette.text)
                            if (delivery.supplier.isNotEmpty()) Text(delivery.supplier, style = Type.small, color = palette.mutedText)
                        }
                        Text(showQuantity(delivery.quantity) + " " + saleUnit(article), style = Type.strong, color = palette.text)
                    }
                }
                article.lastPurchase?.let {
                    Divider()
                    Fact("Cena zakupu netto", showMoney(it.price))
                }
                if (article.supplier.isNotEmpty()) {
                    Divider()
                    Fact("Dostawca", article.supplier)
                }
            }
            Panel {
                Fact("Karton", showQuantity(article.caseSize))
                if (article.netContent.isNotEmpty()) {
                    Divider()
                    Fact("Zawartość", showQuantity(article.netContent) + " " + article.unit)
                }
                Divider()
                val cadencier = decimalOrNull(article.cadencierPrice)
                Fact("Cadencier", (if (article.cadencier) "tak" else "nie") + if (cadencier != null && cadencier.isPositive()) ", ${showMoney(cadencier)}" else "")
            }
            Panel {
                Fact("ITM8", article.itm8.trimStart('0'))
                Divider()
                Fact("EAN", article.ean.ifEmpty { "–" })
                if (article.otherEans.isNotEmpty()) {
                    Divider()
                    Fact("Pozostałe EAN-y", article.otherEans.trim().split(' ').joinToString("\n"))
                }
                val family = article.subfamily.replace(" ", "")
                for (length in listOf(2, 4, 6)) if (family.length >= length) {
                    val name = catalog.nomenclatureName(family.take(length))
                    if (name.isNotEmpty()) {
                        Divider()
                        Fact(listOf("Rejon", "Rodzina", "Podrodzina")[length / 2 - 1], "${family.take(length)} $name")
                    }
                }
            }
        }
    }

    @Composable
    private fun Sales(article: Article, catalog: Catalog) {
        val last = catalog.salesTo ?: return
        val days = article.saleDays
        Panel {
            Text("Sprzedaż, 5 dni", Modifier.padding(start = 14.dp, top = 10.dp), style = Type.body, color = palette.mutedText)
            Row(Modifier.fillMaxWidth().padding(8.dp)) {
                for (i in 0 until 5) {
                    val day = last.plusDays(i - 4L)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (days.size == 5) showQuantity(days[i]) else "0", style = Type.title, color = palette.text, maxLines = 1)
                        Text("${dayName(day)} ${day.dayOfMonth}", style = Type.small, color = palette.mutedText)
                    }
                }
            }
        }
    }
}

fun saleUnit(article: Article): String =
    article.mainSaleUnit.trim().lowercase().ifEmpty { if (article.unit.equals("a.wa", ignoreCase = true)) "kg" else "szt" }.let { if (it == "szt") "szt." else it }

@Composable
fun Tile(label: String, value: String, tone: Tone, modifier: Modifier = Modifier) {
    val (back, front) = palette.tones.getValue(tone)
    Column(modifier.clip(Rounded).background(back).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(value, style = Type.number, color = front, maxLines = 1)
        Text(label, style = Type.small, color = front)
    }
}

/** Wynik ostatniego wydruku nad przyciskami. */
@Composable
fun PrintLine(app: AppState) {
    val state: PrintState = app.printing.state ?: return
    val tone = if (state.failed) Tone.DANGER else if (state.warning) Tone.WARN else if (state.busy) Tone.INFO else Tone.OK
    val (back, front) = palette.tones.getValue(tone)
    Row(
        Modifier.fillMaxWidth().clip(Rounded).background(back).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.busy) CircularProgressIndicator(Modifier.heightIn(max = 20.dp), color = front, strokeWidth = 2.dp)
        else Icon(if (state.failed || state.warning) Icons.Warning else Icons.Check, null, tint = front)
        Column(Modifier.weight(1f)) {
            Text(state.title, style = Type.smallStrong, color = front, textAlign = TextAlign.Start)
            if (state.text.isNotEmpty()) Text(state.text, style = Type.small, color = front)
        }
    }
}
