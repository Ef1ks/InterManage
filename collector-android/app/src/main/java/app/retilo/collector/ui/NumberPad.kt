package app.retilo.collector.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.retilo.collector.core.decimalOrNull
import app.retilo.collector.core.typedNumber
import java.math.BigDecimal

/** Liczba wpisywana z klawiszy na ekranie albo z urządzenia. Pierwszy klawisz zastępuje to, co było w polu. */
class NumberEntry(initial: String = "", private val places: Int, private val digits: Int = 5) {
    var text by mutableStateOf(initial)
        private set
    private var fresh = true

    val decimals get() = places > 0
    val value: BigDecimal? get() = decimalOrNull(text)

    fun set(value: String) {
        text = value
        fresh = true
    }

    fun press(key: Char) {
        val before = if (fresh) "" else text
        val next = if (key == ',' && before.isEmpty()) "0," else if (before == "0" && key != ',') "$key" else before + key
        typedNumber(next, places, digits)?.let {
            text = it
            fresh = false
        }
    }

    fun erase() {
        text = if (fresh) "" else text.dropLast(1)
        fresh = false
    }

    fun clear() = set("")

    /** Klawisze urządzenia; Enter zatwierdza. */
    fun key(event: KeyEvent, onDone: () -> Unit): Boolean {
        val digit = event.digit()
        when {
            digit != null -> press('0' + digit)
            event.isEnter -> onDone()
            event.keyCode == KeyEvent.KEYCODE_DEL -> erase()
            event.keyCode == KeyEvent.KEYCODE_PERIOD || event.keyCode == KeyEvent.KEYCODE_COMMA ||
                event.keyCode == KeyEvent.KEYCODE_NUMPAD_DOT || event.keyCode == KeyEvent.KEYCODE_NUMPAD_COMMA -> if (decimals) press(',')
            else -> return false
        }
        return true
    }
}

@Composable
fun NumberField(entry: NumberEntry, unit: String = "", hint: String = "0", active: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().clip(Rounded).background(palette.background)
            .border(if (active) 2.dp else 1.dp, if (active) palette.primary else palette.border, Rounded)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Długa liczba w wąskim polu zmniejsza się, zamiast uciąć ostatnią cyfrę.
        BasicText(
            entry.text.ifEmpty { hint }, Modifier.weight(1f), maxLines = 1,
            style = if (entry.text.isEmpty()) Type.number.copy(color = palette.mutedText, fontWeight = FontWeight.Normal) else Type.number.copy(color = palette.text),
            autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = Type.number.fontSize, stepSize = 1.sp),
        )
        if (unit.isNotEmpty()) Text(unit, style = Type.title, color = palette.mutedText)
    }
}

@Composable
fun NumberPad(entry: NumberEntry, confirm: String, onDone: () -> Unit, confirmEnabled: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in listOf("123", "456", "789", if (entry.decimals) ",0<" else " 0<")) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (key in row) when (key) {
                    ' ' -> Box(Modifier.weight(1f))
                    '<' -> Box(
                        Modifier.weight(1f).height(50.dp).clip(Rounded).background(palette.muted).combinedClickable(
                            role = Role.Button, onClickLabel = "Usuń cyfrę", onLongClickLabel = "Wyczyść", onLongClick = entry::clear,
                            onClick = entry::erase,
                        ),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Backspace, "Usuń cyfrę", Modifier.size(24.dp), tint = palette.text) }
                    else -> Box(
                        Modifier.weight(1f).heightIn(min = 50.dp).clip(Rounded).background(palette.muted)
                            .clickable(role = Role.Button) { entry.press(key) },
                        contentAlignment = Alignment.Center,
                    ) { Text(key.toString(), style = Type.quantity, color = palette.text) }
                }
            }
        }
        ActionButton(confirm, onDone, Modifier.fillMaxWidth(), enabled = confirmEnabled)
    }
}
