package com.techdevourer.anycraft.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** A slider for the drive screen, -1000..1000, with a mark in the middle. */
@Composable
fun AimSlider(
    label: String,
    value: Int,
    vertical: Boolean,
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit,
) {
    val change by rememberUpdatedState(onChange)
    Canvas(
        modifier
            .semantics { contentDescription = "$label ${value / 10} percent" }
            .pointerInput(vertical) {
                awaitEachGesture {
                    fun report(at: Offset) {
                        val radius = minOf(size.width, size.height) / 2f
                        val length = (if (vertical) size.height else size.width) - radius * 2
                        val along = ((if (vertical) at.y else at.x) - radius) / length
                        val position = ((along * 2 - 1) * 1000).roundToInt().coerceIn(-1000, 1000)
                        change(if (vertical) -position else position)
                    }
                    val down = awaitFirstDown()
                    down.consume()
                    report(down.position)
                    drag(down.id) {
                        it.consume()
                        report(it.position)
                    }
                }
            },
    ) {
        val radius = minOf(size.width, size.height) / 2
        val corner = androidx.compose.ui.geometry.CornerRadius(radius)
        val along = if (vertical) Brush.verticalGradient(Palette.rainbow) else Brush.horizontalGradient(Palette.rainbow)
        val edge = 2.dp.toPx()
        drawRoundRect(Color(0xB3000000), cornerRadius = corner)
        drawRoundRect(along, cornerRadius = corner, alpha = 0.25f)
        drawRoundRect(
            along, topLeft = Offset(edge / 2, edge / 2), size = Size(size.width - edge, size.height - edge),
            cornerRadius = corner, style = Stroke(edge),
        )
        val middle = center
        val mark = radius * 0.5f
        if (vertical) drawLine(Color.White.copy(alpha = 0.6f), Offset(middle.x - mark, middle.y), Offset(middle.x + mark, middle.y), 2f)
        else drawLine(Color.White.copy(alpha = 0.6f), Offset(middle.x, middle.y - mark), Offset(middle.x, middle.y + mark), 2f)
        val length = (if (vertical) size.height else size.width) - radius * 2
        val offset = value / 1000f * length / 2
        val knob = if (vertical) Offset(middle.x, middle.y - offset) else Offset(middle.x + offset, middle.y)
        drawCircle(Brush.sweepGradient(Palette.rainbow, knob), radius * 0.78f, knob)
        drawCircle(Color.White, radius * 0.78f, knob, style = Stroke(edge * 0.75f))
    }
}

/** Shows where the real joystick is. It is a display, not a control. */
@Composable
fun StickView(x: Int, y: Int, dimmed: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier.semantics { contentDescription = "Joystick position" }) {
        val radius = size.minDimension / 2
        val edge = 2.dp.toPx()
        val alpha = if (dimmed) 0.35f else 1f
        drawCircle(Color(0x99000000), radius)
        drawCircle(Brush.sweepGradient(Palette.rainbow), radius - edge / 2, style = Stroke(edge), alpha = alpha)
        val faint = Color.White.copy(alpha = 0.2f)
        drawLine(faint, Offset(center.x, edge), Offset(center.x, size.height - edge), 1f)
        drawLine(faint, Offset(edge, center.y), Offset(size.width - edge, center.y), 1f)
        val reach = radius * 0.68f
        val knob = Offset(center.x + x / 1000f * reach, center.y - y / 1000f * reach)
        drawCircle(Brush.sweepGradient(Palette.rainbow, knob), radius * 0.26f, knob, alpha = alpha)
    }
}

// ---- Rows for the setup screen ----

@Composable
private fun SettingRow(label: String, help: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(label, Modifier.width(132.dp), color = Palette.text, fontSize = 14.sp)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { content() }
        }
        if (help != null) Text(help, color = Palette.dim, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/** One choice out of a few, as buttons next to each other. */
@Composable
fun <T> ChoiceRow(
    label: String,
    choices: List<Pair<T, String>>,
    selected: T,
    help: String? = null,
    onSelect: (T) -> Unit,
) = SettingRow(label, help) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((value, name) in choices) RainbowButton(name, on = value == selected) { onSelect(value) }
    }
}

@Composable
fun ToggleRow(label: String, on: Boolean, help: String? = null, yes: String = "ON", no: String = "OFF", onChange: (Boolean) -> Unit) =
    ChoiceRow(label, listOf(false to no, true to yes), on, help, onChange)

@Composable
fun SliderRow(
    label: String,
    value: Int,
    range: IntRange,
    help: String? = null,
    show: (Int) -> String = Int::toString,
    onChange: (Int) -> Unit,
) = SettingRow(label, help) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // While a finger is on the slider it follows the finger, not the controller's answers.
        var dragged by remember { mutableStateOf<Float?>(null) }
        Slider(
            value = dragged ?: value.toFloat(),
            onValueChange = {
                dragged = it
                onChange(it.roundToInt())
            },
            onValueChangeFinished = { dragged = null },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFFC84BFF),
                activeTrackColor = Color(0xFFC84BFF),
                inactiveTrackColor = Palette.line,
            ),
        )
        Text(
            show(dragged?.roundToInt() ?: value),
            Modifier.widthIn(min = 76.dp).padding(start = 8.dp),
            color = Palette.cyan,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.padding(top = 12.dp, bottom = 2.dp),
        color = Palette.cyan,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
    )
}

/** A line of text on a dark plate, so it can be read on top of the video. */
@Composable
fun Plate(text: String, modifier: Modifier = Modifier, color: Color = Palette.text, big: Boolean = false) {
    Text(
        text,
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xB3000000))
            .then(if (big) Modifier.border(2.dp, Palette.rainbowBrush, RoundedCornerShape(8.dp)) else Modifier)
            .padding(horizontal = 10.dp, vertical = if (big) 8.dp else 4.dp),
        color = color,
        fontSize = if (big) 15.sp else 12.sp,
        lineHeight = if (big) 20.sp else 16.sp,
        fontWeight = if (big) FontWeight.Bold else FontWeight.Medium,
        textAlign = TextAlign.Center,
    )
}
