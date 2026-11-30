package team.sopa.boar.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import team.sopa.boar.ui.theme.Boar

/*
 * The one settings row (adam's approved mock-up, 30 Nov: files/settings-mockup/settings-controls-right.html): the label
 * and an optional one-line note on the left, the control on the right, the same height everywhere. Controls: a switch
 * ([SwitchRow]), a value that opens a picker titled with the label ([ValueRow]), a bordered button, red when it destroys
 * something ([RowButton]), or a read-only status ([SettingRow] with a [RowValue]). Full width only for pictures (themes,
 * avatars). docs/UI_PATTERNS.md.
 */

/** Rows' minimum height, so a switch row, a value row and a button row line up. */
internal val ROW_MIN_HEIGHT = 52.dp

/** Label (+ note) on the left, [trailing] on the right. The label takes what the control leaves; it wraps, never squeezes into the control. */
@Composable
internal fun SettingRow(label: String, note: String? = null, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit) {
    val c = Boar.colors
    Row(modifier.fillMaxWidth().heightIn(min = ROW_MIN_HEIGHT), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = Boar.type.body, color = c.textPrimary)
            note?.let { Text(it, style = Boar.type.subtext, color = c.textMuted) }
        }
        trailing()
    }
}

/** A read-only value on the right (the speech engine's "On device"). At most ~45% of a phone's width, ellipsized past that. */
@Composable
internal fun RowValue(text: String, accent: Boolean = false) {
    val c = Boar.colors
    Text(text, style = Boar.type.body, color = if (accent) c.textAccentEmerald else c.textSecondary, textAlign = TextAlign.End,
        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
}

/**
 * "Value ›": the current value and a chevron; a tap opens a picker titled with the label (the value is written once).
 * For 4+ options or long names, and for Text size (a segmented control squeezed its label at Large + 130% phone font).
 */
@Composable
internal fun <T> ValueRow(label: String, note: String? = null, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val c = Boar.colors
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == selected }?.second.orEmpty()
    SettingRow(label, note, Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { open = true }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(current, style = Boar.type.body, color = c.textAccentEmerald, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
            team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_chevron_right, 18.dp, c.textMuted)
        }
    }
    if (open) PickerSheet(label, options, selected, onDismiss = { open = false }) { onSelect(it); open = false }
}

/** The picker a [ValueRow] opens: its label as the title, one row per option, the current one marked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> PickerSheet(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onSelect: (T) -> Unit) {
    val c = Boar.colors
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.bgSurface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = Boar.type.titleLg, color = c.textHeading)
            for ((value, text) in options) {
                val on = value == selected
                val shape = RoundedCornerShape(10.dp)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(if (on) c.emeraldBgSubtle else c.bgCard, shape)
                    .border(1.dp, if (on) c.emeraldBorder else c.borderSubtle, shape).clickable(role = Role.RadioButton) { onSelect(value) }
                    .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(text, style = Boar.type.body, color = if (on) c.textAccentEmerald else c.textPrimary,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                    if (on) Text("✓", style = Boar.type.body, color = c.textAccentEmerald, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** The one action button: bordered, on the row's right; red outline and text when it destroys something. Its text never repeats the row's label. */
@Composable
internal fun RowButton(text: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Boar.colors
    val color = when { !enabled -> c.textMuted; danger -> c.crimson400; else -> c.textAccentCyan }
    val shape = RoundedCornerShape(8.dp)
    Text(text, style = Boar.type.body, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1,
        modifier = Modifier.heightIn(min = 40.dp).clip(shape).border(1.dp, if (!enabled) c.borderSubtle else if (danger) c.crimsonBorder else c.borderCyan, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp))
}
