package app.retilo.collector

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.retilo.collector.device.Hub
import app.retilo.collector.device.Scanner
import app.retilo.collector.device.Settings
import app.retilo.collector.ui.AppState
import app.retilo.collector.ui.CameraScan
import app.retilo.collector.ui.EaseOut
import app.retilo.collector.ui.LocalApp
import app.retilo.collector.ui.PairScreen
import app.retilo.collector.ui.Refreshed
import app.retilo.collector.ui.RetiloTheme
import app.retilo.collector.ui.Rounded
import app.retilo.collector.ui.Snack
import app.retilo.collector.ui.Type
import app.retilo.collector.ui.palette
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private lateinit var app: AppState
    private lateinit var scanner: Scanner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val hub = Hub.of(this)
        scanner = Scanner(applicationContext) { app.scanned(it) }
        app = AppState(hub, lifecycleScope) { scanner.present.also { if (it) scanner.trigger() } }
        setContent {
            RetiloTheme(Settings.TEXT_SCALES[hub.settings.textSize]) {
                CompositionLocalProvider(LocalApp provides app) { Refreshed(hub) { Root() } }
            }
        }
    }

    // Tylko widoczny program odbiera skany.
    override fun onResume() {
        super.onResume()
        scanner.start(this)
        app.hub.clearSent()
        app.hub.sync.wake()
    }

    override fun onPause() {
        super.onPause()
        scanner.stop(this)
    }

    /** Klawisze urządzenia idą do otwartego okna, chyba że ktoś pisze w polu tekstowym. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        val ours = app.typing == 0 && key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_VOLUME_UP && key != KeyEvent.KEYCODE_VOLUME_DOWN
        if (ours && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && app.keys.handle(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    @Composable
    private fun Root() {
        Box(Modifier.fillMaxSize().background(palette.background)) {
            if (!app.hub.settings.paired) {
                PairScreen()
            } else {
                BackHandler(enabled = app.depth > 1, onBack = app::back)
                var depth by remember { mutableStateOf(app.depth) }
                val deeper = app.depth >= depth
                LaunchedEffect(app.depth) { depth = app.depth }
                AnimatedContent(
                    app.screen, label = "ekran",
                    transitionSpec = {
                        (fadeIn(tween(160)) + slideInHorizontally(tween(200, easing = EaseOut)) { if (deeper) it / 12 else -it / 12 }) togetherWith fadeOut(tween(90))
                    },
                ) { it.Content() }
            }
            Message(Modifier.align(Alignment.TopCenter))
            if (app.camera) CameraScan(app::scanned) { app.camera = false }
        }
    }

    /** U góry, żeby nie zasłaniał przycisków pod kciukiem. */
    @Composable
    private fun Message(modifier: Modifier) {
        var last by remember { mutableStateOf<Snack?>(null) }
        val current = app.snack
        if (current != null) last = current
        LaunchedEffect(current) {
            if (current != null) {
                delay(if (current.action.isEmpty()) 4000 else 7000)
                if (app.snack === current) app.snack = null
            }
        }
        AnimatedVisibility(
            current != null, modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
            enter = fadeIn(tween(150)) + slideInVertically(tween(200, easing = EaseOut)) { -it / 2 }, exit = fadeOut(tween(120)) + slideOutVertically(tween(150)) { -it / 2 },
        ) {
            val shown = last ?: return@AnimatedVisibility
            Row(
                Modifier.fillMaxWidth().clip(Rounded).background(palette.primary).semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(shown.text, Modifier.weight(1f).padding(vertical = 13.dp), style = Type.smallStrong, color = palette.onPrimary)
                Box(
                    Modifier.clip(Rounded).clickable(role = Role.Button) {
                        app.snack = null
                        shown.onAction()
                    }.heightIn(min = 48.dp).padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(shown.action.ifEmpty { "OK" }, style = Type.strong, color = palette.onPrimary) }
            }
        }
    }
}
