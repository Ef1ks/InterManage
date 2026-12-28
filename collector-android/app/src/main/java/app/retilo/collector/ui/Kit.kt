package app.retilo.collector.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
val Rounded = RoundedCornerShape(12.dp)

// ---- ekran ----

/** Nagłówek, przewijana treść i przyciski na dole, w zasięgu kciuka. */
@Composable
fun Frame(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String = "",
    onTitle: (() -> Unit)? = null,
    /** Kolor nagłówka, gdy kolektor pracuje w osobnym trybie. */
    tone: Tone? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(palette.background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val (back, ink) = tone?.let { palette.tones.getValue(it) } ?: (palette.background to palette.text)
        Row(Modifier.fillMaxWidth().background(back).heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconAction(Icons.Back, "Wstecz", onClick = onBack) else Spacer(Modifier.size(12.dp))
            Column(
                Modifier.weight(1f).clip(Rounded)
                    .then(if (onTitle == null) Modifier else Modifier.clickable(onClickLabel = "Zmień nazwę", onClick = onTitle))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Text(
                    title, Modifier.semantics { heading() }, style = Type.title, color = ink, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, style = Type.small, color = if (tone == null) palette.mutedText else ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            actions()
        }
        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
        if (bottom != null) {
            Column(
                Modifier.fillMaxWidth().background(palette.card).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom,
            )
        }
    }
}

@Composable
fun ColumnScope.Scrolling(spacing: Int = 12, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.dp), content = content,
    )
}

val ListPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/** Biała powierzchnia z wierszami, oddzielonymi cienką linią. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(Rounded).background(palette.card).border(1.dp, palette.border, Rounded), content = content)
}

@Composable
fun Divider() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(palette.border))

@Composable
fun Heading(text: String) {
    Text(text, Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() }, style = Type.smallStrong, color = palette.mutedText)
}

// ---- przyciski ----

enum class ButtonKind { PRIMARY, SECONDARY, DANGER }

@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.PRIMARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val (back, front) = when (kind) {
        ButtonKind.PRIMARY -> palette.primary to palette.onPrimary
        ButtonKind.SECONDARY -> palette.muted to palette.text
        ButtonKind.DANGER -> palette.tones.getValue(Tone.DANGER)
    }
    Row(
        modifier.heightIn(min = 52.dp).alpha(if (enabled) 1f else 0.45f).clip(Rounded).background(back)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = front, strokeWidth = 2.dp)
        else if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = front)
        Text(text, style = Type.strong, color = front, textAlign = TextAlign.Center)
    }
}

@Composable
fun IconAction(
    icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = palette.text, enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier.size(48.dp).clip(Rounded).alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(24.dp), tint = tint) }
}

/** Jedna z kilku możliwości, wszystkie widoczne. */
@Composable
fun <T> Choice(options: List<Pair<T, String>>, selected: T?, modifier: Modifier = Modifier, enabled: Boolean = true, onSelect: (T) -> Unit) {
    Row(modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, text) in options) {
            val chosen = value == selected
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(Rounded).background(if (chosen) palette.primary else palette.muted)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(value) }.padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text, style = Type.smallStrong, color = if (chosen) palette.onPrimary else palette.text,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun SwitchRow(text: String, checked: Boolean, note: String = "", enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }.heightIn(min = 52.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(text, style = Type.body, color = palette.text)
            if (note.isNotEmpty()) Text(note, style = Type.small, color = palette.mutedText)
        }
        Switch(
            checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onPrimary, checkedTrackColor = palette.primary, checkedBorderColor = palette.primary,
                uncheckedThumbColor = palette.mutedText, uncheckedTrackColor = palette.card, uncheckedBorderColor = palette.mutedText,
            ),
        )
    }
}

// ---- wiersze i oznaczenia ----

@Composable
fun MenuRow(
    title: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    note: String = "",
    noteTone: Tone? = null,
    trailing: @Composable () -> Unit = { Icon(Icons.Chevron, null, Modifier.size(20.dp), tint = palette.mutedText) },
) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(24.dp), tint = palette.text)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Type.strong, color = palette.text)
            if (note.isNotEmpty()) {
                if (noteTone == null) Text(note, style = Type.small, color = palette.mutedText) else Badge(note, noteTone)
            }
        }
        trailing()
    }
}

@Composable
fun Badge(text: String, tone: Tone) {
    val (back, front) = palette.tones.getValue(tone)
    Text(
        text, Modifier.clip(RoundedCornerShape(6.dp)).background(back).padding(horizontal = 7.dp, vertical = 2.dp),
        style = Type.smallStrong, color = front,
    )
}

@Composable
fun Fact(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = Type.body, color = palette.mutedText)
        Text(value, Modifier.weight(1f), style = Type.strong, color = palette.text, textAlign = TextAlign.End)
    }
}

class NoticeData(val tone: Tone, val title: String, val text: String = "")

@Composable
fun Notice(data: NoticeData, modifier: Modifier = Modifier, action: String = "", onAction: () -> Unit = {}) {
    val (back, front) = palette.tones.getValue(data.tone)
    Column(
        modifier.fillMaxWidth().clip(Rounded).background(back).semantics { liveRegion = LiveRegionMode.Polite }.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(data.title, style = Type.strong, color = front)
        if (data.text.isNotEmpty()) Text(data.text, style = Type.body, color = front)
        if (action.isNotEmpty()) {
            Box(
                Modifier.padding(top = 6.dp).clip(Rounded).border(BorderStroke(1.5.dp, front), Rounded)
                    .clickable(role = Role.Button, onClick = onAction).heightIn(min = 48.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(action, style = Type.strong, color = front) }
        }
    }
}

/** Pusty ekran mówi, co zrobić. */
@Composable
fun Empty(icon: ImageVector, title: String, text: String = "", modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, null, Modifier.size(44.dp), tint = palette.mutedText)
        Text(title, style = Type.title, color = palette.text, textAlign = TextAlign.Center)
        if (text.isNotEmpty()) Text(text, style = Type.body, color = palette.mutedText, textAlign = TextAlign.Center)
    }
}

// ---- pole tekstowe ----

@Composable
fun TextInput(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
    hint: String = "",
    icon: ImageVector? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    action: ImeAction = ImeAction.Done,
    style: TextStyle = Type.body,
    autoFocus: Boolean = false,
    onDone: () -> Unit = {},
    trailing: @Composable () -> Unit = {},
) {
    val app = LocalApp.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }
    if (focused) DisposableEffect(Unit) {
        app.typing++
        onDispose { app.typing-- }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label.isNotEmpty()) Text(label, style = Type.small, color = palette.mutedText)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(Rounded).background(palette.card)
                .border(if (focused) 2.dp else 1.dp, if (focused) palette.primary else palette.border, Rounded).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = palette.mutedText)
            Box(Modifier.weight(1f)) {
                if (value.isEmpty() && hint.isNotEmpty()) {
                    Text(hint, style = style, color = palette.mutedText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BasicTextField(
                    value, onChange,
                    Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused },
                    textStyle = style.copy(color = palette.text), singleLine = true, cursorBrush = SolidColor(palette.text),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = action),
                    keyboardActions = KeyboardActions(onAny = { onDone() }),
                )
            }
            trailing()
        }
    }
}

// ---- okno od dołu ----

/** Okno na dole ekranu; zamyka je Wstecz, dotknięcie tła albo przesunięcie w dół. */
@Composable
fun Sheet(title: String, onClose: () -> Unit, note: String = "", content: @Composable ColumnScope.() -> Unit) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = true
    var drag by remember { mutableFloatStateOf(0f) }
    val limit = with(LocalDensity.current) { 90.dp.toPx() }
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(shown, enter = fadeIn(tween(180)), exit = fadeOut(tween(120))) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Zamknij", onClick = onClose,
                ),
            )
        }
        AnimatedVisibility(
            shown, enter = slideInVertically(tween(220, easing = EaseOut)) { it / 3 } + fadeIn(tween(120)),
            exit = slideOutVertically(tween(150)) { it / 3 } + fadeOut(tween(120)),
        ) {
            Column(
                Modifier.offset { IntOffset(0, drag.roundToInt()) }.windowInsetsPadding(WindowInsets.statusBars).fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(palette.card)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().draggable(
                        rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) }, Orientation.Vertical,
                        onDragStopped = { velocity -> if (drag > limit || velocity > 1500f) onClose() else drag = 0f },
                    ).padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(title, Modifier.semantics { heading() }, style = Type.title, color = palette.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (note.isNotEmpty()) Text(note, style = Type.small, color = palette.mutedText)
                    }
                    IconAction(Icons.Close, "Zamknij", onClick = onClose)
                }
                content()
            }
        }
    }
}

/** Wybór z kilku działań; cyfra z klawiatury urządzenia wybiera od razu. */
@Composable
fun OptionSheet(title: String, options: List<Pair<String, String>>, onClose: () -> Unit, note: String = "", onSelect: (Int) -> Unit) {
    OnKeys { event -> event.digit()?.let { digit -> if (digit in 1..options.size) onSelect(digit - 1); true } ?: false }
    Sheet(title, onClose, note) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Panel {
                options.forEachIndexed { i, (text, hint) ->
                    if (i > 0) Divider()
                    MenuRow(text, { onSelect(i) }, note = hint)
                }
            }
        }
    }
}
