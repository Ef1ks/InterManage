package app.retilo.collector.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.retilo.collector.core.showNamedDay
import java.time.LocalDate
import java.time.YearMonth

private val MONTHS = listOf(
    "Styczeń", "Luty", "Marzec", "Kwiecień", "Maj", "Czerwiec", "Lipiec", "Sierpień", "Wrzesień", "Październik", "Listopad",
    "Grudzień",
)

/** Kalendarz miesiąca ze skrótami; dotknięty dzień jest od razu wybrany. */
@Composable
fun DaySheet(
    title: String, value: LocalDate?, earliest: LocalDate, shortcuts: List<Pair<String, LocalDate>>, onClose: () -> Unit,
    note: String = "", onPick: (LocalDate) -> Unit,
) {
    var month by remember { mutableStateOf(YearMonth.from(value ?: earliest)) }
    OnKeys { true }
    Sheet(title, onClose, note) {
        if (shortcuts.isNotEmpty()) {
            Choice(shortcuts.map { it.second to it.first }, value, onSelect = onPick)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Left, "Poprzedni miesiąc", enabled = month > YearMonth.from(earliest)) { month = month.minusMonths(1) }
            Text(
                "${MONTHS[month.monthValue - 1]} ${month.year}", Modifier.weight(1f), style = Type.strong, color = palette.text,
                textAlign = TextAlign.Center,
            )
            IconAction(Icons.Right, "Następny miesiąc") { month = month.plusMonths(1) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                for (day in listOf("Pn", "Wt", "Śr", "Cz", "Pt", "So", "Nd")) {
                    Text(day, Modifier.weight(1f), style = Type.small, color = palette.mutedText, textAlign = TextAlign.Center)
                }
            }
            val first = month.atDay(1).minusDays(month.atDay(1).dayOfWeek.value - 1L)
            // Zawsze sześć tygodni: okno nie skacze przy zmianie miesiąca.
            for (week in 0 until 6) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in 0 until 7) {
                    val day = first.plusDays(week * 7L + i)
                    val inside = YearMonth.from(day) == month
                    val allowed = inside && day >= earliest
                    val chosen = inside && day == value
                    Box(
                        Modifier.weight(1f).height(40.dp).alpha(if (allowed) 1f else 0.3f).clip(Rounded)
                            .background(if (chosen) palette.primary else if (allowed) palette.muted else palette.card)
                            .then(if (inside && day == earliest && !chosen) Modifier.border(2.dp, palette.primary, Rounded) else Modifier)
                            .clickable(enabled = allowed) { onPick(day) }.semantics { contentDescription = showNamedDay(day) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (inside) Text("${day.dayOfMonth}", style = Type.strong, color = if (chosen) palette.onPrimary else palette.text)
                    }
                }
            }
        }
    }
}
