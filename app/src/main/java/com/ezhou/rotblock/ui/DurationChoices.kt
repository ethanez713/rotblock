package com.ezhou.rotblock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/**
 * A row of preset durations plus a field for anything else.
 *
 * [custom] rather than the value is what decides which chip looks selected, so typing a number that
 * happens to equal a preset does not light two chips at once — and clearing the field leaves the
 * value at zero, which [refuseToSave] catches, rather than silently falling back to whichever chip
 * the number used to match.
 *
 * That pairing is why [onChange] reports both halves rather than one callback per control: the two
 * are only ever right together, and a preset that set the value without clearing the text left the
 * typed chip lit over a number the rule no longer carried.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DurationChoices(
    presets: List<Pair<String, Int?>>,
    value: Int?,
    custom: String,
    unit: String,
    unitSeconds: Int,
    maxUnits: Int,
    onChange: (seconds: Int?, custom: String) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        presets.forEach { (label, seconds) ->
            FilterChip(
                selected = custom.isEmpty() && value == seconds,
                onClick = { onChange(seconds, "") },
                label = { Text(label) },
            )
        }
        CustomDurationChip(
            value = custom,
            unit = unit,
            selected = custom.isNotEmpty(),
            onValueChange = { typed ->
                acceptDigits(typed, maxUnits)?.let { digits ->
                    onChange((digits.toIntOrNull() ?: 0) * unitSeconds, digits)
                }
            },
        )
    }
}

/**
 * The digits of an edit to a custom duration field, or null to refuse the edit outright.
 *
 * Refusing is what keeps the number in the field and the number the rule carries the same thing: a
 * clamped entry would sit there reading 300 while the rule meant 120, and every readout in this app
 * is only worth having if it cannot lie about time.
 */
private fun acceptDigits(typed: String, maxUnits: Int): String? {
    val digits = typed.filter { it.isDigit() }
    if (digits.isEmpty()) return ""
    val units = digits.toIntOrNull() ?: return null
    return if (units <= maxUnits) digits else null
}

/**
 * What the custom field should start out holding for a value a rule already carries: nothing when a
 * preset covers it, so the preset is what lights up, and nothing for a value this field could not
 * express exactly, which the rule keeps until something is typed over it.
 */
internal fun customTextFor(
    seconds: Int?,
    presets: List<Pair<String, Int?>>,
    unitSeconds: Int,
): String =
    when {
        seconds == null || seconds <= 0 -> ""
        presets.any { it.second == seconds } -> ""
        seconds % unitSeconds != 0 -> ""
        else -> (seconds / unitSeconds).toString()
    }

/**
 * The "any other number" option, dressed as the chip it sits beside.
 *
 * A chip-shaped field, so it reads as one more choice in the row rather than a form control that
 * wandered in. An OutlinedTextField cannot be made this short without clipping its own label, so
 * this carries [unit] as a suffix instead.
 */
@Composable
private fun CustomDurationChip(
    value: String,
    unit: String,
    selected: Boolean,
    onValueChange: (String) -> Unit,
) {
    val shape = FilterChipDefaults.shape
    val content = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            // FilterChip pads itself to this height too; without it the field sits above its row.
            .minimumInteractiveComponentSize()
            .height(FilterChipDefaults.Height)
            .widthIn(min = 96.dp)
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                shape,
            )
            .border(
                1.dp,
                if (selected) Color.Transparent else MaterialTheme.colorScheme.outline,
                shape,
            )
            .padding(horizontal = 12.dp),
    ) {
        val style = MaterialTheme.typography.labelLarge
        Box {
            if (value.isEmpty()) {
                Text("00", style = style, color = content.copy(alpha = 0.5f))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = style.copy(color = content),
                cursorBrush = SolidColor(content),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.widthIn(min = 30.dp),
            )
        }
        Text(" $unit", style = style, color = content)
    }
}
