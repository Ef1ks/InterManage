package app.retilo.collector.ui

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.retilo.collector.core.Article
import app.retilo.collector.core.Journal
import app.retilo.collector.core.Match
import app.retilo.collector.device.Hub
import app.retilo.collector.device.PrintQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ekran trzyma swój stan sam, więc po powrocie jest taki, jak go zostawiono. */
interface Screen {
    @Composable
    fun Content()
}

/** Krótki komunikat na dole, najczęściej z cofnięciem. */
class Snack(val text: String, val action: String = "", val onAction: () -> Unit = {})

/** Obsługuje to, co jest na wierzchu: otwarte okno przed ekranem pod nim. */
class Handlers<T, R : Any> {
    private val stack = ArrayList<(T) -> R?>()

    fun add(handler: (T) -> R?) = stack.add(handler)
    fun remove(handler: (T) -> R?) = stack.remove(handler)
    fun handle(value: T): R? = stack.lastOrNull()?.invoke(value)
}

class AppState(val hub: Hub, val scope: CoroutineScope, private val softScan: () -> Boolean) {
    private val stack = mutableStateListOf<Screen>(HomeScreen(this))
    val screen: Screen get() = stack.last()
    val depth: Int get() = stack.size
    val scans = Handlers<String, Unit>()
    val keys = Handlers<KeyEvent, Boolean>()

    /** Kursor jest w polu tekstowym: klawisze należą do niego. */
    var typing by mutableIntStateOf(0)
    var snack by mutableStateOf<Snack?>(null)
    var camera by mutableStateOf(false)
    val printing = PrintQueue(hub)

    fun open(next: Screen) {
        snack = null
        stack.add(next)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Zamyka ekrany do pierwszego włącznie z [screen]. */
    fun close(screen: Screen) {
        val at = stack.indexOf(screen)
        if (at > 0) while (stack.size > at) stack.removeAt(stack.lastIndex)
    }

    fun home() {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Skan z przycisku na ekranie: skaner Zebry, a bez niego aparat. */
    fun startScan() {
        if (!softScan()) camera = true
    }

    fun scanned(code: String) {
        camera = false
        scans.handle(code)
    }

    fun undo(text: String, action: () -> Unit) {
        snack = Snack(text, "Cofnij", action)
    }

    /** Zapis na kolektorze: gdy się nie uda (np. pełna pamięć), pracownik od razu o tym wie. */
    fun save(action: () -> Unit): Boolean = try {
        action()
        hub.touch()
        true
    } catch (error: Exception) {
        Journal.write("Zapis", error)
        hub.feedback.error()
        snack = Snack("Nie udało się zapisać: ${error.message}")
        false
    }

    fun <T> background(work: () -> T, done: (Result<T>) -> Unit) {
        scope.launch { done(withContext(Dispatchers.IO) { runCatching(work) }) }
    }
}

val LocalApp = staticCompositionLocalOf<AppState> { error("Poza programem") }

private val LocalRevision = staticCompositionLocalOf { 0 }

/**
 * Listy i promocje to zwykłe klasy, których Compose nie obserwuje, i pomijałby części ekranu z tymi samymi parametrami
 * (otwarta lista nie pokazywała, że już poszła). Zmiana statycznej wartości odświeża całą treść po każdym [Hub.touch].
 */
@Composable
fun Refreshed(hub: Hub, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalRevision provides hub.revision, content = content)

@Composable
fun OnScan(enabled: Boolean = true, handler: (String) -> Unit) = Handle(LocalApp.current.scans, enabled, handler)

/** Klawisze urządzenia; true = klawisz obsłużony. */
@Composable
fun OnKeys(enabled: Boolean = true, handler: (KeyEvent) -> Boolean) = Handle(LocalApp.current.keys, enabled, handler)

@Composable
private fun <T, R : Any> Handle(target: Handlers<T, R>, enabled: Boolean, handler: (T) -> R) {
    val current by rememberUpdatedState(handler)
    if (enabled) DisposableEffect(target) {
        val entry: (T) -> R? = { current(it) }
        target.add(entry)
        onDispose { target.remove(entry) }
    }
}

/** Cyfra z klawiatury urządzenia; null = inny klawisz. */
fun KeyEvent.digit(): Int? = when (keyCode) {
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
    else -> null
}

val KeyEvent.isEnter get() = keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

/**
 * Od zeskanowanego kodu do artykułu, wspólne dla wszystkich ekranów: brak danych, nieznany kod, jeden kod na kilku
 * artykułach.
 */
class Lookup(private val app: AppState, private val onFound: (Article, Match) -> Unit) {
    var notice by mutableStateOf<NoticeData?>(null)

    /** Kod jest na kilku artykułach: pracownik wybiera. */
    var choices by mutableStateOf(emptyList<Match>())

    fun scan(code: String) {
        notice = null
        choices = emptyList()
        val catalog = app.hub.catalog
        if (catalog == null) {
            app.hub.feedback.error()
            notice = missingCatalog(app.hub)
            return
        }
        // Kod kreskowy to nigdy nie nazwa: bez szukania po słowach nie otworzy przypadkowego artykułu.
        val found = if (code.any { it in '0'..'9' }) catalog.find(code) else emptyList()
        when (found.size) {
            0 -> {
                app.hub.feedback.notFound()
                notice = NoticeData(Tone.DANGER, "Nie ma takiego artykułu", "Kodu $code nie ma w danych sklepu.")
            }
            1 -> open(found[0])
            else -> {
                app.hub.feedback.ok()
                choices = found
            }
        }
    }

    fun open(match: Match) {
        choices = emptyList()
        val catalog = app.hub.catalog ?: return
        notice = null
        onFound(catalog.read(match.index), match)
    }
}

fun missingCatalog(hub: Hub) = NoticeData(
    Tone.WARN, "Nie ma jeszcze artykułów",
    "Połącz kolektor z Wi-Fi w biurze. Dane sklepu ${hub.settings.store} pobiorą się same.",
)
