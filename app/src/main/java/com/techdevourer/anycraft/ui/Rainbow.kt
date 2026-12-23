package com.techdevourer.anycraft.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Palette {
    val background = Color(0xFF08070C)
    val panel = Color(0xE6100E17)
    val button = Color(0xCC14121C)
    val line = Color(0xFF2A2735)
    val text = Color(0xFFF4F2FA)
    val dim = Color(0xFFA7A2B8)
    val cyan = Color(0xFF00E5FF)
    val good = Color(0xFF6BFF7A)
    val warn = Color(0xFFFFC23D)
    val bad = Color(0xFFFF4D6A)

    val rainbow = listOf(
        Color(0xFFFF2D55), Color(0xFFFF8A00), Color(0xFFFFE600), Color(0xFF3DFF3D),
        Color(0xFF00E5FF), Color(0xFF3D7BFF), Color(0xFFC84BFF), Color(0xFFFF2D55),
    )
    val rainbowBrush = Brush.linearGradient(rainbow)
}

@Composable
fun AnyCraftTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFC84BFF),
            onPrimary = Color.Black,
            secondary = Palette.cyan,
            background = Palette.background,
            surface = Color(0xFF14121C),
            onBackground = Palette.text,
            onSurface = Palette.text,
        ),
        content = content,
    )
}

/** The big moving-rainbow ANYCRAFT title with the small channel name under it. */
@Composable
fun AnyCraftTitle(size: TextUnit, modifier: Modifier = Modifier) {
    val shift by rememberInfiniteTransition(label = "title").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing)),
        label = "shift",
    )
    val span = size.value * 14f
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "ANYCRAFT",
            style = TextStyle(
                brush = Brush.linearGradient(
                    Palette.rainbow,
                    start = Offset(shift * span, 0f),
                    end = Offset((shift + 1f) * span, 0f),
                    tileMode = TileMode.Repeated,
                ),
                fontSize = size,
                lineHeight = size,
                fontWeight = FontWeight.Black,
                letterSpacing = size * 0.1f,
            ),
            maxLines = 1,
            softWrap = false,
        )
        Text(
            "by Tech Devourer",
            color = Palette.dim,
            fontSize = size * 0.36f,
            lineHeight = size * 0.5f,
            letterSpacing = size * 0.05f,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private val buttonShape = RoundedCornerShape(10.dp)

/** A button with a rainbow edge; it fills with the rainbow while [on]. */
@Composable
fun RainbowButton(
    label: String,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ButtonFace(label, on, enabled, modifier, Modifier.clickable(enabled, role = Role.Button, onClick = onClick))
}

/** Like [RainbowButton], but it reports press and release, for things that run only while held. */
@Composable
fun HoldButton(
    label: String,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    enabled: Boolean = true,
    onHeld: (Boolean) -> Unit,
) {
    val held by rememberUpdatedState(onHeld)
    ButtonFace(
        label, on, enabled, modifier,
        Modifier.pointerInput(enabled) {
            if (enabled) awaitEachGesture {
                awaitFirstDown()
                held(true)
                try {
                    waitForUpOrCancellation()
                } finally {
                    held(false)
                }
            }
        },
    )
}

@Composable
private fun ButtonFace(label: String, on: Boolean, enabled: Boolean, modifier: Modifier, input: Modifier) {
    val fill = if (on) Modifier.background(Palette.rainbowBrush) else Modifier.background(Palette.button)
    Box(
        modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                selected = on
            }
            .alpha(if (enabled) 1f else 0.4f)
            .clip(buttonShape)
            .then(input)
            .then(fill)
            .border(2.dp, Palette.rainbowBrush, buttonShape)
            .defaultMinSize(minWidth = 52.dp, minHeight = 40.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (on) Color.Black else Palette.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
fun ButtonRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
