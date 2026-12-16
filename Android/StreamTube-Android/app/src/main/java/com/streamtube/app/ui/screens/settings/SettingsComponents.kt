package com.streamtube.app.ui.screens.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamtube.app.ui.theme.StreamTubeTheme

/** One row of a settings page. [search] is the text the settings search matches. */
sealed class PrefItem(val title: String, val search: String) {
    class Group(title: String) : PrefItem(title, "")
    class Toggle(
        title: String,
        val summaryOn: String,
        val summaryOff: String = summaryOn,
        val checked: Boolean,
        val enabled: Boolean = true,
        val onChange: (Boolean) -> Unit,
    ) : PrefItem(title, "$title $summaryOn $summaryOff")

    class Choice(
        title: String,
        val options: List<String>,
        val selected: Int,
        val summary: String? = null,
        val description: String? = null,
        val enabled: Boolean = true,
        val leading: Color? = null,
        val optionDescriptions: List<String>? = null,
        val icon: ImageVector? = null,
        val onSelect: (Int) -> Unit,
    ) : PrefItem(title, "$title ${summary.orEmpty()} ${options.joinToString(" ")}")

    class Input(
        title: String,
        val value: String,
        val summary: String,
        val placeholder: String = "",
        val numeric: Boolean = false,
        val enabled: Boolean = true,
        val onSave: (String) -> Unit,
    ) : PrefItem(title, "$title $summary")

    class Action(
        title: String,
        val summary: String? = null,
        val icon: ImageVector? = null,
        val destructive: Boolean = false,
        val confirm: String? = null,
        val enabled: Boolean = true,
        val onClick: () -> Unit,
    ) : PrefItem(title, "$title ${summary.orEmpty()}")

    class Custom(title: String, search: String, val content: @Composable () -> Unit) : PrefItem(title, "$title $search")
}

@Composable
fun PrefList(items: List<PrefItem>, modifier: Modifier = Modifier, header: (@Composable () -> Unit)? = null) {
    LazyColumn(modifier, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
        if (header != null) item("header") { header() }
        itemsIndexed(items, key = { i, it -> "$i:${it.title}" }) { _, item -> PrefRow(item) }
    }
}

@Composable
fun PrefRow(item: PrefItem) {
    when (item) {
        is PrefItem.Group -> Text(
            item.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp),
        )
        is PrefItem.Toggle -> ToggleRow(item)
        is PrefItem.Choice -> ChoiceRow(item)
        is PrefItem.Input -> InputRow(item)
        is PrefItem.Action -> ActionRow(item)
        is PrefItem.Custom -> item.content()
    }
}

@Composable
internal fun BaseRow(
    title: String,
    summary: String?,
    enabled: Boolean = true,
    onClick: (() -> Unit)?,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    leading: (@Composable () -> Unit)? = null,
    role: Role? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val alpha by animateFloatAsState(if (enabled) 1f else 0.38f, label = "prefAlpha")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = role, onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .alpha(alpha),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(18.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (!summary.isNullOrBlank()) {
                Spacer(Modifier.size(2.dp))
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (trailing != null) { Spacer(Modifier.width(16.dp)); trailing() }
    }
}

@Composable
private fun ToggleRow(p: PrefItem.Toggle) {
    BaseRow(
        p.title, if (p.checked) p.summaryOn else p.summaryOff, p.enabled,
        onClick = { p.onChange(!p.checked) }, role = Role.Switch,
        leading = { PrefIcon(settingIcon(p.title)) },
    ) {
        Switch(p.checked, onCheckedChange = null, enabled = p.enabled)
    }
}

@Composable
internal fun PrefIcon(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(icon, null, Modifier.size(24.dp), tint = tint)
}

@Composable
internal fun ColorDot(color: Color) {
    Box(Modifier.size(14.dp).clip(CircleShape).background(color))
}

@Composable
private fun ChoiceRow(p: PrefItem.Choice) {
    var open by rememberSaveable { mutableStateOf(false) }
    val chevron by animateFloatAsState(if (open) 180f else 0f, label = "choiceChevron")
    val current = p.options.getOrNull(p.selected).orEmpty()
    BaseRow(
        p.title, p.summary ?: p.description, p.enabled, onClick = { open = true },
        leading = { if (p.leading != null) Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { ColorDot(p.leading) } else PrefIcon(p.icon ?: settingIcon(p.title)) },
        role = Role.DropdownList,
        trailing = {
            Box {
                Row(
                    Modifier.widthIn(max = 168.dp).clip(MaterialTheme.shapes.small)
                        .background(StreamTubeTheme.extra.chip)
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        current, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        Icons.Filled.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp).rotate(chevron),
                    )
                }
                DropdownMenu(
                    expanded = open, onDismissRequest = { open = false },
                    shape = MaterialTheme.shapes.medium,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.widthIn(min = 200.dp, max = 300.dp).heightIn(max = 420.dp),
                ) {
                    p.options.forEachIndexed { i, label ->
                        val sel = i == p.selected
                        DropdownMenuItem(
                            text = {
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Text(
                                        label, style = MaterialTheme.typography.bodyLarge,
                                        color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    p.optionDescriptions?.getOrNull(i)?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            },
                            trailingIcon = {
                                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                                    if (sel) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                }
                            },
                            onClick = { open = false; if (!sel) p.onSelect(i) },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun InputRow(p: PrefItem.Input) {
    var open by rememberSaveable { mutableStateOf(false) }
    BaseRow(p.title, p.summary, p.enabled, onClick = { open = true }, leading = { PrefIcon(settingIcon(p.title)) })
    if (open) {
        var text by rememberSaveable { mutableStateOf(p.value) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(p.title) },
            text = {
                OutlinedTextField(
                    text, { text = it }, singleLine = true, placeholder = { Text(p.placeholder) },
                    keyboardOptions = KeyboardOptions(keyboardType = if (p.numeric) KeyboardType.Number else KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = { TextButton(onClick = { p.onSave(text.trim()); open = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ActionRow(p: PrefItem.Action) {
    var confirming by remember { mutableStateOf(false) }
    BaseRow(
        p.title, p.summary, p.enabled,
        onClick = { if (p.confirm != null) confirming = true else p.onClick() },
        titleColor = if (p.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        leading = { PrefIcon(p.icon ?: settingIcon(p.title), if (p.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
    )
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(p.title) },
        text = { Text(p.confirm.orEmpty()) },
        confirmButton = { TextButton(onClick = { confirming = false; p.onClick() }) { Text(if (p.destructive) "Delete" else "OK") } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
    )
}

/** Accent color swatches, shown as a row of circles with a check on the selected one. */
@Composable
internal fun AccentPicker(colors: List<Pair<Long, String>>, selected: Long, enabled: Boolean, onPick: (Long) -> Unit) {
    val alpha by animateFloatAsState(if (enabled) 1f else 0.38f, label = "accentAlpha")
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).alpha(alpha)) {
        Text("Accent color", style = MaterialTheme.typography.bodyLarge)
        Text(
            if (enabled) colors.firstOrNull { it.first == selected }?.second ?: "Custom" else "Using your wallpaper colors",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            colors.forEach { (argb, name) ->
                val c = Color(argb)
                val isSel = argb == selected
                val ring by animateColorAsState(if (isSel) MaterialTheme.colorScheme.onSurface else Color.Transparent, label = "ring")
                Box(
                    Modifier.size(36.dp).clip(CircleShape).border(2.dp, ring, CircleShape).padding(4.dp).clip(CircleShape).background(c)
                        .clickable(enabled = enabled, role = Role.RadioButton, onClickLabel = name) { onPick(argb) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSel) Icon(Icons.Filled.Check, name, tint = if (c.luminanceIsLight()) Color.Black else Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

private fun Color.luminanceIsLight(): Boolean = (0.299 * red + 0.587 * green + 0.114 * blue) > 0.6
