package app.retilo.collector.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.retilo.collector.core.showShortDay
import app.retilo.collector.device.Hub
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** „1 lista”, „3 listy”, „5 list”. */
fun counted(count: Int, one: String, few: String, many: String): String = "$count " + when {
    count == 1 -> one
    count % 10 in 2..4 && count % 100 !in 12..14 -> few
    else -> many
}

private val HOUR = DateTimeFormatter.ofPattern("HH:mm")

/** „dziś o 06:12” albo „26.12 o 06:12”. */
fun showWhen(at: LocalDateTime, hub: Hub): String =
    (if (at.toLocalDate() == hub.today()) "dziś" else showShortDay(at.toLocalDate())) + " o " + at.format(HOUR)

/** Znak retilo z plików marki. */
@Composable
fun Logo(modifier: Modifier = Modifier) {
    val word = remember { PathParser().parsePathString(LOGO_WORD).toPath() }
    val ink = palette.text
    val brand = palette.brand
    Canvas(modifier.width(108.dp).height(34.dp).semantics { contentDescription = "retilo" }) {
        val ratio = size.width / 311f
        withTransform({
            scale(ratio, ratio, pivot = Offset.Zero)
            translate(-16.3f, -22f)
        }) {
            drawPath(word, ink)
            drawCircle(brand, 10.5f, Offset(215.3f, 33.5f))
        }
    }
}

class HomeScreen(private val app: AppState) : Screen {
    private val hub = app.hub

    /** W trybie inwentaryzacji ekranem głównym są same listy do liczenia. */
    private val counting = ListsScreen(app, home = true)

    private fun openLists() {
        // Bez list od razu nowa: nie ma z czego wybierać.
        if (hub.lists.visible.isEmpty() && hub.lists.removed.isEmpty()) {
            app.save { app.open(ListScreen(app, hub.lists.create(hub.now()))) }
        } else {
            app.open(ListsScreen(app))
        }
    }

    private fun go(position: Int): Boolean {
        when (position) {
            1 -> app.open(ArticleScreen(app))
            2 -> openLists()
            3 -> app.open(PromoScreen(app))
            4 -> app.open(QuickPrintScreen(app, stickers = false))
            5 -> app.open(QuickPrintScreen(app, stickers = true))
            6 -> if (hub.expiry.enabled) app.open(ExpiryScreen(app)) else return false
            else -> return false
        }
        return true
    }

    @Composable
    override fun Content() {
        if (hub.settings.inventoryMode) counting.Content() else Menu()
    }

    @Composable
    private fun Menu() {
        hub.revision
        OnScan { code -> app.open(ArticleScreen(app).apply { lookup.scan(code) }) }
        OnKeys { event -> event.digit()?.let(::go) ?: false }
        Column(
            Modifier.fillMaxSize().background(palette.background).windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Logo()
                    Text(
                        listOf(hub.settings.storeName.ifEmpty { "Sklep ${hub.settings.store}" }, hub.settings.name)
                            .filter(String::isNotEmpty).joinToString(" · "),
                        Modifier.padding(top = 4.dp), style = Type.small, color = palette.mutedText, maxLines = 1,
                    )
                }
                IconAction(Icons.Settings, "Ustawienia") { app.open(SettingsScreen(app)) }
            }
            Scrolling {
                if (hub.catalog == null) Notice(missingCatalog(hub))
                Update()
                ScanTile { app.open(ArticleScreen(app)) }
                Panel {
                    val lists = hub.lists.visible
                    val unsent = lists.count { it.unsent }
                    val waiting = lists.count { it.waiting.isNotEmpty() }
                    MenuRow(
                        "Listy", ::openLists, Icons.Lists,
                        when {
                            unsent > 0 -> counted(unsent, "lista do wysłania", "listy do wysłania", "list do wysłania")
                            waiting > 0 -> "Czeka na Wi-Fi: $waiting"
                            lists.isEmpty() -> "Straty, zamówienia, przesunięcia"
                            else -> counted(lists.size, "lista", "listy", "list")
                        },
                        if (unsent > 0) Tone.WARN else if (waiting > 0) Tone.INFO else null,
                    )
                    Divider()
                    MenuRow(
                        "Promocje", { go(3) }, Icons.Promo,
                        when {
                            hub.promos.unsent -> counted(hub.promos.count, "artykuł do wysłania", "artykuły do wysłania", "artykułów do wysłania")
                            hub.promos.waiting.isNotEmpty() -> "Czekają na Wi-Fi"
                            hub.promos.count > 0 -> counted(hub.promos.count, "artykuł", "artykuły", "artykułów")
                            else -> "Ustawisz cenę i koniec promocji"
                        },
                        if (hub.promos.unsent) Tone.WARN else if (hub.promos.waiting.isNotEmpty()) Tone.INFO else null,
                    )
                    Divider()
                    MenuRow("Druk cenówek", { go(4) }, Icons.Tag, hub.settings.labelPrinter?.name ?: "Skan od razu drukuje")
                    Divider()
                    MenuRow("Druk naklejek", { go(5) }, Icons.Sticker, hub.settings.stickerPrinter?.name ?: "Przeceny i ceny")
                    if (hub.expiry.enabled) {
                        Divider()
                        val rounds = hub.expiry.rounds.size
                        MenuRow(
                            "Daty ważności", { go(6) }, Icons.Calendar,
                            if (rounds > 0) counted(rounds, "obchód czeka", "obchody czekają", "obchodów czeka") else "Wykładanie, obchód, półki",
                            if (rounds > 0) Tone.INFO else null,
                        )
                    }
                }
                if (hub.settings.inventory.isNotEmpty()) Panel {
                    MenuRow(
                        "Inwentaryzacja ${hub.settings.inventory}", { app.open(SettingsScreen(app, askInventory = true)) }, Icons.Shelf,
                        "Włącz tryb inwentaryzacji", Tone.OK,
                    )
                }
                DataStatus(hub)
            }
        }
    }

    @Composable
    private fun ScanTile(onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clip(Rounded).background(palette.primary).clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 84.dp).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Scan, null, Modifier.size(36.dp), tint = palette.onPrimary)
            Column(Modifier.weight(1f)) {
                Text("Sprawdź artykuł", style = Type.title, color = palette.onPrimary)
                Text("Cena, stan, sprzedaż i dostawy", style = Type.small, color = palette.onPrimary.copy(alpha = 0.8f))
            }
        }
    }

    @Composable
    private fun Update() {
        val updater = hub.updater
        if (updater.ready.isNotEmpty()) {
            Notice(
                NoticeData(Tone.INFO, "Jest nowa wersja programu", updater.problem.ifEmpty { "Program się zamknie, otwórz go potem jeszcze raz. Listy zostają." }),
                action = "Zainstaluj ${updater.ready}", onAction = updater::install,
            )
        }
    }
}

/** Skąd są dane i czy kolektor ma teraz sieć; dotknięcie odświeża. */
@Composable
fun DataStatus(hub: Hub) {
    val sync = hub.sync
    val report = hub.catalog?.reportAt
    Panel {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = sync.status.isEmpty(), onClickLabel = "Odśwież dane", onClick = sync::request)
                .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (sync.status.isNotEmpty()) CircularProgressIndicator(Modifier.size(24.dp), color = palette.text, strokeWidth = 2.dp)
            else Icon(if (sync.online) Icons.Refresh else Icons.Offline, null, Modifier.size(24.dp), tint = palette.text)
            Column(Modifier.weight(1f)) {
                Text(
                    if (report == null) "Brak danych sklepu" else "Dane z ${showWhen(report, hub)}",
                    style = Type.strong, color = palette.text,
                )
                Text(
                    when {
                        sync.status.isNotEmpty() -> sync.status + if (sync.percent >= 0) " ${sync.percent}%" else ""
                        !sync.online -> "Bez sieci. Wszystko działa, wyślesz w biurze."
                        sync.problem.isNotEmpty() -> sync.problem
                        else -> "Dotknij, żeby odświeżyć"
                    },
                    style = Type.small, color = palette.mutedText,
                )
            }
        }
        if (sync.percent >= 0) {
            LinearProgressIndicator(progress = { sync.percent / 100f }, Modifier.fillMaxWidth(), color = palette.primary, trackColor = palette.muted)
        }
    }
}

/** Pierwsze uruchomienie: kod z retilo łączy kolektor ze sklepem. */
@Composable
fun PairScreen() {
    val app = LocalApp.current
    val hub = app.hub
    val entry = remember { NumberEntry(places = 0, digits = 8) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    var server by remember { mutableStateOf<String?>(null) }
    fun pair(code: String) {
        if (busy || code.length != 8) return
        busy = true
        problem = ""
        app.background({ hub.sync.pair(code) }) { result ->
            busy = false
            result.onFailure {
                hub.feedback.error()
                problem = it.message ?: "Nie udało się połączyć"
                entry.clear()
            }.onSuccess { hub.feedback.ok() }
        }
    }
    OnKeys { entry.key(it) { pair(entry.text) } }
    // Kod z ekranu retilo można też zeskanować.
    OnScan { code -> code.trim().takeIf { it.length == 8 && it.all(Char::isDigit) }?.let { entry.set(it); pair(it) } ?: hub.feedback.error() }
    Column(
        Modifier.fillMaxSize().background(palette.background).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Scrolling(spacing = 12) {
            Logo()
            Text("Połącz ze sklepem", Modifier.padding(top = 8.dp), style = Type.title, color = palette.text)
            Text("W retilo otwórz Kolektory, Urządzenia i dodaj kolektor. Wpisz tu 8 cyfr, które się pokażą.", style = Type.body, color = palette.mutedText)
            NumberField(entry, hint = "Kod")
            if (problem.isNotEmpty()) Notice(NoticeData(Tone.DANGER, "Nie połączono", problem))
            Box(
                Modifier.clip(Rounded).clickable(role = Role.Button) { server = hub.settings.server }.heightIn(min = 48.dp),
                contentAlignment = Alignment.CenterStart,
            ) { Text("Serwer: " + hub.settings.server.substringAfter("://"), style = Type.small, color = palette.mutedText) }
        }
        NumberPad(entry, if (busy) "Łączę…" else "Połącz", { pair(entry.text) }, confirmEnabled = entry.text.length == 8 && !busy)
    }
    server?.let { address ->
        Sheet("Adres serwera", { server = null }, "Zmień tylko, gdy ktoś z retilo o to poprosi.") {
            TextInput(address, { server = it }, keyboard = KeyboardType.Uri, autoFocus = true)
            ActionButton("Zapisz", { if (address.isNotBlank()) hub.settings.useServer(address); server = null }, Modifier.fillMaxWidth())
        }
    }
}
