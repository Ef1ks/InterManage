package app.retilo.collector.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings.ACTION_WIFI_SETTINGS
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.retilo.collector.BuildConfig
import app.retilo.collector.device.Settings

class SettingsScreen(private val app: AppState, askInventory: Boolean = false) : Screen {
    private var switching by mutableStateOf(askInventory)
    private val hub = app.hub
    private var sendingLog by mutableStateOf(false)
    private var unpairing by mutableStateOf(false)

    private fun sendLog() {
        if (sendingLog) return
        sendingLog = true
        app.background(hub::sendJournal) { result ->
            sendingLog = false
            app.snack = Snack(result.fold({ "Dziennik wysłany do retilo." }, { "Nie wysłano: ${it.message}" }))
        }
    }

    @Composable
    override fun Content() {
        val settings = hub.settings
        val sync = hub.sync
        OnKeys { false }
        OnScan { hub.feedback.error() }
        Frame("Ustawienia", app::back) {
            Scrolling {
                Panel {
                    SwitchRow(
                        "Tryb inwentaryzacji", settings.inventoryMode,
                        settings.inventory.ifEmpty { "W retilo nie ma teraz otwartej inwentury" }.let { if (settings.inventory.isEmpty()) it else "Trwa inwentura $it" },
                    ) { switching = true }
                }
                Heading("Drukarki")
                Panel {
                    MenuRow("Cenówki", { app.open(if (settings.labelPrinter == null) PrintersScreen(app, false) {} else PrinterScreen(app, false)) }, Icons.Tag, settings.labelPrinter?.name ?: "Nie wybrano")
                    Divider()
                    MenuRow("Naklejki", { app.open(if (settings.stickerPrinter == null) PrintersScreen(app, true) {} else PrinterScreen(app, true)) }, Icons.Sticker, settings.stickerPrinter?.name ?: "Nie wybrano")
                }
                Heading("Dźwięk")
                Panel {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Choice(Settings.VOLUMES.mapIndexed { i, text -> i to text }, settings.volume) {
                            settings.changeVolume(it)
                            hub.feedback.ok()
                        }
                        ActionButton("Jak brzmi błąd?", hub.feedback::notFound, Modifier.fillMaxWidth(), ButtonKind.SECONDARY)
                    }
                    Divider()
                    SwitchRow("Wibracja przy błędzie", settings.vibrate) {
                        settings.changeVibrate(it)
                        if (it) hub.feedback.error()
                    }
                }
                Heading("Wielkość liter")
                Choice(Settings.TEXT_SIZES.mapIndexed { i, text -> i to text }, settings.textSize, onSelect = settings::changeTextSize)
                Heading("Połączenie")
                Panel {
                    MenuRow(
                        if (sync.online) "Jest sieć" else "Bez sieci",
                        { hub.context.startActivity(Intent(ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                        if (sync.online) Icons.Check else Icons.Offline, "Otwórz ustawienia Wi-Fi",
                    )
                    Divider()
                    MenuRow(
                        "Odśwież dane", sync::request, Icons.Refresh,
                        sync.status.ifEmpty { sync.problem.ifEmpty { sync.lastContact?.let { "Ostatnio ${showWhen(it, hub)}" } ?: "Jeszcze nie łączył się od uruchomienia" } }, trailing = {},
                    )
                    Divider()
                    MenuRow("Wyślij dziennik", ::sendLog, Icons.Cloud, if (sendingLog) "Wysyłam…" else "Gdy coś nie działa, a retilo o to prosi", trailing = {})
                }
                Heading("Ten kolektor")
                Panel {
                    Fact("Nazwa", settings.name)
                    Divider()
                    Fact("Sklep", listOf(settings.store, settings.storeName).filter(String::isNotEmpty).joinToString(" "))
                    Divider()
                    Fact("Artykuły", hub.catalog?.count?.toString() ?: "brak")
                    Divider()
                    Fact("Program", BuildConfig.VERSION_NAME)
                    Divider()
                    Fact("Urządzenie", "${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
                    Divider()
                    MenuRow("Odłącz od sklepu", { unpairing = true }, Icons.Trash, "Do ponownego połączenia trzeba nowego kodu", trailing = {})
                }
            }
        }
        if (switching) {
            val on = !settings.inventoryMode
            val unsent = hub.lists.visible.count { it.unsent }
            Sheet(if (on) "Włączyć tryb inwentaryzacji?" else "Wyłączyć tryb inwentaryzacji?", { switching = false }) {
                Text(
                    if (on) "Na ekranie będą tylko listy do liczenia. Zwykłe listy" + (if (unsent > 0) ", także niewysłane ($unsent)," else "") + " wrócą po wyłączeniu."
                    else if (unsent > 0) "Nie wgrano jeszcze list: $unsent. Zostaną na kolektorze i zobaczysz je po ponownym włączeniu trybu."
                    else "Wrócą zwykłe listy i cały ekran główny.",
                    style = Type.body, color = palette.text,
                )
                ActionButton(if (on) "Włącz" else "Wyłącz", {
                    switching = false
                    hub.switchInventory(on)
                    app.home()
                }, Modifier.fillMaxWidth())
            }
        }
        if (unpairing) {
            val waiting = hub.outgoing || hub.lists.everything.any { it.unsent } || hub.promos.unsent
            Sheet("Odłączyć kolektor?", { unpairing = false }) {
                Text(
                    "Żeby znów działał, wpiszesz nowy kod z retilo." + if (waiting) " Są niewysłane listy: zostaną na kolektorze i wrócą po połączeniu z tym samym sklepem." else "",
                    style = Type.body, color = palette.text,
                )
                ActionButton("Odłącz", { hub.settings.unpair(); app.home() }, Modifier.fillMaxWidth(), ButtonKind.DANGER)
            }
        }
    }
}
