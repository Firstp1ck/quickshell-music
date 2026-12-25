package io.github.firstp1ck.quickshellmusic.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.firstp1ck.quickshellmusic.R

internal val Touch = 48.dp

/** One line that ends in an ellipsis when it does not fit. */
@Composable
internal fun Line(text: String, modifier: Modifier = Modifier, style: TextStyle = Type.body) =
    Text(text, modifier, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** @param state spoken after [label], for buttons that switch between more than two states */
@Composable
internal fun IconAction(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    state: String? = null,
    tint: Color = Palette.ink,
) = IconFace(
    icon,
    label,
    modifier
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { if (state != null) stateDescription = state },
    enabled,
    selected,
    tint,
)

/** An icon that is on or off. */
@Composable
internal fun IconToggle(
    @DrawableRes icon: Int,
    label: String,
    on: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) = IconFace(
    icon,
    label,
    modifier.toggleable(on, enabled = enabled, role = Role.Switch) { onToggle() },
    enabled,
    selected = on,
    Palette.ink,
)

@Composable
internal fun FavoriteToggle(on: Boolean, label: String, onToggle: () -> Unit, enabled: Boolean = true) =
    IconToggle(if (on) R.drawable.ic_star else R.drawable.ic_star_outline, label, on, onToggle, enabled = enabled)

@Composable
private fun IconFace(icon: Int, label: String, modifier: Modifier, enabled: Boolean, selected: Boolean, tint: Color) =
    Box(
        Modifier.size(Touch).clip(Corner).then(modifier).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(36.dp).background(if (selected && enabled) Palette.selection else Color.Transparent, Corner),
            contentAlignment = Alignment.Center,
        ) {
            val color = if (!enabled) Palette.disabled else if (selected) Palette.primary else tint
            Icon(painterResource(icon), contentDescription = null, Modifier.size(22.dp), color)
        }
    }

@Composable
internal fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prominent: Boolean = false,
) = Box(
    modifier
        .heightIn(min = Touch)
        .padding(vertical = 4.dp)
        .clip(Corner)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .background(if (prominent && enabled) Palette.selection else Color.Transparent)
        .border(1.dp, if (enabled) Palette.line else Color.Transparent, Corner)
        .padding(horizontal = 12.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
) {
    val color = if (!enabled) Palette.disabled else if (prominent) Palette.primary else Palette.ink
    Text(text, style = Type.label, color = color, textAlign = TextAlign.Center)
}

@Composable
internal fun Entry(
    text: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    problem: String? = null,
    options: KeyboardOptions = KeyboardOptions.Default,
    onDone: () -> Unit = {},
    end: @Composable () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        text,
        modifier
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                contentDescription = label
                if (problem != null) error(problem)
            },
        textStyle = Type.body,
        lineLimits = TextFieldLineLimits.SingleLine,
        cursorBrush = SolidColor(Palette.primary),
        keyboardOptions = options,
        onKeyboardAction = { onDone() },
        decorator = { field ->
            val border = if (problem != null) Palette.warning else if (focused) Palette.primary else Palette.line
            Row(
                Modifier.heightIn(min = Touch).border(1.dp, border, Corner).padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(end = 8.dp)) {
                    if (text.text.isEmpty()) Line(label, style = Type.body.copy(color = Palette.muted))
                    field()
                }
                end()
            }
        },
    )
}

/** The player's framed box. It scrolls when it does not fit, so large text never hides a button. */
@Composable
internal fun Panel(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    actions: (@Composable ColumnScope.() -> Unit)? = null,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) = Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
    Column(
        Modifier
            .padding(16.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .background(Palette.surface, Corner)
            .border(1.dp, Palette.primary.copy(alpha = 0.5f), Corner)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
    ) {
        Text(title, Modifier.padding(horizontal = 16.dp).semantics { heading() }, style = Type.title)
        if (subtitle != null) Text(subtitle, Modifier.padding(horizontal = 16.dp), style = Type.small)
        Column(Modifier.padding(horizontal = padding, vertical = 8.dp), Arrangement.spacedBy(4.dp), content = content)
        if (actions != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), content = actions)
        }
    }
}

/** @param note shown at the end, for example why the entry is not available */
@Composable
internal fun MenuEntry(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selected: Boolean = false,
    note: String? = null,
) = Row(
    Modifier
        .fillMaxWidth()
        .heightIn(min = Touch)
        .clip(Corner)
        .background(if (selected) Palette.selection else Color.Transparent)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { if (selected) this.selected = true }
        .padding(horizontal = 12.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val color = if (!enabled) Palette.disabled else if (selected) Palette.primary else Palette.ink
    Text(text, Modifier.weight(1f), style = Type.body, color = color)
    if (note != null) Text(note, style = Type.small)
}

@Composable
internal fun MenuLine() =
    Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(Palette.line))

/** A menu that opens at the button before it. */
@Composable
internal fun AnchoredMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    DropdownMenu(
        expanded = open,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 200.dp).padding(horizontal = 4.dp),
        shape = Corner,
        containerColor = Palette.surface,
        border = BorderStroke(1.dp, Palette.primary.copy(alpha = 0.5f)),
        content = content,
    )
